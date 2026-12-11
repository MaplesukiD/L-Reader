package com.github.maplesukid.lreader.hearbook.session

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import com.github.maplesukid.tts.local.SystemTtsEngine
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import com.github.maplesukid.lreader.hearbook.data.BatchQueue
import com.github.maplesukid.lreader.hearbook.data.BookMeta
import com.github.maplesukid.lreader.hearbook.data.HearBookLog
import com.github.maplesukid.lreader.hearbook.data.HearBookProgress
import com.github.maplesukid.lreader.hearbook.data.HearBookRepository
import com.github.maplesukid.lreader.hearbook.data.HearChapter
import com.github.maplesukid.lreader.hearbook.data.ReplaceRule
import com.github.maplesukid.lreader.hearbook.audio.SleepTimer
import com.github.maplesukid.lreader.hearbook.data.TxtParser
import com.github.maplesukid.lreader.hearbook.data.bookNameFromUri

/**
 * 听书/阅读的 UI 入口 ViewModel。
 *
 * UI 状态住这里：屏幕（uiState，SavedState 持久化）、音量键归属、
 * 翻页请求、章页数计数、选 tab 一次性意图。
 * 播放与生成仍是 HearBookSession（进程单例）的事——那些是服务级状态，
 * 不跟着界面走；拿不到 ViewModelStore 的地方（Application、通知服务）
 * 继续直调单例。
 *
 * 类型（PlayState/OpenIntent/TaskState……）继续用 HearBookSession.* 原名，
 * 方法能转发的还是 1 行转发。
 */
class HearBookViewModel(
    application: Application,
    private val savedStateHandle: SavedStateHandle,
) : AndroidViewModel(application) {

    /**
     * UI 屏状态（进程单例之外唯一的真相源，SavedStateHandle 持久化）。
     * 运行时与 HearBookSession.route 单向同步；进程重建后按存的值重开书，
     * 正文位置（charOffset 在库里）与抽屉/搜索态（rememberSaveable）一起回来。
     */
    sealed interface ReaderUiState {
        data object Shelf : ReaderUiState
        data class Catalog(val bookId: String) : ReaderUiState
        data class Loading(val bookId: String) : ReaderUiState
        data class Reading(val bookId: String, val chapter: Int) : ReaderUiState
    }

    private fun encodeUiState(s: ReaderUiState): String = when (s) {
        ReaderUiState.Shelf -> "shelf"
        is ReaderUiState.Catalog -> "catalog:${s.bookId}"
        is ReaderUiState.Loading -> "loading:${s.bookId}"
        is ReaderUiState.Reading -> "reading:${s.bookId}:${s.chapter}"
    }

    private fun decodeUiState(raw: String?): ReaderUiState {
        val parts = (raw ?: "").split(":")
        return try {
            when (parts[0]) {
                "catalog" -> ReaderUiState.Catalog(parts[1])
                "loading" -> ReaderUiState.Loading(parts[1])
                "reading" -> ReaderUiState.Reading(parts[1], parts[2].toInt())
                else -> ReaderUiState.Shelf
            }
        } catch (_: Exception) {
            ReaderUiState.Shelf
        }
    }

    private val _uiState = MutableStateFlow<ReaderUiState>(decodeUiState(savedStateHandle["uiRoute"]))
    val uiState: StateFlow<ReaderUiState> = _uiState.asStateFlow()

    /** 打开书时直接落到目录页的哪个 tab：一次性的，消费完清零（不进 SavedState） */
    var pendingChapterTab: Int = -1

    /** 音量键当前是否归阅读页：搜索/抽屉/选区/二级页打开时交还系统音量 */
    @Volatile
    var volumeKeysArmed: Boolean = false

    /** 阅读页遮挡态（专注听 / 抽屉 / 选区 / 搜索）：打开时暂隐全局悬浮药丸 */
    var suppressFloatingPill by mutableStateOf(false)

    /** 悬浮药丸是否贴边收起（正文底边距协同让出空间，避免压住正文末两行） */
    var pillDocked by mutableStateOf(false)

    /** 专注听书全屏模式（由统一悬浮药丸与阅读页协同开关） */
    private val _focusListenMode = MutableStateFlow(false)
    val focusListenMode: StateFlow<Boolean> = _focusListenMode.asStateFlow()

    fun setFocusListenMode(on: Boolean) {
        _focusListenMode.value = on
    }

    /** 音量键翻页请求：Activity.dispatchKeyEvent 同步发射，阅读页消费（+1 下一页 / -1 上一页） */
    val pageTurnRequests = MutableSharedFlow<Int>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** 章页数表变化计数：页脚的「已读/全书页数」靠它刷新 */
    private val _pageCountTick = MutableStateFlow(0)
    val pageCountTick: StateFlow<Int> = _pageCountTick

    fun bumpPageCount() {
        _pageCountTick.update { it + 1 }
    }

    init {
        HearBookSession.init(application)
        viewModelScope.launch {
            HearBookSession.route.collect { r ->
                val u = when (r) {
                    is ReadingSession.ReaderRoute.Shelf -> ReaderUiState.Shelf
                    is ReadingSession.ReaderRoute.Catalog -> ReaderUiState.Catalog(r.bookId)
                    is ReadingSession.ReaderRoute.Loading -> ReaderUiState.Loading(r.bookId)
                    is ReadingSession.ReaderRoute.Reading -> ReaderUiState.Reading(r.bookId, r.chapter)
                }
                _uiState.value = u
                savedStateHandle["uiRoute"] = encodeUiState(u)
            }
        }
        // 进程重建：按存的值重开书（新进程无状态，只能走开书流程恢复）
        when (val u = _uiState.value) {
            is ReaderUiState.Reading -> openBookChapter(u.bookId, u.chapter)
            is ReaderUiState.Catalog -> openBook(u.bookId)
            is ReaderUiState.Loading -> openBook(u.bookId)
            ReaderUiState.Shelf -> Unit
        }
    }

    // ---------------- 状态（只读转发） ----------------

    val route: StateFlow<ReadingSession.ReaderRoute> get() = HearBookSession.route
    val book: StateFlow<BookMeta?> get() = HearBookSession.book
    val reader: StateFlow<HearBookSession.ReaderState?> get() = HearBookSession.reader
    val hearMode: StateFlow<Boolean> get() = HearBookSession.hearMode
    val bgPlay: StateFlow<Boolean> get() = HearBookSession.bgPlay
    val speed: StateFlow<Float> get() = HearBookSession.speed
    val play: StateFlow<HearBookSession.PlayState> get() = HearBookSession.play
    val playingChapter: StateFlow<Int> get() = HearBookSession.playingChapter
    val positionMs: StateFlow<Int> get() = HearBookSession.positionMs
    val curSentence: StateFlow<Int> get() = HearBookSession.curSentence
    val tasks: StateFlow<Map<Int, HearBookSession.ChapterTask>> get() = HearBookSession.tasks
    val ready: StateFlow<Set<Int>> get() = HearBookSession.ready
    val status: StateFlow<String> get() = HearBookSession.status
    val sleepMinutes: StateFlow<Int> get() = HearBookSession.sleepMinutes
    val sleepMode: StateFlow<SleepTimer.SleepMode> get() = HearBookSession.sleepMode
    val voice: StateFlow<HearBookSession.VoiceState> get() = HearBookSession.voice
    val voiceLabel: String get() = HearBookSession.voiceLabel
    fun anchorFor(chapter: Int): Int? = HearBookSession.anchorFor(chapter)
    fun voiceState(): Triple<String, Int, Int> = HearBookSession.voiceState()
    suspend fun systemVoices(): List<SystemTtsEngine.SysVoice> = HearBookSession.systemVoices()
    fun isCurrentModelMissing(): Boolean = HearBookSession.isCurrentModelMissing()

    suspend fun readChapterForPrefetch(bookId: String, chapter: Int): HearChapter? =
        HearBookSession.readChapterForPrefetch(bookId, chapter)

    // ---------------- 意图（1 行转发） ----------------

    fun setHearMode(on: Boolean) = HearBookSession.setHearMode(on)
    fun setBgPlay(on: Boolean) = HearBookSession.setBgPlay(on)
    fun openBook(id: String) = HearBookSession.openBook(id)
    fun openBookChapter(id: String, chapter: Int) = HearBookSession.openBookChapter(id, chapter)
    fun playBookChapter(id: String, chapter: Int) = HearBookSession.playBookChapter(id, chapter)
    fun backToShelf() = HearBookSession.backToShelf()
    fun refreshBooksOnly() = HearBookSession.refreshBooksOnly()
    fun refreshChapters() = HearBookSession.refreshChapters()
    fun open(chapter: Int, intent: HearBookSession.OpenIntent) = HearBookSession.open(chapter, intent)
    fun openChapter(chapter: Int, autoPlayGroup: Int? = null, autoPlayOffsetMs: Int = 0) =
        HearBookSession.openChapter(chapter, autoPlayGroup, autoPlayOffsetMs)
    fun openChapterForReading(chapter: Int, atEnd: Boolean = false) =
        HearBookSession.openChapterForReading(chapter, atEnd)

    suspend fun jumpToOffset(chapter: Int, charOffset: Int, intent: HearBookSession.OpenIntent) =
        HearBookSession.jumpToOffset(chapter, charOffset, intent)

    suspend fun jumpTo(chapter: Int, sentence: Int, intent: HearBookSession.OpenIntent) =
        HearBookSession.jumpTo(chapter, sentence, intent)

    fun saveReadingPosition(chapter: Int, sentence: Int) =
        HearBookSession.saveReadingPosition(chapter, sentence)

    fun registerChapterSentences(chapter: Int, sentences: List<String>) =
        HearBookSession.registerChapterSentences(chapter, sentences)

    /** 无缝续读跨章：只更新当前章/锚点/路由，不重载正文 */
    fun setChapterWithoutReload(chapter: Int, sentence: Int = 0) =
        HearBookSession.setChapterWithoutReload(chapter, sentence)

    /** 替换规则（流式预解析正文用，和合成同一份口径） */
    suspend fun replaceRules(): List<ReplaceRule> = HearBookSession.replaceRules()

    suspend fun switchScript(bookId: String, script: String) =
        HearBookSession.switchScript(bookId, script)

    fun closeReader() = HearBookSession.closeReader()
    fun returnToPlayingReader() = HearBookSession.returnToPlayingReader()
    fun playFromSentence(sentence: Int) = HearBookSession.playFromSentence(sentence)
    fun playFromChapterSentence(chapter: Int, sentence: Int) =
        HearBookSession.playFromChapterSentence(chapter, sentence)
    fun playFromGroup(group: Int, offsetMs: Int = 0) = HearBookSession.playFromGroup(group, offsetMs)
    fun resume() = HearBookSession.resume()
    fun pause() = HearBookSession.pause()
    fun togglePlayPause() = HearBookSession.togglePlayPause()
    fun nextChapter() = HearBookSession.nextChapter()
    fun prevChapter() = HearBookSession.prevChapter()
    fun seekTo(group: Int, offsetMs: Int) = HearBookSession.seekTo(group, offsetMs)
    fun seekGroup(group: Int) = HearBookSession.seekGroup(group)
    fun setSpeed(speed: Float) = HearBookSession.setSpeed(speed)
    fun stopAll() = HearBookSession.stopAll()

    // ---------------- 批量导入：状态与任务都在 VM，旋转重建组合不断导入 ----------------
    var batchQueue by mutableStateOf(BatchQueue())
        private set
    var batchRunning by mutableStateOf(false)
        private set
    var showBatchDialog by mutableStateOf(false)
        private set

    private val _batchEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val batchEvents: SharedFlow<String> = _batchEvents.asSharedFlow()

    private val batchRepo by lazy { HearBookRepository(getApplication()) }
    private val batchProgress by lazy { HearBookProgress(getApplication()) }

    fun startBatch(uris: List<Uri>) {
        if (batchRunning || uris.isEmpty()) return
        val app = getApplication<Application>()
        val q = BatchQueue()
        q.enqueue(uris.mapIndexed { i, u -> u.toString() to (bookNameFromUri(app, u) ?: "未命名${i + 1}") })
        batchQueue = q
        batchRunning = true
        showBatchDialog = true
        viewModelScope.launch(Dispatchers.IO) {
            val uriMap = uris.associateBy({ it.toString() }, { it })
            val group = TxtParser.defaultTocGroup()
            var item = q.nextPending()
            while (item != null) {
                val cur = item
                cur.status = BatchQueue.Status.GENERATING
                var tmp: File? = null
                try {
                    val f = File(app.cacheDir, "import_${System.currentTimeMillis()}.txt")
                    tmp = f
                    val uri = uriMap[cur.key] ?: error("文件不存在")
                    app.contentResolver.openInputStream(uri)?.use { ins ->
                        f.outputStream().use { ins.copyTo(it) }
                    }
                    val name = bookNameFromUri(app, uri) ?: cur.name
                    val preview = batchRepo.previewImport(f, group = group)
                    val meta = batchRepo.commitImport(
                        f, preview, name, batchProgress.groupSize(),
                    ) { done, total ->
                        cur.done = done
                        cur.total = total
                    }
                    HearBookLog.info("导入", "「${meta.name}」${meta.chapters.size} 章")
                    cur.status = BatchQueue.Status.DONE
                    cur.chapters = meta.chapters.size
                } catch (e: CancellationException) {
                    cur.status = BatchQueue.Status.SKIPPED
                    break
                } catch (e: Exception) {
                    cur.status = BatchQueue.Status.FAILED
                    cur.error = e.message
                    HearBookLog.error("批量导入", "「${cur.name}」失败：${e.message}")
                } finally {
                    runCatching { tmp?.delete() }
                }
                item = q.nextPending()
            }
            batchRunning = false
            val ok = q.doneCount
            val fail = q.failedCount
            _batchEvents.emit("批量导入完成：成功 $ok 本" + if (fail > 0) "，失败 $fail 本" else "")
        }
    }

    fun cancelBatchRest() {
        batchQueue.cancelRest()
        viewModelScope.launch { _batchEvents.emit("已取消剩余导入") }
    }

    fun dismissBatchDialog() {
        if (!batchRunning) {
            showBatchDialog = false
            batchQueue = BatchQueue()
        }
    }

    fun setSleepTimer(minutes: Int) = HearBookSession.setSleepTimer(minutes)
    fun sleepAtChapterEnd() = HearBookSession.sleepAtChapterEnd()
    fun sleepAtGroupEnd(fromGroup: Int) = HearBookSession.sleepAtGroupEnd(fromGroup)
    fun setVoice(model: String, voice: Int, dialog: Int) = HearBookSession.setVoice(model, voice, dialog)
    fun onAudioOptionChanged() = HearBookSession.onAudioOptionChanged()
    suspend fun quiesceAudioTasks() = HearBookSession.quiesceAudioTasks()
    fun clearAudioState() = HearBookSession.clearAudioState()
    fun batchChapters(indices: List<Int>) = HearBookSession.batchChapters(indices)
    fun cancelBatch() = HearBookSession.cancelBatch()
    fun panicStop() = HearBookSession.panicStop()
}
