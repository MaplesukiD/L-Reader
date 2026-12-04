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
import com.github.maplesukid.tts.local.TtsModels
import java.io.File
import kotlin.math.abs

/**
 * 听书会话：进程级单例，音频状态不依赖 Composable。
 * 界面切走再回来，任务和播放都还在；切书/关开关/停止时 gen+1，正在跑的任务在下一个组边界自行退出。
 *
 * 合成优先级：HIGH(当前章，用户点了播放/打开了本章) > NORMAL(往后10章预取) > LOW(批量选章)
 */
object HearBookSession : GenerationScheduler.Deps {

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

    private val lock = Any()
    private val reading = ReadingSession()

    /** 阅读锚点：绑定 bookId，换书后不会读到上一本的位置 */
    fun anchorFor(chapter: Int): Int? = reading.anchorFor(bookId, chapter)

    /** 全工程唯一的"在哪一屏"状态：直接暴露 ReadingSession 的路由，不再另维护一份 */
    val route: StateFlow<ReadingSession.ReaderRoute> = reading.route

    /**
     * 打开书时直接落到目录页的哪个 tab（0=目录，1=标注，2=书签）。
     * 一次性的：ChapterPane 建组合时消费一次就清零，避免切书回来还停在旧 tab。
     */
    var pendingChapterTab: Int = -1
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    @Suppress("StaticFieldLeak")
    override var repo: HearBookRepository? = null
    override var tts: HearBookTts? = null
    @Suppress("StaticFieldLeak")
    override var player: HearBookPlayer? = null
    @Suppress("StaticFieldLeak")
    override var progress: HearBookProgress? = null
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

    /** 播放状态与播放器相关的可变字段集中在这里，Session 只做代理 */
    private val playback = PlaybackController()
    private val _play get() = playback.state
    val play: StateFlow<PlayState> = playback.play

    /**
     * 只暴露"正在播第几章"：目录/书架订阅这个，
     * 不再让它俩跟着每句播放位置一起重组。
     */
    /** 音量键翻页请求：Activity.onKeyDown 发射，阅读页消费（+1 下一页 / -1 上一页） */
    val pageTurnRequests = kotlinx.coroutines.flow.MutableSharedFlow<Int>(extraBufferCapacity = 1)

    /** 音量键当前是否归阅读页：搜索/抽屉/选区/二级页打开时交还系统音量 */
    @Volatile var volumeKeysArmed: Boolean = false

    val playingChapter: StateFlow<Int> = _play
        .map { it.chapter }
        .distinctUntilChanged()
        .stateIn(scope, kotlinx.coroutines.flow.SharingStarted.Eagerly, -1)

    /**
     * 播放位置（组内毫秒）：4 次/秒连续变化。
     * 单独一条流，只有进度条/时间文字订阅它；
     * [play] 只在组/句/播放态等结构变化时才发射，正文区不再被位置Tick拖累重组。
     * 状态本体在 PlaybackController，这里只做只读转发。
     */
    val positionMs: StateFlow<Int> get() = playback.positionMs

    /** 章页数表变化计数：页脚的「已读/全书页数」靠它刷新 */
    private val _pageCountTick = MutableStateFlow(0)
    val pageCountTick: StateFlow<Int> = _pageCountTick

    fun bumpPageCount() {
        _pageCountTick.update { it + 1 }
    }

    /** 给后台预分页读一章正文（不开章、不碰播放器） */
    suspend fun readChapterForPrefetch(bookId: String, chapter: Int): HearChapter? =
        withContext(Dispatchers.IO) { repo?.readChapter(bookId, chapter) }

    /** 各章生成任务：状态本体在 PlaybackController，这里只做只读转发 */
    val tasks: StateFlow<Map<Int, ChapterTask>> get() = playback.tasks

    /** 哪些章已生成完：状态本体在 GenerationScheduler，这里只做只读转发 */
    val ready: StateFlow<Set<Int>> get() = scheduler.ready

    private val _status = MutableStateFlow("")
    val status: StateFlow<String> = _status

    // 当前书/签名（同时是 GenerationScheduler.Deps 的输入：调度器只读不写）
    override var bookId: String
        get() = reading.bookId
        set(value) { reading.bookId = value }

    @Volatile override var sig: String = ""
    override var groupSize: Int
        get() = reading.groupSize
        set(value) { reading.groupSize = value }
    @Volatile override var hearOn: Boolean = true

    // 当前打开的章
    override var curCh: Int
        get() = reading.curCh
        set(value) { reading.curCh = value }
    override val curSentences: List<String> get() = reading.curSentences
    override val curRanges: List<IntRange> get() = reading.curRanges
    override val chapterCount: Int get() = _book.value?.chapters?.size ?: 0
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
    override var firstGroupSize: Int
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

    /**
     * 音频生成调度器：排队/抢占/合成/落盘/预取/淘汰。
     * lazy——构造时只存委托，第一次用时 Session 早已 init 完，不会拿到空 repo。
     * 生成侧的状态（任务表）住 PlaybackController，调度器只写不存；
     * 宿主状态走 Deps 接口进来，调度器只读不写。
     */
    private val scheduler by lazy { GenerationScheduler(scope, playback, this) }

    override fun reportStatus(text: String) {
        _status.value = text
    }

    override fun ensurePlaybackService() = ensureService()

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
        p.onChapterBoundary = { bid, ch -> onChapterBoundary(bid, ch) }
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
                playback.publishPlay(g, pos, playing, playbackSnapshot())
            }
        }
    }

    /**
     * publishPlay 需要的只读快照：章号、播放基址、每组时长、
     * 每组内字数前缀和、分组区间。controller 不持有这些状态，
     * 每次调用时由 Session 传一份当前值。
     */
    private fun playbackSnapshot() = PlaybackController.PlaybackSnapshot(
        chapter = curCh,
        playBase = playBase,
        durations = curDurations,
        charOffsets = curCharOffsets,
        ranges = curRanges,
        sampledStarts = playback.sampledStarts,
    )

    /** 整章合并文件的内存表示：文件 + 各组起始毫秒前缀和 */
    private data class MergedAudio(val file: File, val prefix: List<Int>)

    /**
     * 整章合并播放入口：全部组有效 + 合并文件校验通过才用。
     * 校验三件套：组元信息齐（durMs 全 >0）+ 磁盘组文件全在 +
     * 合并时长 ≈ 组时长和（容差只盖毫秒舍入，组被重写过的差得远，直接判过期删掉）。
     * 老章（整章早就齐了但没合并文件）：后台补拼一个，这次打开仍用分组播。
     */
    private fun useMergedChapter(
        bid: String,
        chapter: Int,
        bucket: String,
        groupCount: Int,
        info: HearBookRepository.ChapterAudioInfo,
    ): MergedAudio? {
        val r = repo ?: return null
        val metas = info.metas
        if (metas.size != groupCount || metas.any { it.durMs <= 0 }) return null
        if (metas.indices.any { !info.existing.contains(it) }) return null
        val mergedFile = r.mergedChapterFile(bid, chapter, bucket)
        if (!mergedFile.isFile) {
            scope.launch { runCatching { r.tryMergeChapter(bid, chapter, bucket, groupCount, sig) } }
            return null
        }
        val total = metas.sumOf { it.durMs.toLong() }
        val ms = WavUtils.durationMsOf(mergedFile).toLong()
        if (ms <= 0 || abs(ms - total) > maxOf(500L, groupCount * 2L)) {
            runCatching { mergedFile.delete() }
            return null
        }
        val prefix = ArrayList<Int>(groupCount)
        var acc = 0
        for (m in metas) {
            prefix.add(acc)
            acc += m.durMs
        }
        return MergedAudio(mergedFile, prefix)
    }

    val isInited: Boolean get() = repo != null

    /** 本地引擎是否可用：进书时加载模型，失败则整条音频链路降级为只读 */
    @Volatile
    override var engineReady: Boolean = false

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
            playback.clearTasks()
            scheduler.refreshReady()
        }
    }

    // ---------------- 书 ----------------

    /** 朗读选项（跳过括号等）变化：重算签名，旧音频按新规则重新生成 */
    fun onAudioOptionChanged() {
        invalidateWorkers()
        scope.launch {
            sig = prepareSig()
            playback.clearTasks()
            scheduler.refreshReady()
            _status.value = "朗读选项已更新，旧音频会按新规则重新生成"
        }
    }
    /** 让在途合成任务全部作废：清空音频、改朗读选项时用 */
    private fun invalidateWorkers() = scheduler.invalidate()

    /** 清缓存前调用：作废在途任务并等它退出，避免删完又被写回 */
    suspend fun quiesceAudioTasks() = scheduler.quiesce()

    /** 清空音频文件后，把内存里的"任务/已完成"状态也清掉，避免界面还显示已完成 */
    fun clearAudioState() {
        scheduler.clearAudioState()
        _play.update { it.copy(generated = 0, readyGroups = playBase) }
    }

    /** 从外部（音频管理页）直接打开某本书的某一章，等元数据就绪再开章 */
    /**
     * 音频管理页的「播放」：语义就是出声，不受当前阅读/听书模式影响。
     * 直接打开听书模式再开章，避免纯阅读状态下点播放却跳正文。
     */
    fun playBookChapter(id: String, chapter: Int) {
        // 只改标志，不调用 setHearMode：否则会先给旧书当前章起一次合成
        if (!hearOn) applyHearFlag(true)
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
                reading.setRoute(ReadingSession.ReaderRoute.Catalog(id))
            }
        }
    }

    fun openBookChapter(id: String, chapter: Int) {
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
                reading.setRoute(ReadingSession.ReaderRoute.Catalog(id))
            }
        }
    }

    fun openBook(id: String) {
        stopAll()
        // 换书清播放列表：别书的条目留着没用，还会干扰章节边界判断
        player?.reset()
        val gen = reading.beginOpen()
        reading.clearAnchor()
        reading.setRoute(ReadingSession.ReaderRoute.Catalog(id))
        playback.clearTasks()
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
            scheduler.refreshReady()
            // 老书（v2 时代导入的）没有 FTS 行：后台补一次，不挡开书
            scope.launch { runCatching { r.ensureFts(id) } }
            _status.value = if (engineReady) {
                "共 ${meta.chapters.size} 章 · 朗读音色：$voiceLabel"
            } else {
                "共 ${meta.chapters.size} 章 · 本地引擎不可用（模型加载失败），当前只能阅读"
            }
        }
    }

    fun backToShelf() {
        reading.beginOpen()
        reading.clearAnchor()
        reading.setRoute(ReadingSession.ReaderRoute.Shelf)
        stopAll()
        playback.clearTasks()
        _play.value = PlayState()
        playBase = 0
        loadedCount = 0
        generatedCount = 0
        synchronized(lock) { bookId = "" }
        sig = ""
        curCh = -1
        _reader.value = null
        _book.value = null
        playback.clearTasks()
        scheduler.clearReady()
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
                // 简繁：转换后的文本不同，音频必须分桶存放
                script = _book.value?.script ?: ScriptConverter.ORIG,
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

    // refreshReady 已搬进 GenerationScheduler（读盘 + 缓存 + 已完成集合都在那）。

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
        // 纯阅读不该动播放器：上一本书还在播时不能因为翻章被静默切断。
        // （切章不再 reset：播放列表按章保留，openChapterInternal 里 ensure + seek。）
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

            // 听书：先加载引擎，签名里才会有真实采样率。
            // 顺序反了会出现「WAV 按真实采样率写、签名记着模型常量」，下次开书整章判废重生成。
            if (hearOn && !engineReady) {
                engineReady = tts?.ensure() == true
                if (engineReady) {
                    val fresh = prepareSig()
                    if (fresh != sig && bookId == bid && reading.isCurrentOpen(openGen)) sig = fresh
                }
            }

            // 一次读盘拿全（_sig + groups.json + 组文件），不再各自读一遍
            val info = r.loadChapterAudio(bookId, chapter, sig)
            // 缺失/异常时长按字数插值补齐（只影响高亮与总时长显示，不写库）：
            // 跳段占位组（chars=0）自然保持 0，不会被估出奇怪的值
            val charCounts = ranges.map { rg -> rg.sumOf { sents.getOrNull(it)?.length ?: 0 } }
            val rawDurs = ranges.indices.map { i -> info.metas.getOrNull(i)?.durMs ?: 0 }
            curDurations = WavUtils.resolveDurations(charCounts, rawDurs)
            generatedCount = info.generated
            r.touchChapter(bookId, chapter)

            val cover = r.coverFile(bookId).takeIf { it.exists() }
            curMediaMeta = MediaMetadata.Builder()
                .setTitle("${b.name} · ${ch.title}")
                .setArtist(b.name)
                .apply { if (cover != null) setArtworkUri(android.net.Uri.fromFile(cover)) }
                .build()

            // 只把 playBase 起连续存在的组列出来，前面的组不占位。
            // 文件存在性来自 loadChapterAudio 的一次目录扫描，不再逐组 open 读头
            var n = 0
            while (playBase + n < ranges.size && info.existing.contains(playBase + n)) n++
            loadedCount = n
            readyGroups = playBase + n
            val bucket = HearBookRepository.bucketFor(sig)
            val chapterFiles = (0 until n).map { i ->
                (playBase + i) to r.groupFile(bookId, chapter, playBase + i, bucket)
            }

            val saved = ChapterLoader.sentenceIndexAt(
                parsed.sentenceStarts,
                progress?.savedOffset(bid, chapter) ?: 0,
            )
            reading.setAnchor(bid, chapter, saved)
            _reader.value = ReaderState(chapter, ch.title, sents, ranges, paras)
            reading.setRoute(ReadingSession.ReaderRoute.Reading(bid, chapter))
            _play.update { it.copy(
                chapter = chapter,
                totalGroups = ranges.size,
                readyGroups = readyGroups,
                generated = generatedCount,
                knownMs = curDurations.take(readyGroups.coerceAtMost(curDurations.size)).sum(),
            ) }

            // 播放列表是持久的：ensure 该章条目连续存在（快速切章直接复用），
            // 然后定位过去。pendingSeek 的目标还没生成就不清，等 onGroupReady 到了再跳。
            val want = pendingSeek
            val key = HearBookPlayer.keyOf(bid, chapter)
            val merged = useMergedChapter(bid, chapter, bucket, ranges.size, info)
            if (merged != null) {
                // 整章合并：单条目播整章，通知栏/锁屏进度条 natural 就是章粒度，可拖。
                // 起点按同一前缀和换算：pendingSeek 落目标组内，平时落 playBase 组起点。
                // （合并有效的充要条件就是全部组都在，want 目标一定在范围内）
                val startMs = if (want != null) {
                    pendingSeek = null
                    val g = want.first.coerceIn(merged.prefix.indices)
                    (merged.prefix[g] + want.second).toLong()
                } else {
                    merged.prefix.getOrElse(playBase.coerceIn(merged.prefix.indices)) { 0 }.toLong()
                }
                player?.openChapterMerged(key, merged.file, curMediaMeta, merged.prefix, startMs)
                if (want != null) {
                    player?.play()
                    ensureService()
                    _play.update { it.copy(phase = if (it.playing) PlaybackPhase.Playing else PlaybackPhase.Paused) }
                }
            } else if (want != null) {
                val idx = want.first - playBase
                if (idx in 0 until loadedCount) {
                    pendingSeek = null
                    player?.openChapter(key, chapterFiles, curMediaMeta, idx, want.second.toLong())
                    player?.play()
                    ensureService()
                    _play.update { it.copy(phase = if (it.playing) PlaybackPhase.Playing else PlaybackPhase.Paused) }
                } else {
                    player?.openChapter(key, chapterFiles, curMediaMeta, 0, 0)
                }
            } else {
                player?.openChapter(key, chapterFiles, curMediaMeta, 0, 0)
            }

            // 句起点采样：后台从组 wav 能量包络里量每句起点，高亮/从句播直接用。
            // 开章不同步等：先线性顶着，量出来自动换更准的（snapshot 每次现取）。
            // 合并播不影响：采样对象是组文件，合并只是换了条目组织，音频是同一批
            playback.sampledStarts = emptyMap()
            scope.launch(Dispatchers.IO) {
                val map = HashMap<Int, IntArray>()
                for (g in ranges.indices) {
                    if (bookId != bid || !reading.isCurrentOpen(openGen)) break
                    val n = ranges[g].last - ranges[g].first + 1
                    if (n <= 0) continue
                    val f = r.groupFile(bid, chapter, g, bucket)
                    if (!f.isFile) continue
                    val pcm = WavUtils.readPcmData(f) ?: continue
                    WavUtils.sentenceStartMs(pcm, n)?.let { map[g] = it }
                }
                if (bookId == bid && reading.isCurrentOpen(openGen)) {
                    playback.sampledStarts = map
                }
            }

            if (!hearOn) {
                _status.value = "阅读模式：${ch.title}"
                return true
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
            scheduler.invalidateIfRunningOther(chapter)
            scheduler.request(chapter, AudioTaskManager.Prio.HIGH, playBase)
            if (allReady) scheduler.prefetchFrom(chapter)
            scheduler.enforcePoolLater(chapter)
            return true
    }

    /**
     * 按字符偏移跳章：进度条拖动用。先把偏移换算成句号，再走 jumpTo。
     */
    suspend fun jumpToOffset(chapter: Int, charOffset: Int, intent: OpenIntent) {
        val bid = bookId
        val r = repo
        if (bid.isEmpty() || r == null) return
        val sentence = if (chapter == reading.curCh) {
            reading.sentenceIndexAt(charOffset)
        } else {
            val ch = r.readChapter(bid, chapter) ?: return
            val parsed = ChapterLoader.parse(ch.title, ch.content, firstGroupSize, groupSize)
            ChapterLoader.sentenceIndexAt(parsed.sentenceStarts, charOffset)
        }
        jumpTo(chapter, sentence, intent)
    }

    /**
     * 跳到某章某句：先把目标章的句号换算成字符偏移再落盘，最后开章。
     * 跨章跳转不能只写句号——偏移若为 0，开章会落在章首而不是命中的那句。
     */
    suspend fun jumpTo(chapter: Int, sentence: Int, intent: OpenIntent) {
        val bid = bookId
        val r = repo
        if (bid.isNotEmpty() && r != null) {
            val offset = if (chapter == reading.curCh) {
                // 当前章已经解析过，O(1)
                reading.offsetOfSentence(sentence)
            } else {
                // 跨章：只读一次目标章，把句号换成字符偏移
                val ch = r.readChapter(bid, chapter)
                if (ch == null) 0 else {
                    val parsed = ChapterLoader.parse(ch.title, ch.content, firstGroupSize, groupSize)
                    parsed.sentenceStarts.getOrElse(sentence) { 0 }
                }
            }
            reading.setAnchor(bid, chapter, sentence)
            progress?.saveText(bid, chapter, sentence, offset)
        }
        withContext(Dispatchers.Main) { open(chapter, intent) }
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

    /**
     * 简繁切换：写库 + 是当前打开的书就刷新书信息并重开当前章。
     * 新签名进新桶按需重合成；旧桶保留，切回去不用重新合成。
     * 阅读/听书按当前模式走。
     */
    suspend fun switchScript(bookId: String, script: String) {
        if (!ScriptConverter.isValid(script)) return
        repo?.setScript(bookId, script)
        if (bookId == this.bookId) {
            _book.value = repo?.readMeta(bookId)
            val ch = reading.reader.value?.chapter ?: return
            if (hearOn) open(ch, OpenIntent.Listen()) else openChapterForReading(ch)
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

    // ---------------- 播放 ----------------

    fun playFromSentence(sentence: Int) {
        val groups = curRanges
        if (groups.isEmpty()) return
        val g = TxtParser.groupIndexOf(groups, sentence)
        val idx = sentence - groups[g].first
        // 有采样起点就直接用（量出来的，不要估的）；没有回退字数比例
        val offsetMs = playback.sampledStarts[g]?.getOrNull(idx) ?: run {
            val offs = curCharOffsets.getOrNull(g)
            val charsBefore = offs?.getOrNull(idx) ?: 0
            val groupChars = offs?.lastOrNull() ?: 0
            val durMs = curDurations.getOrNull(g) ?: 0
            if (groupChars > 0 && durMs > 0)
                (durMs.toLong() * charsBefore / groupChars).toInt() else 0
        }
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
            scheduler.request(ch, AudioTaskManager.Prio.HIGH, group)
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
            scheduler.request(ch, AudioTaskManager.Prio.HIGH, group)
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

    /**
     * 停止：停声 + 停合成（当前这组做完就退）。保留章节，按播放键可以原地重来。
     * 播放器不释放（MediaSession 不断开），只暂停 + 丢掉当前章条目；
     * 其它章的条目保留，下次切章直接 seek，不用重建列表。
     */
    fun stopAll() {
        scheduler.invalidate()
        player?.pause()
        player?.dropChapter(HearBookPlayer.keyOf(bookId, curCh))
        // 停之前记下当前组：续播要从这里继续，不能回章首
        val pos = _play.value.curGroup.coerceAtLeast(playBase)
        pendingSeek = null
        waitingNext = false
        loadedCount = 0
        readyGroups = playBase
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
        playback.retainOnlyReady()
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
        scope.launch { scheduler.refreshReady() }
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

    // ---------------- 批量 / 预取（实现已搬进 GenerationScheduler，这里只留转发） ----------------

    fun batchChapters(indices: List<Int>) = scheduler.batchChapters(indices)

    fun cancelBatch() = scheduler.cancelBatch()

    /**
     * 播放器组切换：player 传的是当前章内相对组号（跨章切入不走这里，走 onChapterBoundary）。
     */
    private fun onPlayerGroupChanged(relGroup: Int) {
        val ch = curCh
        if (ch < 0) return
        val group = playBase + relGroup
        if (group !in playBase until readyGroups) return
        val bid = bookId
        scope.launch { progress?.saveAudio(bid, ch, group) }
    }

    /**
     * 章节边界：播放器播进了别的章的条目（player 已暂停并退回源条目开头）。
     * 直接复用本章播完的逻辑：等生成 / 连播下一章 / 停。
     * 跨书的条目直接忽略（换书时会清播放列表，这里是兜底）。
     */
    private fun onChapterBoundary(bid: String, chapter: Int) {
        if (bid != bookId) {
            HearBookLog.warn("播放", "忽略外书章节边界 $bid/$chapter")
            return
        }
        val b = _book.value ?: return
        if (chapter < 0 || chapter >= b.chapters.size) return
        HearBookLog.info("播放", "播到第 ${curCh + 1} 章末尾（列表里还有别的章）")
        onChapterEnded()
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

    // publishPlay / publishTask / publishTaskError 已搬进 PlaybackController，
    // 调用方改走 playback.*。这里不留转发函数，避免多一层无意义的透传。
}

