package com.github.maplesukid.lreader.hearbook

import android.content.Context
import androidx.media3.common.MediaMetadata
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.github.maplesukid.tts.local.TtsModels

/**
 * 听书会话：进程级单例，音频状态不依赖 Composable。
 * 界面切走再回来，任务和播放都还在；切书/关开关/停止时 gen+1，正在跑的任务在下一个组边界自行退出。
 *
 * 合成优先级：HIGH(当前章，用户点了播放/打开了本章) > NORMAL(往后10章预取) > LOW(批量选章)
 */
object HearBookSession {

    enum class TaskState { QUEUED, RUNNING, READY, FAILED }

    /** 播放状态机：播放/暂停/等待音频/空闲只在这里转换 */
    enum class PlaybackPhase { Idle, Preparing, Playing, Paused, WaitingAudio, Ended }

    data class ChapterTask(
        val chapter: Int,
        val done: Int,
        val total: Int,
        val state: TaskState,
        val error: String? = null,
    )

    data class ReaderState(
        val chapter: Int,
        val title: String,
        val sentences: List<String>,
        val groups: List<IntRange>,
        /** 每段包含哪些句子，用于段落排版 */
        val paragraphs: List<IntRange> = emptyList(),
        /** 本次开章是否停在最后一页（从上一章翻过来时用） */
        val atEnd: Boolean = false,
    )

    data class PlayState(
        val chapter: Int = -1,
        val phase: PlaybackPhase = PlaybackPhase.Idle,
        val curGroup: Int = 0,
        /** 当前播到第几句（句级高亮用），-1 表示还没定位到句 */
        val curSentence: Int = -1,
        /** 可播上界：group < readyGroups 表示已能播（= playBase + 播放列表条目数） */
        val readyGroups: Int = 0,
        /** 本章实际已生成的文件数（跳段生成时会小于 readyGroups 的差值） */
        val generated: Int = 0,
        /** 播放列表起始组号 */
        val playBase: Int = 0,
        val totalGroups: Int = 0,
        /**
         * 当前组之前所有组的时长和，仅切组时重算。
         * 已播总时长 = groupBaseMs + positionMs（位置单独一条流，不触发正文重组）
         */
        val groupBaseMs: Int = 0,
        /** 本章已生成音频的总时长 */
        val knownMs: Int = 0,
    ) {
        val playing: Boolean get() = phase == PlaybackPhase.Playing
        val preparing: Boolean
            get() = phase == PlaybackPhase.Preparing || phase == PlaybackPhase.WaitingAudio
    }

    private const val PREFETCH_AHEAD = 5

    private val lock = Any()
    private val reading = ReadingSession()

    /** 阅读锚点：绑定 bookId，换书后不会读到上一本的位置 */
    fun anchorFor(chapter: Int): Int? = reading.anchorFor(bookId, chapter)

    val screen: StateFlow<ReadingSession.Screen> = reading.screen
    val route: StateFlow<ReadingSession.ReaderRoute> = reading.route
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    @Suppress("StaticFieldLeak")
    private var repo: HearBookRepository? = null
    private var tts: HearBookTts? = null
    @Suppress("StaticFieldLeak")
    private var player: HearBookPlayer? = null
    @Suppress("StaticFieldLeak")
    private var progress: HearBookProgress? = null
    /** 应用 Context，启动/停止前台服务用 */
    private var appContext: Context? = null

    private val _book: MutableStateFlow<BookMeta?> get() = reading.book
    val book: StateFlow<BookMeta?> = reading.book

    // ---------------- 全局开关：单一来源 ----------------
    // UI 一律 collectAsState() 从这里读，不再各自镜像 remember 状态。
    // （以前每个 HearBookScreen 实例各存一份，设置页改了书架页不跟着变）

    /** 听书模式：关 = 纯阅读（不合成不播）。落盘 + 进程内一致 */
    private val _hearMode = MutableStateFlow(false)
    val hearMode: StateFlow<Boolean> = _hearMode

    /** 后台播放（前台服务 + 通知栏控制） */
    private val _bgPlay = MutableStateFlow(true)
    val bgPlay: StateFlow<Boolean> = _bgPlay

    /** 朗读倍速 */
    private val _speed = MutableStateFlow(1f)
    val speed: StateFlow<Float> = _speed

    private val _reader: MutableStateFlow<ReaderState?> get() = reading.reader
    val reader: StateFlow<ReaderState?> = reading.reader

    /** 正在「开书直达某章」：为 true 时界面别先闪一下目录 */
    private val _openingChapter: MutableStateFlow<Boolean> get() = reading.openingChapter
    val openingChapter: StateFlow<Boolean> = reading.openingChapter

    /** 播放状态与播放器相关的可变字段集中在这里，Session 只做代理 */
    private val playback = PlaybackController()
    private val _play get() = playback.state
    val play: StateFlow<PlayState> = playback.play

    /**
     * 只暴露"正在播第几章"：目录/书架订阅这个，
     * 不再让它俩跟着每句播放位置一起重组。
     */
    val playingChapter: StateFlow<Int> = _play
        .map { it.chapter }
        .distinctUntilChanged()
        .stateIn(scope, kotlinx.coroutines.flow.SharingStarted.Eagerly, -1)

    /**
     * 播放位置（组内毫秒）：4 次/秒连续变化。
     * 单独一条流，只有进度条/时间文字订阅它；
     * [_play] 只在组/句/播放态等结构变化时才发射，正文区不再被位置Tick拖累重组。
     */
    private val _positionMs = MutableStateFlow(0)
    val positionMs: StateFlow<Int> = _positionMs

    /** 章页数表变化计数：页脚的「已读/全书页数」靠它刷新 */
    private val _pageCountTick = MutableStateFlow(0)
    val pageCountTick: StateFlow<Int> = _pageCountTick

    fun bumpPageCount() {
        _pageCountTick.update { it + 1 }
    }

    /** 给后台预分页读一章正文（不开章、不碰播放器） */
    suspend fun readChapterForPrefetch(bookId: String, chapter: Int): HearChapter? =
        withContext(Dispatchers.IO) { repo?.readChapter(bookId, chapter) }

    private val _tasks = MutableStateFlow<Map<Int, ChapterTask>>(emptyMap())
    val tasks: StateFlow<Map<Int, ChapterTask>> = _tasks

    private val _ready = MutableStateFlow<Set<Int>>(emptySet())
    val ready: StateFlow<Set<Int>> = _ready

    private val _status = MutableStateFlow("")
    val status: StateFlow<String> = _status

    // 当前书/签名
    private var bookId: String
        get() = reading.bookId
        set(value) { reading.bookId = value }

    @Volatile private var sig: String = ""
    private var groupSize: Int
        get() = reading.groupSize
        set(value) { reading.groupSize = value }
    @Volatile private var hearOn: Boolean = true

    // 当前打开的章
    private var curCh: Int
        get() = reading.curCh
        set(value) { reading.curCh = value }
    private val curSentences: List<String> get() = reading.curSentences
    private val curRanges: List<IntRange> get() = reading.curRanges
    private val curParagraphs: List<IntRange> get() = reading.curParagraphs
    private var curDurations: List<Int>
        get() = playback.durations
        set(value) { playback.durations = value }
    /** 本章锁屏/通知栏元数据：书 · 章，封面走 book/cover.jpg */
    private var curMediaMeta: MediaMetadata?
        get() = playback.mediaMeta
        set(value) { playback.mediaMeta = value }
    /** 播放列表第 0 项对应的组号（跳段播放时前面的组不进列表） */
    private var playBase: Int
        get() = playback.base
        set(value) { playback.base = value }
    /** 播放列表里从 playBase 起连续可播的组数 */
    private var loadedCount: Int
        get() = playback.loaded
        set(value) { playback.loaded = value }
    /** 本章实际已生成的文件数（UI 进度用） */
    private var generatedCount: Int
        get() = playback.generated
        set(value) { playback.generated = value }
    /** 首组字数：小一点，保证快速起播 */
    private var firstGroupSize: Int
        get() = reading.firstGroupSize
        set(value) { reading.firstGroupSize = value }
    /** 每组内每句的字数前缀和：offs[0]=0，offs[k+1]=offs[k]+第k句字数（句级定位用） */
    private val curCharOffsets: List<IntArray> get() = reading.curCharOffsets
    private var readyGroups: Int
        get() = playback.ready
        set(value) { playback.ready = value }
    /** 待定位：(组, 组内偏移毫秒)。合成还没到位时先记下，好了再跳过去 */
    private var pendingSeek: Pair<Int, Int>?
        get() = playback.pendingSeek
        set(value) { playback.pendingSeek = value }
    private var waitingNext: Boolean
        get() = playback.waitingNext
        set(value) { playback.waitingNext = value }

    // 任务队列：排队/优先级/取消由 AudioTaskManager 负责
    private val taskQueue = AudioTaskManager(
        scope = scope,
        canRun = { hearOn && engineReady },
        onRun = ::runChapter,
        cancelNative = { tts?.cancel() },
    )

    @Volatile private var savedAudioChapter: Int = -1
    @Volatile private var savedAudioGroup: Int = 0

    // ---------------- 初始化 ----------------

    fun init(context: Context) {
        if (repo != null) return
        val app = context.applicationContext
        appContext = app
        val r = HearBookRepository(app)
        val t = HearBookTts(context)
        val p = HearBookPlayer(app)
        val pr = HearBookProgress(app)
        repo = r
        tts = t
        player = p
        progress = pr
        ttsModel = pr.ttsModel()
        ttsVoice = pr.ttsVoice()
        dialogVoice = pr.dialogVoice()
        _voice.value = VoiceState(ttsModel, ttsVoice, dialogVoice)

        // 一次性迁移：老版本默认听书模式开，现在默认纯阅读。
        // 只在首次启动时强制压一次，之后完全听用户的（手动改过就尊重手动值）
        if (!pr.defaultsMigrated()) {
            pr.setHearMode(false)
            pr.setDefaultsMigrated()
        }
        hearOn = pr.hearMode()
        _bgPlay.value = pr.bgPlay()
        _hearMode.value = hearOn
        _speed.value = pr.speed()
        groupSize = pr.groupSize()
        p.setSpeed(pr.speed())
        p.onEnded = { onChapterEnded() }
        p.onGroupChanged = { g -> onPlayerGroupChanged(g) }
        p.onError = { msg ->
            HearBookLog.error("播放", msg)
            _status.value = "播放出错：$msg"
        }
        HearBookLog.info("启动", "听书模块就绪")
        // 把 TTS 全链路追踪接进 App 内日志页：没有 adb 也能看到"谁在念"
        main.launch {
            combine(p.curGroup, p.positionMs, p.playing) { g, pos, playing ->
                Triple(g, pos, playing)
            }.collect { (g, pos, playing) ->
                publishPlay(g, pos, playing)
            }
        }
    }

    val isInited: Boolean get() = repo != null

    /** 本地引擎是否可用：进书时加载模型，失败则整条音频链路降级为只读 */
    @Volatile
    private var engineReady: Boolean = false

    /** 当前朗读音色 */
    @Volatile private var ttsModel: String = TtsModels.MELO
    @Volatile private var ttsVoice: Int = 0
    @Volatile private var dialogVoice: Int = -1

    /** 音色状态：可观察，书架/目录的音色标签直接订阅它，切换后自动刷新 */
    data class VoiceState(val modelId: String, val voiceId: Int, val dialogVoiceId: Int) {
        val label: String
            get() = "${TtsModels.byId(modelId).name} · ${TtsModels.voiceName(modelId, voiceId)}"
    }

    private val _voice = MutableStateFlow(VoiceState(TtsModels.MELO, 0, -1))
    val voice: StateFlow<VoiceState> = _voice

    val voiceLabel: String
        get() = _voice.value.label

    /** 音色页读当前状态：(modelId, voiceId, dialogVoiceId) */
    fun voiceState(): Triple<String, Int, Int> =
        _voice.value.let { Triple(it.modelId, it.voiceId, it.dialogVoiceId) }

    /** 换音色：写设置、重算签名，旧音频按新签名重新生成 */
    fun setVoice(model: String, voice: Int, dialog: Int) {
        if (model == ttsModel && voice == ttsVoice && dialog == dialogVoice) return
        ttsModel = model
        ttsVoice = voice
        dialogVoice = dialog
        _voice.value = VoiceState(model, voice, dialog)
        progress?.setTtsModel(model)
        progress?.setTtsVoice(voice)
        progress?.setDialogVoice(dialog)
        stopAll()
        _status.value = "已切到「$voiceLabel」，旧音频会重新生成"
        scope.launch {
            sig = prepareSig()
            _book.value = repo?.readMeta(bookId)
            _tasks.value = emptyMap()
            refreshReady()
        }
    }

    // ---------------- 书 ----------------

    /** 朗读选项（跳过括号等）变化：重算签名，旧音频按新规则重新生成 */
    fun onAudioOptionChanged() {
        invalidateWorkers()
        scope.launch {
            sig = prepareSig()
            _tasks.value = emptyMap()
            refreshReady()
            _status.value = "朗读选项已更新，旧音频会按新规则重新生成"
        }
    }
    /** 让在途合成任务全部作废：清空音频、改朗读选项时用 */
    private fun invalidateWorkers() = taskQueue.invalidate()

    /** 清缓存前调用：作废在途任务并等它退出，避免删完又被写回 */
    suspend fun quiesceAudioTasks() = taskQueue.invalidateAndAwait()

    /** 清空音频文件后，把内存里的"任务/已完成"状态也清掉，避免界面还显示已完成 */
    fun clearAudioState() {
        invalidateWorkers()
        _tasks.value = emptyMap()
        _ready.value = emptySet()
        _play.update { it.copy(generated = 0, readyGroups = playBase) }
        scope.launch { refreshReady() }
    }

    /** 从外部（音频管理页）直接打开某本书的某一章，等元数据就绪再开章 */
    /**
     * 音频管理页的「播放」：语义就是出声，不受当前阅读/听书模式影响。
     * 直接打开听书模式再开章，避免纯阅读状态下点播放却跳正文。
     */
    fun playBookChapter(id: String, chapter: Int) {
        // 只改标志，不调用 setHearMode：否则会先给旧书当前章起一次合成
        if (!hearOn) applyHearFlag(true)
        _openingChapter.value = true
        // openBook 自己会把路由设成目录，Loading 必须放在它之后，否则永远被覆盖
        openBook(id)
        reading.setRoute(ReadingSession.ReaderRoute.Loading(id))
        val gen = reading.currentOpen()
        scope.launch {
            repeat(60) {
                val bk = _book.value
                if (bk?.id == id) {
                    withContext(Dispatchers.Main) {
                        if (chapter !in bk.chapters.indices) {
                            // 越界不能卡在"正在打开"
                            if (reading.isCurrentOpen(gen)) {
                                _openingChapter.value = false
                                reading.setRoute(ReadingSession.ReaderRoute.Catalog(id))
                            }
                        } else {
                            // 音频管理页的播放：显式从该章开头出声
                            open(chapter, OpenIntent.Listen(0))
                        }
                    }
                    return@launch
                }
                delay(100)
            }
            // 超时没开成，别把界面卡在"加载中"（只复位自己这一代）
            if (reading.isCurrentOpen(gen)) {
                _openingChapter.value = false
                reading.setRoute(ReadingSession.ReaderRoute.Catalog(id))
            }
        }
    }

    fun openBookChapter(id: String, chapter: Int) {
        _openingChapter.value = true
        // 同上：Loading 必须在 openBook 之后设置
        openBook(id)
        reading.setRoute(ReadingSession.ReaderRoute.Loading(id))
        val gen = reading.currentOpen()
        scope.launch {
            repeat(60) {
                val bk = _book.value
                if (bk?.id == id) {
                    withContext(Dispatchers.Main) {
                        if (chapter !in bk.chapters.indices) {
                            // 越界：清 loading 并把路由退回目录，别停在"正在打开"
                            if (reading.isCurrentOpen(gen)) {
                                _openingChapter.value = false
                                reading.setRoute(ReadingSession.ReaderRoute.Catalog(id))
                            }
                        } else {
                            // Listen(null) = 读 audio_progress 续播，不要从章首重来
                            open(chapter, if (hearOn) OpenIntent.Listen() else OpenIntent.Read())
                        }
                    }
                    return@launch
                }
                delay(100)
            }
            // 超时没开成，别把界面卡在"加载中"（只复位自己这一代）
            if (reading.isCurrentOpen(gen)) {
                _openingChapter.value = false
                reading.setRoute(ReadingSession.ReaderRoute.Catalog(id))
            }
        }
    }

    fun openBook(id: String) {        stopAll()
        val gen = reading.beginOpen()
        reading.clearAnchor()
        reading.setScreen(ReadingSession.Screen.Catalog)
        reading.setRoute(ReadingSession.ReaderRoute.Catalog(id))
        _tasks.value = emptyMap()
        _play.value = PlayState()
        playBase = 0
        loadedCount = 0
        generatedCount = 0
        synchronized(lock) { bookId = id }
        _reader.value = null
        scope.launch {
            val r = repo ?: return@launch
            val meta = r.readMeta(id) ?: return@launch
            // 用户快速换了另一本书：旧协程不许再写任何全局状态
            if (!reading.isCurrentOpen(gen) || bookId != id) return@launch

            // 两次挂起（读收听进度、准备签名）都放在写回之前，签名用传参不与全局字段竞争
            val ap = progress?.audioProgress(id)
            val newFirst = if (meta.firstGroupSize > 0) meta.firstGroupSize else 120
            val sigState = prepareSigState(first = newFirst, rest = meta.groupSize)
            if (!reading.isCurrentOpen(gen) || bookId != id) return@launch

            // 最后一次校验之后只做非挂起写回
            groupSize = meta.groupSize
            firstGroupSize = newFirst
            savedAudioChapter = ap?.first ?: -1
            savedAudioGroup = ap?.second ?: 0
            sig = sigState.sig
            engineReady = sigState.engineReady
            _book.value = meta
            curCh = -1
            refreshReady()
            _status.value = if (engineReady) {
                "共 ${meta.chapters.size} 章 · 朗读音色：$voiceLabel"
            } else {
                "共 ${meta.chapters.size} 章 · 本地引擎不可用（模型加载失败），当前只能阅读"
            }
        }
    }

    fun backToShelf() {
        _openingChapter.value = false
        reading.beginOpen()
        reading.clearAnchor()
        reading.setScreen(ReadingSession.Screen.Shelf)
        reading.setRoute(ReadingSession.ReaderRoute.Shelf)
        stopAll()
        _tasks.value = emptyMap()
        _play.value = PlayState()
        playBase = 0
        loadedCount = 0
        generatedCount = 0
        synchronized(lock) { bookId = "" }
        sig = ""
        curCh = -1
        _reader.value = null
        _book.value = null
        _tasks.value = emptyMap()
        _ready.value = emptySet()
        _status.value = ""
    }

    fun refreshBooksOnly() {
        scope.launch { _book.value = repo?.readMeta(bookId) }
    }

    /** 一期单模型：签名只看组大小 / 括号策略 / 解析版本，与书无关 */
    private data class SigState(val sig: String, val engineReady: Boolean)

    /** 只算签名与引擎状态，不写全局字段（由调用方在校验后写入） */
    private suspend fun prepareSigState(first: Int = firstGroupSize, rest: Int = groupSize): SigState {
        val t = tts ?: return SigState("", false)
        val skip = progress?.skipBrackets() ?: true
        t.configure(ttsModel, ttsVoice, dialogVoice, skip)
        // 纯阅读模式不加载语音模型；开听书/播放时再按需加载
        val ready = hearOn && t.ensure()
        return SigState(
            sig = HearBookRepository.signature(
                modelId = ttsModel,
                voiceId = ttsVoice,
                dialogVoiceId = dialogVoice,
                // 真实采样率纳入签名：引擎从 24k 换成 44.1k 时旧音频必须作废
                sampleRate = t.sampleRate,
                firstSize = first,
                restSize = rest,
                skipBrackets = skip,
            ),
            engineReady = ready,
        )
    }

    /** 需要立即生效的调用方（改音色/朗读选项）用这个 */
    private suspend fun prepareSig(first: Int = firstGroupSize, rest: Int = groupSize): String {
        val st = prepareSigState(first, rest)
        engineReady = st.engineReady
        return st.sig
    }

    /** refreshReady 结果缓存：签名和音频版本都没变就不重新读盘 */
    private var readyCacheKey: String = ""
    private var readyCacheSet: Set<Int> = emptySet()

    private suspend fun refreshReady() {
        val r = repo ?: return
        val s = sig
        if (s.isEmpty()) {
            _ready.value = emptySet(); return
        }
        val key = "$bookId|$s|${HearBookRepository.audioGeneration}"
        if (key == readyCacheKey) {
            _ready.value = readyCacheSet
            return
        }
        // 一次列目录，只对已生成过音频的章读 _done，避免按章数 N 次读盘
        val dirs = runCatching { r.bookDir(bookId).listFiles() }.getOrNull()
        val set = mutableSetOf<Int>()
        dirs?.forEach { d ->
            if (!d.isDirectory || !d.name.startsWith("a")) return@forEach
            val idx = d.name.removePrefix("a").toIntOrNull() ?: return@forEach
            if (r.isChapterReady(bookId, idx, s)) set.add(idx)
        }
        readyCacheKey = key
        readyCacheSet = set
        _ready.value = set
    }

    // ---------------- 阅读 ----------------

    /**
     * 打开一章：只加载 + 后台生成，绝不出声。
     * @param autoPlayGroup 非空表示从这一组开始（前面的组不生成），好了自动开播
     */
    /** 开章意图：阅读只换正文，听书走播放器/音频索引。调用方按语义选，不再按 hearOn 散落分支 */
    sealed interface OpenIntent {
        data class Read(val atEnd: Boolean = false) : OpenIntent
        data class Listen(val autoPlayGroup: Int? = null, val offsetMs: Int = 0) : OpenIntent
    }

    /** 统一开章入口：目录、搜索、划线、抽屉、书架「继续」都走这里 */
    fun open(chapter: Int, intent: OpenIntent) {
        when (intent) {
            is OpenIntent.Read -> openChapterForReading(chapter, intent.atEnd)
            is OpenIntent.Listen -> openChapter(chapter, intent.autoPlayGroup, intent.offsetMs)
        }
    }

    fun openChapter(chapter: Int, autoPlayGroup: Int? = null, autoPlayOffsetMs: Int = 0) {
        val r = repo ?: return
        val b = _book.value ?: return
        if (chapter < 0 || chapter >= b.chapters.size) return

        val openGen = reading.beginOpen()
        val bid = bookId
        // 纯阅读不该动播放器：上一本书还在播时不能因为翻章被静默切断
        if (hearOn) player?.reset()
        curCh = chapter
        // 没显式指定起点时，听书模式下回到上次听到的组（不自动出声，点播放才响）
        val resumeGroup = autoPlayGroup
            ?: if (hearOn && chapter == savedAudioChapter && savedAudioGroup > 0) savedAudioGroup else null
        playBase = resumeGroup?.coerceAtLeast(0) ?: 0
        loadedCount = 0
        readyGroups = playBase
        generatedCount = 0
        pendingSeek = autoPlayGroup?.let { it to autoPlayOffsetMs }
        waitingNext = false
        _play.value = PlayState(
            chapter = chapter,
            phase = if (hearOn) PlaybackPhase.Preparing else PlaybackPhase.Paused,
            playBase = playBase,
        )

        scope.launch {
            var opened = false
            try {
                opened = openChapterInternal(r, b, bid, chapter, openGen)
            } finally {
                // 失败兜底：读章失败/过期都不能卡在"正在打开"和 Preparing
                if (!opened && bookId == bid && reading.isCurrentOpen(openGen)) {
                    _openingChapter.value = false
                    reading.setRoute(ReadingSession.ReaderRoute.Catalog(bid))
                    _play.update {
                        if (it.chapter == chapter && it.phase == PlaybackPhase.Preparing)
                            it.copy(phase = PlaybackPhase.Paused)
                        else it
                    }
                }
            }
        }
    }

    /**
     * openChapter 的异步体：返回 true 表示正文确实打开了。
     * 读章失败 / 代次过期都返回 false，由调用方 finally 复位 loading 与 Preparing，
     * 不能靠"正常返回"当成功——早退也是正常返回。
     */
    private suspend fun openChapterInternal(
        r: HearBookRepository,
        b: BookMeta,
        bid: String,
        chapter: Int,
        openGen: Int,
    ): Boolean {
            val ch = r.readChapter(bid, chapter) ?: return false
            if (bookId != bid || !reading.isCurrentOpen(openGen)) return false
            val parsed = ChapterLoader.parse(ch.title, ch.content, firstGroupSize, groupSize)
            if (bookId != bid || !reading.isCurrentOpen(openGen)) return false
            val sents = parsed.sentences
            val paras = parsed.paragraphs
            val ranges = parsed.ranges
            reading.setContent(chapter, parsed)

            // 一次读盘拿全（_sig + groups.json + 组文件），不再各自读一遍
            val info = r.loadChapterAudio(bookId, chapter, sig)
            curDurations = ranges.indices.map { i -> info.metas.getOrNull(i)?.durMs ?: 0 }
            generatedCount = info.generated
            r.touchChapter(bookId, chapter)

            val cover = r.coverFile(bookId).takeIf { it.exists() }
            curMediaMeta = MediaMetadata.Builder()
                .setTitle("${b.name} · ${ch.title}")
                .setArtist(b.name)
                .apply { if (cover != null) setArtworkUri(android.net.Uri.fromFile(cover)) }
                .build()

            // 只把 playBase 起连续存在的组灌进播放列表，前面的组不占位。
            // 文件存在性来自 loadChapterAudio 的一次目录扫描，不再逐组 open 读头
            var n = 0
            while (playBase + n < ranges.size && info.existing.contains(playBase + n)) n++
            loadedCount = n
            for (i in 0 until n) player?.append(r.groupFile(bookId, chapter, playBase + i), curMediaMeta)
            readyGroups = playBase + n

            val saved = ChapterLoader.sentenceIndexAt(
                parsed.sentenceStarts,
                progress?.savedOffset(bid, chapter) ?: 0,
            )
            reading.setAnchor(bid, chapter, saved)
            _reader.value = ReaderState(chapter, ch.title, sents, ranges, paras)
            reading.setScreen(ReadingSession.Screen.Reader)
            reading.setRoute(ReadingSession.ReaderRoute.Reading(bid, chapter))
            _openingChapter.value = false
            _play.update { it.copy(
                chapter = chapter,
                totalGroups = ranges.size,
                readyGroups = readyGroups,
                generated = generatedCount,
                knownMs = curDurations.take(readyGroups.coerceAtMost(curDurations.size)).sum(),
            ) }

            val want = pendingSeek
            if (want != null) {
                val idx = want.first - playBase
                if (idx in 0 until loadedCount) {
                    pendingSeek = null
                    player?.seekInGroup(idx, want.second.toLong())
                    player?.play()
                    ensureService()
                    _play.update { it.copy(phase = if (it.playing) PlaybackPhase.Playing else PlaybackPhase.Paused) }
                }
            }

            if (!hearOn) {
                _status.value = "阅读模式：${ch.title}"
                return true
            }
            if (!engineReady && hearOn) {
                // 首次开听书时才加载模型（纯阅读不会走到这里）
                engineReady = tts?.ensure() == true
            }
            if (!engineReady) {
                // 不许卡在「合成中」：引擎不可用就直接退回可阅读状态
                _play.update { it.copy(phase = if (it.playing) PlaybackPhase.Playing else PlaybackPhase.Paused) }
                _status.value = "本地引擎不可用：模型加载失败，暂不出声"
                return true
            }
            val allReady = generatedCount >= ranges.size
            _status.value = if (allReady) "「${ch.title}」音频已备好（${ranges.size} 组），点播放"
            else "「${ch.title}」先看着，音频后台生成中…"

            // 从 playBase 开始生成（跳段时前面的组不再补）
            // 用户主动开章：同优先级的旧任务也立刻让位，别等它跑完
            if (taskQueue.isRunningOther(chapter)) taskQueue.invalidate()
            request(chapter, AudioTaskManager.Prio.HIGH, playBase)
            if (allReady) prefetchFrom(chapter)
            enforcePoolLater(chapter)
            return true
    }

    /** 池维护丢到后台，不挡界面；30 秒内最多跑一次（批量生成时避免 O(N²)） */
    private var lastPoolAt = 0L

    private fun enforcePoolLater(chapter: Int) {
        val r = repo ?: return
        val bid = bookId
        val ahead = progress?.prefetchAhead() ?: PREFETCH_AHEAD
        val maxCh = progress?.poolChapters() ?: 20
        if (maxCh <= 0) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastPoolAt < 30_000L) return
        lastPoolAt = now
        scope.launch {
            runCatching { r.enforcePool(bid, chapter, chapter + ahead, maxChapters = maxCh) }
            // 淘汰会删章；同步刷新「已完成」标记，别让界面还显示已生成
            refreshReady()
            val readyNow = _ready.value
            _tasks.update { m ->
                m.filterValues { it.state != TaskState.READY || it.chapter in readyNow }
            }
        }
    }

    /** 阅读位置落盘：统一出口，UI 不直接操作 prefs（偏移取自当前章的分句结果，O(1)） */
    fun saveReadingPosition(chapter: Int, sentence: Int) {
        val bid = bookId
        reading.setAnchor(bid, chapter, sentence)
        if (bid.isEmpty()) return
        val offset = if (chapter == reading.curCh) reading.offsetOfSentence(sentence) else 0
        scope.launch { progress?.saveText(bid, chapter, sentence, offset) }
    }

    /**
     * 只换正文，完全不碰播放器和播放状态。
     * 阅读模式翻章走这条；[openChapter] 是给听书用的（会 reset 播放列表）。
     *
     * @param atEnd true = 停到该章最后一页。切上一章应该看结尾，切下一章才从开头看
     * （主流阅读器都是这个行为）。该标记随 [ReaderState.atEnd] 传给分页器，
     * 不再用可写全局变量——组合期读普通 var 会读到过期值。
     */
    fun openChapterForReading(chapter: Int, atEnd: Boolean = false) {
        val r = repo ?: return
        val b = _book.value ?: return
        if (chapter < 0 || chapter >= b.chapters.size) return
        val gen = reading.beginOpen()
        val bid = bookId
        scope.launch {
            val savedOffset = progress?.savedOffset(bid, chapter) ?: 0
            if (bookId != bid || !reading.isCurrentOpen(gen)) return@launch
            reading.openChapterForReading(
                chapter = chapter,
                atEnd = atEnd,
                bookId = bid,
                savedOffset = savedOffset,
                gen = gen,
                loadChapter = { r.readChapter(bid, it) },
                touch = { r.touchChapter(bid, it) },
            )
        }
    }

    /** 回到目录：保留声音（按需求：切页不连播，但声音不断） */
    fun closeReader() {
        reading.setRoute(ReadingSession.ReaderRoute.Catalog(reading.bookId))
        reading.closeReader()
        waitingNext = false
        // 关键：清掉"待自动开播"，否则后台补音频到那一组会突然自己响起来
        pendingSeek = null
    }

    /** 从书架/目录的迷你播放条回到阅读页：只恢复界面，不动播放器 */
    fun showReader() {
        val ch = curCh
        if (ch < 0) return
        val r = repo ?: return
        if (curSentences.isNotEmpty() && curRanges.isNotEmpty()) {
            val title = _book.value?.chapters?.getOrNull(ch)?.title ?: "第 ${ch + 1} 章"
            reading.showReader(bookId, title)
            reading.setRoute(ReadingSession.ReaderRoute.Reading(bookId, ch))
            return
        }
        scope.launch {
            val chapter = r.readChapter(bookId, ch) ?: return@launch
            val parsed = ChapterLoader.parse(chapter.title, chapter.content, firstGroupSize, groupSize)
            val saved = ChapterLoader.sentenceIndexAt(
                parsed.sentenceStarts,
                progress?.savedOffset(bookId, ch) ?: 0,
            )
            reading.setAnchor(bookId, ch, saved)
            reading.setChapterContent(ch, parsed)
            reading.setRoute(ReadingSession.ReaderRoute.Reading(bookId, ch))
        }
    }

    // ---------------- 播放 ----------------

    fun playFromSentence(sentence: Int) {
        val groups = curRanges
        if (groups.isEmpty()) return
        // 句级定位：该句之前累计字数占整组字数的比例，估成组内毫秒
        val g = TxtParser.groupIndexOf(groups, sentence)
        val offs = curCharOffsets.getOrNull(g)
        val idx = sentence - groups[g].first
        val charsBefore = offs?.getOrNull(idx) ?: 0
        val groupChars = offs?.lastOrNull() ?: 0
        val durMs = curDurations.getOrNull(g) ?: 0
        val offsetMs = if (groupChars > 0 && durMs > 0)
            (durMs.toLong() * charsBefore / groupChars).toInt() else 0
        playFromGroup(g, offsetMs)
    }

    fun playFromGroup(group: Int, offsetMs: Int = 0) {
        if (!hearOn) {
            _status.value = "听书模式是关的，先打开开关"
            return
        }
        if (sig.isEmpty()) {
            _status.value = "本书还没准备好音频签名，重开一次书试试"
            return
        }
        if (!engineReady) {
            _status.value = "本地引擎不可用（模型加载失败），暂时只能阅读"
            return
        }
        val ch = curCh
        if (ch < 0) return

        // 播放器被停过 / 刚换章 / 要跳到 playBase 之前：重开本章，列表从该组开始
        if (_play.value.chapter != ch || group < playBase) {
            openChapter(ch, group, offsetMs)
            return
        }

        val bid = bookId
        scope.launch { progress?.saveAudio(bid, ch, group) }
        if (group < readyGroups) {
            player?.seekInGroup(group - playBase, offsetMs.toLong())
            player?.play()
            ensureService()
            _play.update { it.copy(phase = PlaybackPhase.Playing) }
            _status.value = "在播：第 ${group + 1}/${curRanges.size} 组"
        } else {
            pendingSeek = group to offsetMs
            _play.update { it.copy(phase = PlaybackPhase.WaitingAudio) }
            _status.value = "正在生成第 ${group + 1} 组，好了就从这里出声…"
            request(ch, AudioTaskManager.Prio.HIGH, group)
        }
    }

    fun resume() {
        val ch = curCh
        if (ch < 0) return
        // 睡眠淡出过程中手动恢复：立刻把音量拉回来，并让淡出循环停手
        fadeGuard++
        player?.setVolume(1f)
        val st = _play.value
        // 列表为空（续听点还没生成出来）时别调 play()，否则会无声结束
        if (st.chapter == ch && st.readyGroups > playBase) {
            player?.play()
        } else {
            playFromGroup(st.curGroup.coerceAtLeast(playBase))
        }
        ensureService()
    }

    fun pause() {
        // 清掉「等音频就绪后自动开播 / 连播」的意图，否则暂停后组准备好会自己响
        pendingSeek = null
        waitingNext = false
        player?.pause()
        _play.update {
            it.copy(phase = if (it.chapter >= 0) PlaybackPhase.Paused else PlaybackPhase.Idle)
        }
    }

    /** 通知栏/锁屏：播放暂停一键切换 */
    fun togglePlayPause() {
        if (_play.value.playing) pause() else resume()
    }

    /** 通知栏/锁屏：下一章（从头自动开播） */
    fun nextChapter() {
        val ch = curCh
        val b = _book.value ?: return
        if (ch >= 0 && ch + 1 < b.chapters.size) open(ch + 1, OpenIntent.Listen(0))
    }

    /** 通知栏/锁屏：上一章（从头自动开播） */
    fun prevChapter() {
        val ch = curCh
        _book.value ?: return
        if (ch - 1 >= 0) open(ch - 1, OpenIntent.Listen(0))
    }

    /** 组内定位：该组还没合成好就先记下来，好了再从 offsetMs 出声 */
    fun seekTo(group: Int, offsetMs: Int) {
        val ch = curCh
        if (ch < 0) return
        if (!engineReady) {
            _status.value = "本地引擎不可用（模型加载失败），暂时只能阅读"
            return
        }
        if (group < playBase) {
            // 往播放列表之前拖：重开本章，列表从该组开始
            openChapter(ch, group, offsetMs)
            return
        }
        if (group >= readyGroups) {
            pendingSeek = group to offsetMs
            _play.update { it.copy(phase = PlaybackPhase.WaitingAudio) }
            request(ch, AudioTaskManager.Prio.HIGH, group)
            return
        }
        player?.seekInGroup(group - playBase, offsetMs.toLong())
        val bid = bookId
        scope.launch { progress?.saveAudio(bid, ch, group) }
    }

    fun seekGroup(group: Int) {
        seekTo(group, 0)
    }

    fun setSpeed(speed: Float) {
        _speed.value = speed
        player?.setSpeed(speed)
        progress?.setSpeed(speed)
    }

    /** 停止：停声 + 停合成（当前这组做完就退）。保留章节，按播放键可以原地重来 */
    fun stopAll() {
        taskQueue.invalidate()
        // 停之前记下当前组：续播要从这里继续，不能回章首
        val pos = _play.value.curGroup.coerceAtLeast(playBase)
        pendingSeek = null
        waitingNext = false
        loadedCount = 0
        readyGroups = playBase
        player?.stop()
        // 停止就别在前台挂着了
        appContext?.let { HearBookPlaybackService.stopService(it) }
        _play.value = PlayState(
            chapter = curCh,
            phase = if (curCh >= 0) PlaybackPhase.Paused else PlaybackPhase.Idle,
            // playBase 必须跟内部字段一致：抽屉进度按对外状态算，续播按字段算
            playBase = playBase,
            curGroup = pos,
            totalGroups = curRanges.size,
        )
        _tasks.update { m ->
            m.filterValues { it.state == TaskState.READY }
        }
    }

    // ---------------- 睡眠定时 ----------------

    private var sleepJob: Job? = null

    /** 睡眠淡出代号：用户恢复播放或重设定时会让正在跑的淡出立刻作废 */
    @Volatile private var fadeGuard = 0
    private val _sleepMinutes = MutableStateFlow(0)

    /** 剩余定时分钟数，0 = 未开启 */
    val sleepMinutes: StateFlow<Int> = _sleepMinutes

    /** minutes <= 0 表示取消 */
    fun setSleepTimer(minutes: Int) {
        sleepJob?.cancel()
        sleepJob = null
        fadeGuard++
        player?.setVolume(1f)
        if (minutes <= 0) {
            _sleepMinutes.value = 0
            _status.value = "已取消睡眠定时"
            return
        }
        _sleepMinutes.value = minutes
        _status.value = "睡眠定时：$minutes 分钟后暂停"
        val myFade = ++fadeGuard
        sleepJob = scope.launch {
            val totalMs = minutes * 60_000L
            // 最后 30 秒逐渐把音量降下来，不要突然掐断
            val fadeMs = 30_000L
            if (totalMs > fadeMs) {
                delay(totalMs - fadeMs)
                val steps = 30
                for (i in 1..steps) {
                    // 用户中途恢复播放/重设定时：淡出作废，别再往下压音量
                    if (fadeGuard != myFade) return@launch
                    player?.setVolume(1f - i.toFloat() / steps)
                    delay(fadeMs / steps)
                }
            } else {
                delay(totalMs)
            }
            withContext(Dispatchers.Main) {
                if (fadeGuard != myFade) return@withContext
                pause()
                player?.setVolume(1f)
                _sleepMinutes.value = 0
                _status.value = "睡眠定时结束，已暂停"
            }
        }
    }

    /** 外部（音频管理页）删了文件后刷新"已完成"标记 */
    fun refreshChapters() {
        scope.launch { refreshReady() }
    }

    /** 紧急停止：停播放 + 强行销毁本地合成引擎 */
    fun panicStop() {
        stopAll()
        scope.launch { runCatching { tts?.close() } }
        HearBookLog.warn("急停", "已停止播放并销毁 TTS 引擎")
        _status.value = "已停止所有声音"
    }

    /** 只改听书标志并落盘，不触发开章 */
    private fun applyHearFlag(on: Boolean) {
        hearOn = on
        _hearMode.value = on
        progress?.setHearMode(on)
    }

    fun setHearMode(on: Boolean) {
        applyHearFlag(on)
        if (!on) {
            stopAll()
            _status.value = "纯阅读模式"
        } else {
            val ch = curCh
            if (ch >= 0 && _reader.value != null) open(ch, OpenIntent.Listen())
            else _status.value = "听书模式已开"
        }
    }

    /** App 退到后台：没开「后台播放」就暂停，避免声音在后台继续 */
    fun onAppBackgrounded() {
        if (!isInited) return
        if (_bgPlay.value) return
        if (!_play.value.playing) return
        pause()
        _status.value = "已切到后台：后台播放未开启，已暂停"
    }

    /** 后台播放开关：关掉就撤前台服务，通知栏不再保活 */
    fun setBgPlay(on: Boolean) {
        progress?.setBgPlay(on)
        _bgPlay.value = on
        if (!on) {
            appContext?.let { HearBookPlaybackService.stopService(it) }
        } else if (_play.value.playing) {
            ensureService()
        }
    }

    /** 正在出声才拉前台服务；没拿到 Context 就安静跳过 */
    private fun ensureService() {
        if (!_bgPlay.value) return
        appContext?.let { runCatching { HearBookPlaybackService.start(it) } }
    }

    /** 给 MediaSessionService 用：拿到底层 ExoPlayer（必要时创建） */
    fun exoPlayerForService(): androidx.media3.exoplayer.ExoPlayer? = runCatching {
        player?.ensureExo()
    }.getOrNull()

    // ---------------- 批量 / 预取 ----------------

    fun batchChapters(indices: List<Int>) {
        if (!hearOn) {
            _status.value = "听书模式是关的"
            return
        }
        if (sig.isEmpty()) {
            _status.value = "还没准备好音频签名，重开一次书试试"
            return
        }
        if (!engineReady) {
            _status.value = "本地引擎不可用（模型加载失败），暂时不能生成音频"
            return
        }
        // 批量只生成，绝不自动出声
        pendingSeek = null
        val list = indices.filter { it >= 0 && !_ready.value.contains(it) }
        list.forEach { request(it, AudioTaskManager.Prio.LOW) }
        HearBookLog.info("批量", "加入队列 ${list.size} 章")
        _status.value = "已加入批量队列：${list.size} 章（完成的会自动跳过）"
    }

    fun cancelBatch() {
        taskQueue.cancelLowPriority()
        _status.value = "已停止批量（当前这组会做完）"
    }

    fun prefetchFrom(chapter: Int) {
        if (!hearOn) return
        val b = _book.value ?: return
        if (sig.isEmpty()) return
        val end = minOf(chapter + (progress?.prefetchAhead() ?: PREFETCH_AHEAD), b.chapters.size - 1)
        for (i in (chapter + 1)..end) {
            if (_ready.value.contains(i)) continue
            request(i, AudioTaskManager.Prio.NORMAL)
        }
    }

    // ---------------- 任务队列 ----------------

    private fun request(chapter: Int, prio: AudioTaskManager.Prio, startFrom: Int = 0) {
        if (sig.isEmpty() || !engineReady) return
        val cur = _tasks.value[chapter]
        if (cur?.state != TaskState.READY) {
            _tasks.update { m ->
                m + (chapter to (m[chapter] ?: ChapterTask(chapter, 0, 0, TaskState.QUEUED))
                        .copy(state = TaskState.QUEUED))
            }
        }
        taskQueue.request(chapter, prio, startFrom)
    }

    private suspend fun runChapter(ch: Int, req: AudioTaskManager.Req) {
        val r = repo ?: return
        val t = tts ?: return
        if (!engineReady) return
        val bid = bookId
        if (bid.isEmpty() || sig.isEmpty()) return
        val mySig = sig
        val myFirst = firstGroupSize
        val mySize = groupSize
        val startFrom = req.startFrom
        val myGen = taskQueue.beginRun(ch, req.prio)

        try {
            val chapter = r.readChapter(bid, ch) ?: return
            // 当前章复用界面已解析的结果，保证合成组界和显示组界一致；
            // 后台章走统一入口解析
            val parsed = if (ch == curCh && curSentences.isNotEmpty() && curRanges.isNotEmpty()) null
            else ChapterLoader.parse("", chapter.content, myFirst, mySize)
            val sentences = parsed?.sentences ?: curSentences
            val ranges = parsed?.ranges ?: curRanges

            if (ranges.isEmpty()) {
                r.markChapterReady(bid, ch, mySig)
                markReady(ch, myGen, bid, mySig)
                return
            }
            val total = ranges.size

            // 签名变了就清掉旧音频（换引擎/改分组/改解析规则）
            val restarted = r.beginChapterAudio(bid, ch, mySig)
            if (restarted && ch == curCh) {
                loadedCount = 0
                readyGroups = playBase
                curDurations = List(total) { 0 }
                player?.reset()
            }
            val saved = if (restarted) null else r.readGroups(bid, ch)

            if (saved != null && saved.size == total && r.isChapterReady(bid, ch, mySig)) {
                markReady(ch, myGen, bid, mySig)
                return
            }

            publishTask(ch, saved?.count { it.durMs > 0 } ?: 0, total, TaskState.RUNNING)
            val metas = mutableListOf<GroupMeta>()
            var haveAudio = 0
            val chapterT0 = SystemClock.elapsedRealtime()

            for (i in ranges.indices) {
                if (taskQueue.shouldAbort(myGen, ch, i)) {
                    HearBookLog.warn(
                        "合成",
                        "第${ch + 1}章 中断于组${i + 1}/$total，已完成 $haveAudio 组"
                    )
                    if (metas.isNotEmpty()) r.writeGroups(bid, ch, metas)
                    publishTask(ch, haveAudio, total, TaskState.QUEUED)
                    // 被更高优先级抢占：把本章按原优先级放回队列，从断点继续；
                    // 会话重置/切书则不回队（gen 或 bookId 已变）
                    // 已有同章新请求（比如远跳）时别再补一个旧起点，交给队列里的新起点
                    if (taskQueue.generation() == myGen && bookId == bid && !taskQueue.contains(ch)) {
                        request(ch, req.prio, i)
                    }
                    return
                }
                val range = ranges[i]
                val file = r.groupFile(bid, ch, i)
                val text = range.joinToString("") { sentences.getOrNull(it) ?: "" }
                val chars = text.length
                val exists = r.isAudioFileOk(file)

                // 跳段：用户从第 startFrom 组开始听，前面的组不生成；占位保持下标对齐
                if (!exists && i < startFrom) {
                    metas.add(GroupMeta(i, range.first, range.last, chars, 0))
                    continue
                }

                val t0 = SystemClock.elapsedRealtime()
                val durMs: Int = if (exists) {
                    saved?.getOrNull(i)?.durMs?.takeIf { it > 0 }
                        ?: WavUtils.durationMsOf(file, t.sampleRate)
                } else if (text.isBlank()) {
                    WavUtils.writeSilence(file, t.sampleRate, 250)
                    250
                } else {
                    // 「开始」日志：用来区分「没开始合成」和「合成了但卡住」
                    HearBookLog.info("合成", "第${ch + 1}章 组${i + 1}/$total ${chars}字 开始…")
                    t.synthesizeTo(text, file)
                }
                if (!exists) {
                    // 合成期间被作废（切书/清缓存/用户跳章）：刚写的文件删掉，别再发布
                    if (taskQueue.generation() != myGen) {
                        runCatching { file.delete() }
                        return
                    }
                    HearBookLog.info(
                        "合成",
                        "第${ch + 1}章 组${i + 1}/$total ${chars}字 " +
                                "${SystemClock.elapsedRealtime() - t0}ms"
                    )
                }

                metas.add(GroupMeta(i, range.first, range.last, chars, durMs))
                // 每 5 组落一次盘：原来每组都重写整个列表，一章 N 组是 O(N²)。
                // 丢数据风险很小——重跑时 exists 的音频会被复用，元数据可重算。
                if (metas.size % 5 == 0) r.writeGroups(bid, ch, metas)
                if (durMs > 0) haveAudio++
                publishTask(ch, haveAudio, total, TaskState.RUNNING)
                onGroupReady(ch, i, file, durMs, myGen, bid, mySig)
                if (ch == curCh) {
                    generatedCount = haveAudio
                    _play.update { it.copy(generated = haveAudio) }
                }
            }

            // 章末兜底落盘（配合循环里每 5 组的增量写）
            r.writeGroups(bid, ch, metas)

            val allDone = haveAudio >= total
            if (allDone) {
                r.markChapterReady(bid, ch, mySig)
                publishTask(ch, total, total, TaskState.READY)
                markReady(ch, myGen, bid, mySig)
            } else {
                // 跳段生成：本章不完整，标记回"未完成"，下次从头补
                publishTask(ch, haveAudio, total, TaskState.QUEUED)
                if (ch == curCh) _play.update { it.copy(phase = if (it.playing) PlaybackPhase.Playing else PlaybackPhase.Paused) }
                prefetchFrom(ch)
            }
            HearBookLog.info(
                "合成",
                "第${ch + 1}章 收尾 ${haveAudio}/$total 组，" +
                        "共 ${SystemClock.elapsedRealtime() - chapterT0}ms"
            )
            // 每章生成完都做一次池维护（原来只对当前章做，批量生成时永远不淘汰）
            enforcePoolLater(ch)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 任务已作废（取消导致的 Cancelled 错误）：不是失败，直接退
            if (taskQueue.generation() != myGen) return
            // 合成失败也要把「合成中」放掉，否则界面会一直转圈等一组永远不会来的音频
            if (ch == curCh) _play.update { it.copy(phase = if (it.playing) PlaybackPhase.Playing else PlaybackPhase.Paused) }
            publishTaskError(ch, e.message ?: "合成失败")
            HearBookLog.error("合成", "第 ${ch + 1} 章失败：${e.message}")
            _status.value = "第 ${ch + 1} 章合成失败：${e.message}"
        } finally {
            taskQueue.endRun()
        }
    }

    // ---------------- 回调 ----------------

    private fun onGroupReady(
        ch: Int, group: Int, file: File, durMs: Int,
        expectGen: Int, expectBook: String, expectSig: String,
    ) {
        if (ch != curCh) return
        // 快速切书时旧书的合成回调可能晚到：gen/book/sig 任一变化都丢弃
        synchronized(lock) {
            if (taskQueue.generation() != expectGen || bookId != expectBook || sig != expectSig) return
        }
        // 播放列表从 playBase 开始连续追加，前面的组不占位
        if (group == playBase + loadedCount) {
            player?.append(file, curMediaMeta)
            loadedCount++
            readyGroups = playBase + loadedCount
        }
        if (group < curDurations.size) {
            val list = curDurations.toMutableList()
            list[group] = durMs
            curDurations = list
        }
        _play.update {
            it.copy(
                readyGroups = readyGroups,
                knownMs = curDurations.take(readyGroups.coerceAtMost(curDurations.size)).sum()
            )
        }

        val want = pendingSeek
        if (want != null && want.first < readyGroups) {
            pendingSeek = null
            player?.seekInGroup(want.first - playBase, want.second.toLong())
            player?.play()
            ensureService()
            _play.update { it.copy(phase = if (it.playing) PlaybackPhase.Playing else PlaybackPhase.Paused) }
            _status.value = "在播：第 ${want.first + 1}/${curRanges.size} 组"
        } else if (waitingNext) {
            waitingNext = false
            player?.seekToGroup(loadedCount - 1)
            player?.play()
            ensureService()
            _play.update { it.copy(phase = if (it.playing) PlaybackPhase.Playing else PlaybackPhase.Paused) }
        }
    }

    private fun markReady(ch: Int, expectGen: Int, expectBook: String, expectSig: String) {
        // 任务已作废就不再写完成集合，避免清缓存/切书后残留
        if (taskQueue.generation() != expectGen) return
        synchronized(lock) { if (bookId != expectBook || sig != expectSig) return }
        _ready.update { it + ch }
        val total = _tasks.value[ch]?.total ?: 0
        publishTask(ch, total, total, TaskState.READY)
        HearBookLog.info("完成", "第 ${ch + 1} 章已生成（$total 组）")
        // 预取/批量生成的章也打一次访问戳：否则 LRU 淘汰会先把刚预取好的章删掉，
        // 用户顺着听下去反而要重新合成
        val bid = bookId
        scope.launch { runCatching { repo?.touchChapter(bid, ch) } }
        if (ch == curCh) {
            _play.update { it.copy(phase = if (it.playing) PlaybackPhase.Playing else PlaybackPhase.Paused) }
            prefetchFrom(ch)
        }
    }

    private fun onPlayerGroupChanged(mediaIndex: Int) {
        val ch = curCh
        if (ch < 0) return
        val group = playBase + mediaIndex
        if (group !in playBase until readyGroups) return
        val bid = bookId
        scope.launch { progress?.saveAudio(bid, ch, group) }
    }

    private fun onChapterEnded() {
        if (!hearOn) return
        val ch = curCh
        if (ch < 0) return
        val total = curRanges.size
        if (total == 0) return

        if (readyGroups < total) {
            waitingNext = true
            _play.update { it.copy(phase = PlaybackPhase.WaitingAudio) }
            _status.value = "等后面音频生成…"
            return
        }
        // 只有还停在阅读页听书时才连播
        if (_reader.value?.chapter != ch) return
        if (progress?.autoNext() == false) {
            _status.value = "本章播完（已关闭自动连播）"
            return
        }
        val b = _book.value ?: return
        val next = ch + 1
        if (next >= b.chapters.size) {
            _status.value = "全书播完了"
            return
        }
        _status.value = "自动播放第 ${next + 1} 章"
        openChapter(next, 0)
        ensureService()
    }

    /**
     * 播放态分发：位置Tick只走 [_positionMs]；
     * 组/句/播放态等结构变化才写 [_play]，且内容没变不发射（StateFlow 按 equals 去重）。
     */
    private fun publishPlay(mediaIndex: Int, pos: Int, playing: Boolean) {
        val st = _play.value
        if (st.chapter != curCh || curCh < 0) return
        _positionMs.value = pos

        val group = playBase + mediaIndex
        val durations = curDurations
        // 句级高亮：已播时长占该组时长的比例，换算成组内字数位置
        val dur = durations.getOrNull(group) ?: 0
        val offs = curCharOffsets.getOrNull(group)
        val ranges = curRanges
        var sentence = -1
        if (dur > 0 && offs != null && offs.size > 1) {
            val charPos = (pos.toLong() * offs.last() / dur).toInt()
            val k = offs.indexOfLast { it <= charPos }.coerceIn(0, offs.size - 2)
            val r = ranges.getOrNull(group)
            if (r != null) sentence = r.first + k
        }
        // 组之前的时长和只在换组时重算（组内Tick不重算）
        var base = st.groupBaseMs
        if (group != st.curGroup) {
            base = 0
            for (i in 0 until minOf(group, durations.size)) base += durations[i]
        }

        val nextPhase = when {
            playing -> PlaybackPhase.Playing
            st.phase == PlaybackPhase.Playing -> PlaybackPhase.Paused
            else -> st.phase
        }
        val next = st.copy(
            phase = nextPhase,
            curGroup = group,
            curSentence = sentence,
            groupBaseMs = base,
        )
        if (next != st) _play.value = next
    }

    private fun publishTask(ch: Int, done: Int, total: Int, state: TaskState) {
        _tasks.update { m ->
            val old = m[ch]
            val t = if (total > 0) total else (old?.total ?: 0)
            m + (ch to ChapterTask(ch, done, t, state, null))
        }
    }

    private fun publishTaskError(ch: Int, msg: String) {
        _tasks.update { m ->
            val old = m[ch] ?: ChapterTask(ch, 0, 0, TaskState.QUEUED)
            m + (ch to old.copy(state = TaskState.FAILED, error = msg))
        }
    }
}
