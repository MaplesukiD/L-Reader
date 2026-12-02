package com.github.maplesukid.lreader.hearbook

import android.content.Context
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

    enum class Prio { HIGH, NORMAL, LOW }
    enum class TaskState { QUEUED, RUNNING, READY, FAILED }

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
        val playing: Boolean = false,
        val preparing: Boolean = false,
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
    )

    private const val PREFETCH_AHEAD = 5

    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var repo: HearBookRepository? = null
    private var tts: HearBookTts? = null
    private var player: HearBookPlayer? = null
    private var progress: HearBookProgress? = null
    /** 应用 Context，启动/停止前台服务用 */
    private var appContext: Context? = null

    private val _book = MutableStateFlow<BookMeta?>(null)
    val book: StateFlow<BookMeta?> = _book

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

    private val _reader = MutableStateFlow<ReaderState?>(null)
    val reader: StateFlow<ReaderState?> = _reader

    /** 正在「开书直达某章」：为 true 时界面别先闪一下目录 */
    private val _openingChapter = MutableStateFlow(false)
    val openingChapter: StateFlow<Boolean> = _openingChapter

    private val _play = MutableStateFlow(PlayState())
    val play: StateFlow<PlayState> = _play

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
    @Volatile private var bookId: String = ""
    @Volatile private var sig: String = ""
    @Volatile private var groupSize: Int = 400
    @Volatile private var hearOn: Boolean = true

    // 当前打开的章
    @Volatile private var curCh: Int = -1
    @Volatile private var curSentences: List<String> = emptyList()
    @Volatile private var curRanges: List<IntRange> = emptyList()
    @Volatile private var curParagraphs: List<IntRange> = emptyList()
    @Volatile private var curDurations: List<Int> = emptyList()
    /** 播放列表第 0 项对应的组号（跳段播放时前面的组不进列表） */
    @Volatile private var playBase: Int = 0
    /** 播放列表里从 playBase 起连续可播的组数 */
    @Volatile private var loadedCount: Int = 0
    /** 本章实际已生成的文件数（UI 进度用） */
    @Volatile private var generatedCount: Int = 0
    /** 首组字数：小一点，保证快速起播 */
    @Volatile private var firstGroupSize: Int = 120
    /** 每组内每句的字数前缀和：offs[0]=0，offs[k+1]=offs[k]+第k句字数（句级定位用） */
    @Volatile private var curCharOffsets: List<IntArray> = emptyList()
    @Volatile private var readyGroups: Int = 0
    /** 待定位：(组, 组内偏移毫秒)。合成还没到位时先记下，好了再跳过去 */
    @Volatile private var pendingSeek: Pair<Int, Int>? = null
    @Volatile private var waitingNext: Boolean = false

    // 任务队列
    /** 一次排队：优先级 + 从第几组开始生成（跳段时前面的组不生成） */
    private data class Req(val prio: Prio, val startFrom: Int)

    private val pending = LinkedHashMap<Int, Req>()
    private var runningChapter = -1
    private var runningPrio: Prio? = null
    private var workerJob: Job? = null
    private var gen = 0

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

    val voiceLabel: String
        get() = "${TtsModels.byId(ttsModel).name} · ${TtsModels.voiceName(ttsModel, ttsVoice)}"

    /** 音色页读当前状态：(modelId, voiceId, dialogVoiceId) */
    fun voiceState(): Triple<String, Int, Int> = Triple(ttsModel, ttsVoice, dialogVoice)

    /** 换音色：写设置、重算签名，旧音频按新签名重新生成 */
    fun setVoice(model: String, voice: Int, dialog: Int) {
        if (model == ttsModel && voice == ttsVoice && dialog == dialogVoice) return
        ttsModel = model
        ttsVoice = voice
        dialogVoice = dialog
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
    private fun invalidateWorkers() {
        synchronized(lock) {
            gen += 1
            pending.clear()
            runningPrio = null
        }
        workerJob?.cancel()
        workerJob = null
    }

    /** 清空音频文件后，把内存里的"任务/已完成"状态也清掉，避免界面还显示已完成 */
    fun clearAudioState() {
        invalidateWorkers()
        _tasks.value = emptyMap()
        _ready.value = emptySet()
        _play.update { it.copy(generated = 0, readyGroups = playBase) }
        scope.launch { refreshReady() }
    }

    /** 从外部（音频管理页）直接打开某本书的某一章，等元数据就绪再开章 */
    fun openBookChapter(id: String, chapter: Int) {
        _openingChapter.value = true
        openBook(id)
        scope.launch {
            repeat(60) {
                if (_book.value?.id == id) {
                    withContext(Dispatchers.Main) { openChapter(chapter, 0) }
                    return@launch
                }
                delay(100)
            }
            // 超时没开成，别把界面卡在"加载中"
            _openingChapter.value = false
        }
    }

    fun openBook(id: String) {        stopAll()
        _play.value = PlayState()
        playBase = 0
        loadedCount = 0
        generatedCount = 0
        synchronized(lock) { bookId = id }
        _reader.value = null
        scope.launch {
            val r = repo ?: return@launch
            var meta = r.readMeta(id) ?: return@launch
            groupSize = meta.groupSize
            firstGroupSize = if (meta.firstGroupSize > 0) meta.firstGroupSize else 120
            val ap = progress?.audioProgress(id)
            savedAudioChapter = ap?.first ?: -1
            savedAudioGroup = ap?.second ?: 0
            sig = prepareSig()
            _book.value = r.readMeta(id) ?: meta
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
        stopAll()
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
    private suspend fun prepareSig(): String {
        val t = tts ?: return ""
        val skip = progress?.skipBrackets() ?: true
        t.configure(ttsModel, ttsVoice, dialogVoice, skip)
        engineReady = t.ensure()
        return HearBookRepository.signature(
            modelId = ttsModel,
            voiceId = ttsVoice,
            dialogVoiceId = dialogVoice,
            firstSize = firstGroupSize,
            restSize = groupSize,
            skipBrackets = skip,
        )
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
    fun openChapter(chapter: Int, autoPlayGroup: Int? = null, autoPlayOffsetMs: Int = 0) {
        val r = repo ?: return
        val b = _book.value ?: return
        if (chapter < 0 || chapter >= b.chapters.size) return

        player?.reset()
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
        _play.value = PlayState(chapter = chapter, preparing = hearOn, playBase = playBase)

        scope.launch {
            val ch = r.readChapter(bookId, chapter) ?: return@launch
            if (curCh != chapter) return@launch
            val (sents, paras) = TxtParser.splitByParagraph(ch.content)
            val ranges = TxtParser.groupSentencesAdaptive(sents, firstGroupSize, groupSize)
            if (curCh != chapter) return@launch
            curSentences = sents
            curRanges = ranges
            curParagraphs = paras
            curCharOffsets = buildCharOffsets(sents, ranges)

            // 一次读盘拿全（_sig + groups.json + 组文件），不再各自读一遍
            val info = r.loadChapterAudio(bookId, chapter, sig)
            curDurations = ranges.indices.map { i -> info.metas.getOrNull(i)?.durMs ?: 0 }
            generatedCount = info.generated
            r.touchChapter(bookId, chapter)

            // 只把 playBase 起连续存在的组灌进播放列表，前面的组不占位
            var n = 0
            while (playBase + n < ranges.size &&
                r.isAudioFileOk(r.groupFile(bookId, chapter, playBase + n))
            ) n++
            loadedCount = n
            for (i in 0 until n) player?.append(r.groupFile(bookId, chapter, playBase + i))
            readyGroups = playBase + n

            _reader.value = ReaderState(chapter, ch.title, sents, ranges, paras)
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
                    _play.update { it.copy(preparing = false) }
                }
            }

            if (!hearOn) {
                _status.value = "阅读模式：${ch.title}"
                return@launch
            }
            if (!engineReady) {
                // 不许卡在「合成中」：占位引擎没有可等的音频，直接退回可阅读状态
                _play.update { it.copy(preparing = false) }
                _status.value = "本地引擎不可用：模型加载失败，暂不出声"
                return@launch
            }
            val allReady = generatedCount >= ranges.size
            _status.value = if (allReady) "「${ch.title}」音频已备好（${ranges.size} 组），点播放"
            else "「${ch.title}」先看着，音频后台生成中…"

            // 从 playBase 开始生成（跳段时前面的组不再补）
            request(chapter, Prio.HIGH, playBase)
            if (allReady) prefetchFrom(chapter)
            enforcePoolLater(chapter)
        }
    }

    /** 组内每句的字数前缀和，句级定位用 */
    private fun buildCharOffsets(sents: List<String>, ranges: List<IntRange>): List<IntArray> =
        ranges.map { g ->
            val n = g.last - g.first + 1
            val arr = IntArray(n + 1)
            for (k in 0 until n) {
                arr[k + 1] = arr[k] + (sents.getOrNull(g.first + k)?.length ?: 0)
            }
            arr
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
        }
    }

    /** 阅读位置落盘：统一出口，UI 不直接操作 prefs */
    fun saveReadingPosition(chapter: Int, sentence: Int) {
        val bid = bookId
        scope.launch { progress?.saveText(bid, chapter, sentence) }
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
        _openingChapter.value = true
        scope.launch {
            val ch = r.readChapter(bookId, chapter)
            if (ch == null) {
                _openingChapter.value = false
                return@launch
            }
            val (sents, paras) = TxtParser.splitByParagraph(ch.content)
            val ranges = TxtParser.groupSentencesAdaptive(sents, firstGroupSize, groupSize)
            r.touchChapter(bookId, chapter)
            withContext(Dispatchers.Main) {
                _reader.value = ReaderState(chapter, ch.title, sents, ranges, paras, atEnd = atEnd)
                _openingChapter.value = false
            }
        }
    }

    /** 回到目录：保留声音（按需求：切页不连播，但声音不断） */
    fun closeReader() {
        _openingChapter.value = false
        _reader.value = null
        waitingNext = false
        // 关键：清掉"待自动开播"，否则后台补音频到那一组会突然自己响起来
        pendingSeek = null
    }

    /** 从书架/目录的迷你播放条回到阅读页：只恢复界面，不动播放器 */
    fun showReader() {
        val ch = curCh
        if (ch < 0) return
        val r = repo ?: return
        val sents = curSentences
        val ranges = curRanges
        if (sents.isNotEmpty() && ranges.isNotEmpty()) {
            val title = _book.value?.chapters?.getOrNull(ch)?.title ?: "第 ${ch + 1} 章"
            _reader.value = ReaderState(ch, title, sents, ranges, curParagraphs)
            _openingChapter.value = false
            return
        }
        scope.launch {
            val chapter = r.readChapter(bookId, ch) ?: return@launch
            val (s, paras) = TxtParser.splitByParagraph(chapter.content)
            val g = TxtParser.groupSentencesAdaptive(s, firstGroupSize, groupSize)
            curSentences = s
            curRanges = g
            curParagraphs = paras
            curCharOffsets = buildCharOffsets(s, g)
            _reader.value = ReaderState(ch, chapter.title, s, g, paras)
            _openingChapter.value = false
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
            _play.update { it.copy(playing = true, preparing = false) }
            _status.value = "在播：第 ${group + 1}/${curRanges.size} 组"
        } else {
            pendingSeek = group to offsetMs
            _play.update { it.copy(preparing = true) }
            _status.value = "正在生成第 ${group + 1} 组，好了就从这里出声…"
            request(ch, Prio.HIGH, group)
        }
    }

    fun resume() {
        val ch = curCh
        if (ch < 0) return
        if (_play.value.readyGroups > 0 && _play.value.chapter == ch) {
            player?.play()
        } else playFromGroup(_play.value.curGroup)
        ensureService()
    }

    fun pause() {
        // 清掉「等音频就绪后自动开播 / 连播」的意图，否则暂停后组准备好会自己响
        pendingSeek = null
        waitingNext = false
        player?.pause()
    }

    // ---------------- 切页断点续播 ----------------

    /** 因为切换 tab 而暂停：记一笔，回到阅读页时自动接着播 */
    @Volatile
    private var pausedByLeave = false

    /** 离开阅读页时调用：正在播就暂停，并标记"是切页导致的暂停" */
    fun pauseForLeave() {
        if (_play.value.playing) {
            pausedByLeave = true
            pause()
        }
    }

    /** 回到阅读页时调用：如果上次是切页导致的暂停，就从原位置继续，用户无感 */
    fun resumeAfterLeave() {
        if (!pausedByLeave) return
        pausedByLeave = false
        val r = _reader.value ?: return
        if (_play.value.chapter != r.chapter) return
        if (_play.value.playing) return
        resume()
    }

    private fun clearLeavePause() {
        pausedByLeave = false
    }

    /** 通知栏/锁屏：播放暂停一键切换 */
    fun togglePlayPause() {
        if (_play.value.playing) pause() else resume()
    }

    /** 通知栏/锁屏：下一章（从头自动开播） */
    fun nextChapter() {
        val ch = curCh
        val b = _book.value ?: return
        if (ch >= 0 && ch + 1 < b.chapters.size) openChapter(ch + 1, 0)
    }

    /** 通知栏/锁屏：上一章（从头自动开播） */
    fun prevChapter() {
        val ch = curCh
        _book.value ?: return
        if (ch - 1 >= 0) openChapter(ch - 1, 0)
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
            _play.update { it.copy(preparing = true) }
            request(ch, Prio.HIGH, group)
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
        clearLeavePause()
        synchronized(lock) {
            gen += 1
            pending.clear()
            runningPrio = null
        }
        pendingSeek = null
        waitingNext = false
        loadedCount = 0
        readyGroups = playBase
        player?.stop()
        // 停止就别在前台挂着了
        appContext?.let { HearBookPlaybackService.stopService(it) }
        _play.value = PlayState(chapter = curCh, totalGroups = curRanges.size)
        _tasks.update { m ->
            m.filterValues { it.state == TaskState.READY }
        }
    }

    // ---------------- 睡眠定时 ----------------

    private var sleepJob: Job? = null
    private val _sleepMinutes = MutableStateFlow(0)

    /** 剩余定时分钟数，0 = 未开启 */
    val sleepMinutes: StateFlow<Int> = _sleepMinutes

    /** minutes <= 0 表示取消 */
    fun setSleepTimer(minutes: Int) {
        sleepJob?.cancel()
        sleepJob = null
        player?.setVolume(1f)
        if (minutes <= 0) {
            _sleepMinutes.value = 0
            _status.value = "已取消睡眠定时"
            return
        }
        _sleepMinutes.value = minutes
        _status.value = "睡眠定时：$minutes 分钟后暂停"
        sleepJob = scope.launch {
            val totalMs = minutes * 60_000L
            // 最后 30 秒逐渐把音量降下来，不要突然掐断
            val fadeMs = 30_000L
            if (totalMs > fadeMs) {
                delay(totalMs - fadeMs)
                val steps = 30
                for (i in 1..steps) {
                    player?.setVolume(1f - i.toFloat() / steps)
                    delay(fadeMs / steps)
                }
            } else {
                delay(totalMs)
            }
            withContext(Dispatchers.Main) {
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

    fun setHearMode(on: Boolean) {
        hearOn = on
        _hearMode.value = on
        progress?.setHearMode(on)
        if (!on) {
            stopAll()
            _status.value = "纯阅读模式"
        } else {
            val ch = curCh
            if (ch >= 0 && _reader.value != null) openChapter(ch)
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
        list.forEach { request(it, Prio.LOW) }
        HearBookLog.info("批量", "加入队列 ${list.size} 章")
        _status.value = "已加入批量队列：${list.size} 章（完成的会自动跳过）"
    }

    fun cancelBatch() {
        synchronized(lock) {
            val it = pending.entries.iterator()
            while (it.hasNext()) if (it.next().value.prio == Prio.LOW) it.remove()
        }
        _status.value = "已停止批量（当前这组会做完）"
    }

    fun prefetchFrom(chapter: Int) {
        if (!hearOn) return
        val b = _book.value ?: return
        if (sig.isEmpty()) return
        val end = minOf(chapter + (progress?.prefetchAhead() ?: PREFETCH_AHEAD), b.chapters.size - 1)
        for (i in (chapter + 1)..end) {
            if (_ready.value.contains(i)) continue
            request(i, Prio.NORMAL)
        }
    }

    // ---------------- 任务队列 ----------------

    private fun request(chapter: Int, prio: Prio, startFrom: Int = 0) {
        if (sig.isEmpty() || !engineReady) return
        synchronized(lock) {
            val old = pending[chapter]
            if (old == null || prio.ordinal <= old.prio.ordinal) {
                // HIGH 是用户主动跳段，以它为准；其余取更靠前的位置
                val start = if (prio == Prio.HIGH) startFrom
                else minOf(old?.startFrom ?: startFrom, startFrom)
                pending[chapter] = Req(prio, start)
            }
        }
        val cur = _tasks.value[chapter]
        if (cur?.state != TaskState.READY) {
            _tasks.update { m ->
                m + (chapter to (m[chapter] ?: ChapterTask(chapter, 0, 0, TaskState.QUEUED))
                        .copy(state = TaskState.QUEUED))
            }
        }
        kick()
    }

    private fun kick() {
        if (!hearOn || !engineReady) return
        synchronized(lock) {
            if (workerJob?.isActive == true) return
            workerJob = scope.launch { workerLoop() }
        }
    }

    private suspend fun workerLoop() {
        while (true) {
            val next = synchronized(lock) {
                val n = pickNext()
                if (n == null) {
                    workerJob = null
                    null
                } else n
            } ?: return
            try {
                runChapter(next.first, next.second)
            } catch (e: CancellationException) {
                synchronized(lock) { workerJob = null }
                throw e
            } catch (_: Exception) {
                // 单章失败不影响后面的任务
            }
        }
    }

    private fun pickNext(): Pair<Int, Req>? {
        var bestKey = -1
        var bestReq: Req? = null
        for ((k, v) in pending) {
            val bp = bestReq
            val better = bp == null || v.prio.ordinal < bp.prio.ordinal ||
                    (v.prio.ordinal == bp.prio.ordinal && bestKey >= 0 && k < bestKey)
            if (better) {
                bestKey = k
                bestReq = v
            }
        }
        val p = bestReq ?: return null
        pending.remove(bestKey)
        return bestKey to p
    }

    private suspend fun runChapter(ch: Int, req: Req) {
        val r = repo ?: return
        val t = tts ?: return
        if (!engineReady) return
        val bid = bookId
        if (bid.isEmpty() || sig.isEmpty()) return
        val mySig = sig
        val myFirst = firstGroupSize
        val mySize = groupSize
        val startFrom = req.startFrom
        val myGen = synchronized(lock) {
            runningChapter = ch
            runningPrio = req.prio
            gen
        }

        try {
            val chapter = r.readChapter(bid, ch) ?: return
            val sentences = if (ch == curCh && curSentences.isNotEmpty()) curSentences
            else TxtParser.splitSentences(chapter.content)
            val ranges = if (ch == curCh && curRanges.isNotEmpty()) curRanges
            else TxtParser.groupSentencesAdaptive(sentences, myFirst, mySize)

            if (ranges.isEmpty()) {
                r.markChapterReady(bid, ch, mySig)
                markReady(ch)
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
                markReady(ch)
                return
            }

            publishTask(ch, saved?.count { it.durMs > 0 } ?: 0, total, TaskState.RUNNING)
            val metas = mutableListOf<GroupMeta>()
            var haveAudio = 0
            val chapterT0 = SystemClock.elapsedRealtime()

            for (i in ranges.indices) {
                if (shouldAbort(myGen, bid, ch, i)) {
                    HearBookLog.warn(
                        "合成",
                        "第${ch + 1}章 中断于组${i + 1}/$total，已完成 $haveAudio 组"
                    )
                    if (metas.isNotEmpty()) r.writeGroups(bid, ch, metas)
                    publishTask(ch, haveAudio, total, TaskState.QUEUED)
                    // 被更高优先级抢占：把本章按原优先级放回队列，从断点继续；
                    // 会话重置/切书则不回队（gen 或 bookId 已变）
                    // 已有同章新请求（比如远跳）时别再补一个旧起点，交给队列里的新起点
                    if (synchronized(lock) { gen == myGen && bookId == bid && !pending.containsKey(ch) }) {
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
                markReady(ch)
            } else {
                // 跳段生成：本章不完整，标记回"未完成"，下次从头补
                publishTask(ch, haveAudio, total, TaskState.QUEUED)
                if (ch == curCh) _play.update { it.copy(preparing = false) }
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
            // 合成失败也要把「合成中」放掉，否则界面会一直转圈等一组永远不会来的音频
            if (ch == curCh) _play.update { it.copy(preparing = false) }
            publishTaskError(ch, e.message ?: "合成失败")
            HearBookLog.error("合成", "第 ${ch + 1} 章失败：${e.message}")
            _status.value = "第 ${ch + 1} 章合成失败：${e.message}"
        } finally {
            synchronized(lock) {
                runningChapter = -1
                runningPrio = null
            }
        }
    }

    private fun shouldAbort(myGen: Int, bid: String, ch: Int, curGroup: Int): Boolean = synchronized(lock) {
        if (gen != myGen) {
            HearBookLog.warn("合成", "第${ch + 1}章 中断：会话已重置（切书/停止/关听书）")
            return true
        }
        if (bookId != bid) {
            HearBookLog.warn("合成", "第${ch + 1}章 中断：已切换到别的书")
            return true
        }

        var bestKey = -1
        var bestReq: Req? = null
        for ((k, v) in pending) {
            val bp = bestReq
            val better = bp == null || v.prio.ordinal < bp.prio.ordinal ||
                    (v.prio.ordinal == bp.prio.ordinal && bestKey >= 0 && k < bestKey)
            if (better) {
                bestKey = k
                bestReq = v
            }
        }
        val best = bestReq ?: return false
        // 同一章又被请求
        if (bestKey == runningChapter) {
            // 远距离前跳：让出 worker 从新起点重启，别排队等它一路生成过去
            if (best.startFrom > curGroup + 1) return true
            pending.remove(bestKey)
            runningPrio = best.prio
            return false
        }
        val cur = runningPrio ?: return false
        if (best.prio.ordinal < cur.ordinal) {
            HearBookLog.warn(
                "合成",
                "第${ch + 1}章 中断：被第${bestKey + 1}章抢占（优先级 ${best.prio} > $cur）"
            )
            return true
        }
        false
    }

    // ---------------- 回调 ----------------

    private fun onGroupReady(
        ch: Int, group: Int, file: File, durMs: Int,
        expectGen: Int, expectBook: String, expectSig: String,
    ) {
        if (ch != curCh) return
        // 快速切书时旧书的合成回调可能晚到：gen/book/sig 任一变化都丢弃
        synchronized(lock) {
            if (gen != expectGen || bookId != expectBook || sig != expectSig) return
        }
        // 播放列表从 playBase 开始连续追加，前面的组不占位
        if (group == playBase + loadedCount) {
            player?.append(file)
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
            _play.update { it.copy(preparing = false) }
            _status.value = "在播：第 ${want.first + 1}/${curRanges.size} 组"
        } else if (waitingNext) {
            waitingNext = false
            player?.seekToGroup(loadedCount - 1)
            player?.play()
            ensureService()
            _play.update { it.copy(preparing = false) }
        }
    }

    private fun markReady(ch: Int) {
        _ready.update { it + ch }
        val total = _tasks.value[ch]?.total ?: 0
        publishTask(ch, total, total, TaskState.READY)
        HearBookLog.info("完成", "第 ${ch + 1} 章已生成（$total 组）")
        // 预取/批量生成的章也打一次访问戳：否则 LRU 淘汰会先把刚预取好的章删掉，
        // 用户顺着听下去反而要重新合成
        val bid = bookId
        scope.launch { runCatching { repo?.touchChapter(bid, ch) } }
        if (ch == curCh) {
            _play.update { it.copy(preparing = false) }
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
            _play.update { it.copy(preparing = true) }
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

        val next = st.copy(
            playing = playing,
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
