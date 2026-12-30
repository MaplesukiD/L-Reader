package com.github.maplesukid.lreader.hearbook.session

import android.content.Context
import androidx.media3.common.MediaMetadata
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
import com.github.maplesukid.tts.local.DialogClassifierStorage
import com.github.maplesukid.tts.local.SystemTtsEngine
import com.github.maplesukid.tts.local.TtsModelStorage
import com.github.maplesukid.tts.local.TtsModels
import com.github.maplesukid.lreader.hearbook.audio.AudioCodec
import com.github.maplesukid.lreader.hearbook.audio.AudioTaskManager
import com.github.maplesukid.lreader.hearbook.audio.BookCharacterEntry
import com.github.maplesukid.lreader.hearbook.audio.BookCharacterGenderStore
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.DialogRole
import com.github.maplesukid.lreader.core.data.BookMeta
import com.github.maplesukid.lreader.hearbook.audio.GenerationScheduler
import java.io.File
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.github.maplesukid.lreader.core.data.AppSettings
import com.github.maplesukid.lreader.core.data.HearBookLog
import com.github.maplesukid.lreader.hearbook.audio.HearBookPlaybackService
import com.github.maplesukid.lreader.hearbook.audio.HearBookPlayer
import com.github.maplesukid.lreader.core.data.HearBookProgress
import com.github.maplesukid.lreader.core.data.HearBookRepository
import com.github.maplesukid.lreader.hearbook.audio.HearBookTts
import com.github.maplesukid.lreader.core.data.HearChapter
import com.github.maplesukid.lreader.hearbook.audio.PlaybackController
import com.github.maplesukid.lreader.core.data.ChapterLoader
import com.github.maplesukid.lreader.core.data.ReplaceRule
import com.github.maplesukid.lreader.core.data.ScriptConverter
import com.github.maplesukid.lreader.hearbook.audio.SentenceStartsCache
import com.github.maplesukid.lreader.hearbook.audio.SleepTimer
import com.github.maplesukid.lreader.hearbook.audio.SpeakerV5ClusterDecoder
import com.github.maplesukid.lreader.core.data.TxtParser

/**
 * 听书会话：进程级单例，音频状态不依赖 Composable。
 * 界面切走再回来，任务和播放都还在；切书/关开关/停止时 gen+1，正在跑的任务在下一个组边界自行退出。
 *
 * 合成优先级：HIGH(当前章，用户点了播放/打开了本章) > NORMAL(往后10章预取) > LOW(批量选章)
 */
object HearBookSession : GenerationScheduler.Deps, PlaybackController.ControlDeps, BookOpener.Deps {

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
        /**
         * 注意：句级位置不在这里——它每句都变，放进来会让订阅 play 的整页跟着重组。
         * 高亮/跟读只订阅 [PlaybackController.curSentence] 那条独立流。
         */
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

    private val reading = ReadingSession()

    /** 阅读锚点：绑定 bookId，换书后不会读到上一本的位置 */
    fun anchorFor(chapter: Int): Int? = reading.anchorFor(bookId, chapter)

    /** 全工程唯一的"在哪一屏"状态：直接暴露 ReadingSession 的路由，不再另维护一份 */
    val route: StateFlow<ReadingSession.ReaderRoute> = reading.route

    override val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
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
    private val playback = PlaybackController(scope)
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
     * [play] 只在组/句/播放态等结构变化时才发射，正文区不再被位置Tick拖累重组。
     * 状态本体在 PlaybackController，这里只做只读转发。
     */
    val positionMs: StateFlow<Int> get() = playback.positionMs

    /** 当前播到第几句：句级高亮/跟读只订阅它，不跟整个 play 重组 */
    val curSentence: StateFlow<Int> get() = playback.curSentence

    /** 给后台预分页读一章正文（不开章、不碰播放器） */
    suspend fun readChapterForPrefetch(bookId: String, chapter: Int): HearChapter? =
        opener.readChapterForPrefetch(bookId, chapter)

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

    /** 签名与引擎状态住在 BookOpener（开书开章拥有它们），这里只留委托 */
    override var sig: String
        get() = opener.sig
        set(value) { opener.sig = value }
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
    override val characterScanPaused: Boolean get() = modelTeardownInProgress
    override val isForegroundWaiting: Boolean get() = isForegroundPlaybackWaiting()
    private val curParagraphs: List<IntRange> get() = reading.curParagraphs
    override var curDurations: List<Int>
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
    override val curCharOffsets: List<IntArray> get() = reading.curCharOffsets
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
    /**
     * 句起点采样缓存：开章（BookOpener）先查，生成完（GenerationScheduler）顺手预热。
     * key 带签名，换音色/改规则自动 miss；组被重写就地失效，不会读到过期起点。
     */
    private val sentenceStartsCache = SentenceStartsCache()

    private val scheduler by lazy { GenerationScheduler(scope, playback, this, sentenceStartsCache) }

    override fun reportStatus(text: String) {
        _status.value = text
    }

    override fun ensurePlaybackService() = ensureService()

    // ---- PlaybackController.ControlDeps：播放控制意图只读这些，转发编排入口 ----

    override val bookChapterCount: Int get() = _book.value?.chapters?.size ?: 0

    override fun openChapterAt(chapter: Int, autoPlayGroup: Int?) {
        val inReader = reading.route.value is ReadingSession.ReaderRoute.Reading
        opener.openChapter(chapter, autoPlayGroup, navigateToReader = inReader)
    }

    override fun reopenChapterAt(chapter: Int, autoPlayGroup: Int, offsetMs: Int) {
        openChapter(chapter, autoPlayGroup, offsetMs)
    }

    override fun jumpStartInCurrentChapter(group: Int) {
        val ch = curCh
        val bid = bookId
        if (ch < 0 || bid.isEmpty()) return
        scheduler.invalidate()
        player?.resetChapterForJump(HearBookPlayer.keyOf(bid, ch), group, curRanges.size)
        playback.resetSentence()
        playback.base = group
        playback.loaded = 0
        playback.ready = group
        playback.pendingSeek = group to 0
        playback.waitingNext = false
        playback.update {
            it.copy(
                chapter = ch,
                phase = PlaybackPhase.Preparing,
                playBase = group,
                curGroup = group,
                readyGroups = group,
            )
        }
        _status.value = "正在从此处生成并起播…"
        scheduler.request(ch, AudioTaskManager.Prio.HIGH, group)
    }

    override fun hasGroupOnDisk(chapter: Int, group: Int): Boolean {
        val r = repo ?: return false
        if (bookId.isEmpty() || sig.isEmpty()) return false
        val bucket = HearBookRepository.bucketFor(sig)
        return AudioCodec.isReadable(r.resolvedGroupFile(bookId, chapter, group, bucket))
    }

    override fun scanGroupStarts(chapter: Int, group: Int): IntArray? {
        val r = repo ?: return null
        if (bookId.isEmpty() || sig.isEmpty() || chapter != curCh) return null
        val rg = curRanges.getOrNull(group) ?: return null
        val n = rg.last - rg.first + 1
        if (n <= 0) return null
        val bucket = HearBookRepository.bucketFor(sig)
        val f = r.resolvedGroupFile(bookId, chapter, group, bucket)
        if (!f.isFile || !f.extension.equals("wav", ignoreCase = true)) return null
        val starts = com.github.maplesukid.lreader.hearbook.audio.WavUtils.scanSentenceStarts(f, n) ?: return null
        playback.sampledStarts = playback.sampledStarts + (group to starts)
        return starts
    }

    override fun requestChapter(ch: Int, prio: AudioTaskManager.Prio, startFrom: Int) {
        scheduler.request(ch, prio, startFrom)
    }

    override fun stopService() {
        appContext?.let { HearBookPlaybackService.stopService(it) }
    }

    override fun setSpeedValue(v: Float) {
        _speed.value = v
    }

    override fun disarmSleep() = sleepTimer.disarmForResume()

    override fun isModelMissing(): Boolean = isCurrentModelMissing()

    // ---- BookOpener.Deps：开书开章编排需要的宿主能力 ----

    private val opener by lazy {
        BookOpener(scope, reading, playback, scheduler, sentenceStartsCache, object : BookOpener.Deps {
            override val repo get() = this@HearBookSession.repo
            override val tts get() = this@HearBookSession.tts
            override val player get() = this@HearBookSession.player
            override val progress get() = this@HearBookSession.progress
            override val hearOn get() = this@HearBookSession.hearOn
            override val voiceLabel get() = this@HearBookSession.voiceLabel
            override suspend fun computeSigState(first: Int, rest: Int) =
                prepareSigState(first, rest)
            override suspend fun replaceRules(): List<ReplaceRule> =
                this@HearBookSession.replaceRules()
            override fun isCurrentModelMissing(): Boolean =
                this@HearBookSession.isCurrentModelMissing()
            override fun consumeChapterEnd(): Boolean =
                this@HearBookSession.consumeChapterEnd()
            override fun applyHearFlag(on: Boolean) = this@HearBookSession.applyHearFlag(on)
            override fun stopAll() = this@HearBookSession.stopAll()
            override fun onBookContextChanged(newBookId: String) = this@HearBookSession.onBookContextChanged(newBookId)
            override fun reportStatus(text: String) {
                _status.value = text
            }
            override fun ensureService() = this@HearBookSession.ensureService()
        })
    }

    override suspend fun computeSigState(first: Int, rest: Int): BookOpener.SigState =
        prepareSigState(first, rest)

    override suspend fun replaceRules(): List<ReplaceRule> =
        repo?.replaceRules() ?: emptyList()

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
        if (!pr.defaultsMigratedV3()) {
            if (ttsModel != TtsModels.SYSTEM && !TtsModelStorage.isModelReady(app, ttsModel)) {
                ttsModel = TtsModels.SYSTEM
                pr.setTtsModel(TtsModels.SYSTEM)
                pr.setTtsVoice(0)
                pr.setDialogVoice(-1)
            }
            pr.setDefaultsMigratedV3()
        } else if (ttsModel != TtsModels.SYSTEM && !TtsModelStorage.isModelReady(app, ttsModel)) {
            ttsModel = TtsModels.SYSTEM
        }
        ttsVoice = pr.ttsVoice()
        dialogVoice = pr.dialogVoice()
        dialogFemaleVoice = pr.dialogFemaleVoice()
        t.setSpeakerPreset(SpeakerV5ClusterDecoder.Preset.fromId(pr.speakerPreset()))
        _voice.value = VoiceState(ttsModel, ttsVoice, dialogVoice, dialogFemaleVoice)

        // 默认阅读模式：每次冷启动先进入阅读模式，听书作为用户主动切换的独立模式
        pr.setHearMode(false)
        hearOn = false
        _bgPlay.value = pr.bgPlay()
        _hearMode.value = hearOn
        _speed.value = pr.speed()
        groupSize = pr.groupSize()
        p.setSpeed(pr.speed())
        p.onEnded = { opener.onChapterEnded() }
        p.onNeedMoreAudio = {
            playback.update {
                if (it.phase == PlaybackPhase.Playing || it.phase == PlaybackPhase.Preparing) {
                    it.copy(phase = PlaybackPhase.WaitingAudio)
                } else it
            }
        }
        p.onExternalPause = { playback.onExternalPause() }
        p.onGroupChanged = { g -> onPlayerGroupChanged(g) }
        p.onChapterBoundary = { bid, ch -> onChapterBoundary(bid, ch) }
        p.onError = { msg ->
            HearBookLog.error("播放", msg)
            _status.value = "播放出错：$msg"
        }
        HearBookLog.info("启动", "听书模块就绪")
        // 把 TTS 全链路追踪接进 App 内日志页：没有 adb 也能看到"谁在念"
        main.launch {
            combine(
                combine(p.curGroup, p.curTag) { g, tag -> g to tag },
                p.positionMs,
                p.playing,
            ) { (g, tag), pos, playing ->
                Triple(g to tag, pos, playing)
            }.collect { (gt, pos, playing) ->
                playback.publishPlay(gt.first, gt.second, pos, playing, playbackSnapshot())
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
        jumpSlice = playback.jumpSlice,
    )


    val isInited: Boolean get() = repo != null

    /**
     * 本地引擎是否可用：进书时加载模型，失败整条音频链路降级为只读（状态住 BookOpener）。
     * 不把瞬时空闲释放（tts.isReady）算成不可用，否则 15 分钟释放后请求会被静默丢弃；
     * 真要合成时由 GenerationScheduler 调用 tts.ensure() 按需重新加载。
     */
    override var engineReady: Boolean
        get() = opener.engineReady
        set(value) { opener.engineReady = value }

    /** 当前朗读音色 */
    @Volatile private var ttsModel: String = TtsModels.SYSTEM
    @Volatile private var ttsVoice: Int = 0
    @Volatile private var dialogVoice: Int = -1
    @Volatile private var dialogFemaleVoice: Int = -1

    /** 音色状态：可观察，书架/目录的音色标签直接订阅它，切换后自动刷新 */
    data class VoiceState(
        val modelId: String,
        val voiceId: Int,
        val dialogVoiceId: Int,
        val dialogFemaleVoiceId: Int = -1,
    ) {
        val label: String
            get() {
                val base = TtsModels.shortName(modelId)
                if (dialogVoiceId >= 0 || dialogFemaleVoiceId >= 0) {
                    val parts = buildList {
                        if (dialogVoiceId >= 0) add("男:${HearBookTts.dialogVoiceLabel(dialogVoiceId, modelId)}")
                        if (dialogFemaleVoiceId >= 0) add("女:${HearBookTts.dialogVoiceLabel(dialogFemaleVoiceId, modelId)}")
                    }
                    return "$base + ${parts.joinToString("/")}"
                }
                return base
            }
    }

    private val _voice = MutableStateFlow(VoiceState(TtsModels.SYSTEM, 0, -1, -1))
    val voice: StateFlow<VoiceState> = _voice

    override val voiceLabel: String
        get() = _voice.value.label

    /** 音色页读当前状态：(modelId, voiceId, dialogVoiceId) */
    fun voiceState(): Triple<String, Int, Int> =
        _voice.value.let { Triple(it.modelId, it.voiceId, it.dialogVoiceId) }

    /** 三音色女声对白 ID */
    fun dialogFemaleVoiceState(): Int = _voice.value.dialogFemaleVoiceId

    /** 系统语音列表（跟设备走）：设置页/语音弹窗按需拉，不缓存 */
    suspend fun systemVoices(): List<SystemTtsEngine.SysVoice> =
        tts?.systemVoices() ?: emptyList()

    /**
     * 整本后台生成复用前台引擎：进程内同模型只加载一份（Kokoro 约 181MB，
     * 两份常驻必 OOM）。引擎已就绪且配置一致才给；否则 Worker 自己建。
     * 并发安全靠 HearBookTts.synthesizeTo 的配置快照：一次合成自洽，
     * 中途切配置只影响之后开始的合成。
     */
    fun sharedTtsFor(model: String, voice: Int, dialog: Int = -1): HearBookTts? {
        val t = tts ?: return null
        if (!t.isReady) return null
        if (model != ttsModel || voice != ttsVoice) return null
        return t
    }

    /** 当前模型文件是否缺失：缺失就提示切系统引擎，而不是只报加载失败 */
    override fun isCurrentModelMissing(): Boolean = tts?.isCurrentModelMissing() ?: false

    /**
     * 前台听书是否正处于紧急起播或低缓冲阶段（Preparing / WaitingAudio，或正在播放当前章且超前缓冲不足 2 段）：
     * 仅在紧急窗口内让后台 NER/性别扫描让路，一旦已起播且缓冲领先 >= 2 段立即放行，避免冷启动整章被饿死成旁白。
     */
    fun isForegroundPlaybackWaiting(): Boolean {
        if (!hearOn) return false
        val st = _play.value
        if (st.phase == PlaybackPhase.Preparing || st.phase == PlaybackPhase.WaitingAudio) return true
        val curTotal = reading.curRanges.size
        if (
            st.playing &&
            tts?.isSynthesizing == true &&
            st.chapter == reading.curCh &&
            curTotal > 0 &&
            st.readyGroups < curTotal
        ) {
            val bufferedAhead = (st.readyGroups - st.curGroup).coerceAtLeast(0)
            if (bufferedAhead < 2) return true
        }
        return false
    }

    /** 换音色：先停掉在途合成避免新音色写进旧签名桶，再写设置重算签名；仅切旁白时默认保留已选男/女对白 */
    fun setVoice(
        model: String,
        voice: Int,
        dialog: Int = dialogVoice,
        dialogFemale: Int = dialogFemaleVoice,
    ) {
        if (model == ttsModel && voice == ttsVoice && dialog == dialogVoice && dialogFemale == dialogFemaleVoice) return
        ttsModel = model
        ttsVoice = voice
        dialogVoice = dialog
        dialogFemaleVoice = dialogFemale
        engineReady = false
        _voice.value = VoiceState(model, voice, dialog, dialogFemale)
        progress?.setTtsModel(model)
        progress?.setTtsVoice(voice)
        progress?.setDialogVoice(dialog)
        progress?.setDialogFemaleVoice(dialogFemale)
        stopAll()
        _status.value = "已切到「$voiceLabel」（已生成音色自动保留）"
        scope.launch {
            sig = prepareSig()
            _book.value = repo?.readMeta(bookId)
            playback.clearTasks()
            scheduler.refreshReady()
        }
    }

    // ---------------- 书 ----------------

    /** 朗读选项（跳过括号等）变化：先作废在途合成防串桶，再重算签名 */
    fun onAudioOptionChanged() {
        invalidateWorkers()
        scope.launch {
            sig = prepareSig()
            playback.clearTasks()
            scheduler.refreshReady()
            _status.value = "朗读选项已更新，旧音频会按新规则重新生成"
        }
    }

    /** 切换 Speaker v5.4 多角色识别档位：热更新内存解码配置并作废在途任务（不动磁盘已生成音频） */
    fun onSpeakerPresetChanged(presetId: String) {
        val preset = SpeakerV5ClusterDecoder.Preset.fromId(presetId)
        tts?.setSpeakerPreset(preset)
        invalidateWorkers()
        _status.value = "角色识别档位已切至「${preset.label}」，后续新生成对白即时生效"
    }

    /** 移除模型包前调用：封锁新扫描并等待全部在途自动/手动扫描与合成退出，杜绝删文件与 ORT 推理竞态 */
    suspend fun beginModelPackTeardown() {
        modelTeardownInProgress = true
        manualFullScanPaused = true
        quiesceAudioTasks()
    }

    /** 端侧 ONNX 模型包下载或删除后：等待在途任务退出、刷新剧本引擎、按模型包指纹清理旧自动证据并复位封锁状态 */
    suspend fun applyDialogClassifierChange() {
        modelTeardownInProgress = true
        try {
            quiesceAudioTasks()
            val t = tts
            t?.refreshScriptEngine()
            val bid = bookId
            if (t != null && bid.isNotBlank()) {
                val cleared = t.ensureBookModelPack(bid)
                t.invalidateBookScriptCache(bid)
                scheduler.clearWarmupThrottle(bid)
                if (cleared) {
                    characterTableFile(bid)?.let { f ->
                        withContext(Dispatchers.IO) { t.saveBookCharacterCache(bid, f) }
                    }
                    HearBookLog.info("角色", "模型包已更新，已清空旧自动证据并保留手动设置")
                }
            } else {
                scheduler.clearWarmupThrottle()
            }
            HearBookLog.info("对白", "已同步刷新对白剧本引擎状态")
        } finally {
            modelTeardownInProgress = false
            manualFullScanPaused = false
        }
    }

    /** 非挂起兼容入口 */
    fun onDialogClassifierChanged() {
        scope.launch { applyDialogClassifierChange() }
    }

    /** 启动（或复用）角色识别模型包应用级后台下载，完成后自动激活并刷新剧本引擎 */
    fun startRoleModelsDownload() {
        val ctx = appContext ?: return
        DialogClassifierStorage.startDownload(ctx) { ok ->
            if (ok && DialogClassifierStorage.isReady(ctx)) {
                applyDialogClassifierChange()
            }
        }
    }

    /** 取消角色识别模型包下载（保留 `.part` 供下次断点续传） */
    fun cancelRoleModelsDownload() {
        DialogClassifierStorage.cancelDownload()
    }

    data class CharacterScanProgress(
        val bookId: String = "",
        val active: Boolean = false,
        val paused: Boolean = false,
        val done: Int = 0,
        val total: Int = 0,
        val scannedChapters: Int = 0,
        val usingM1: Boolean = false,
    )

    private val _charScanProgress = MutableStateFlow(CharacterScanProgress())
    internal val charScanProgress: StateFlow<CharacterScanProgress> = _charScanProgress
    /** 仅控制手动「全书分析」的暂停状态，绝不锁死自动后台扫描 */
    @Volatile
    private var manualFullScanPaused: Boolean = false
    /** 仅在移除/切换模型包期间置 true，完成后在 [applyDialogClassifierChange] 的 finally 中强制复位 */
    @Volatile
    private var modelTeardownInProgress: Boolean = false
    @Volatile
    private var fullScanBookId: String = ""
    @Volatile
    private var fullScanJob: kotlinx.coroutines.Job? = null

    override fun onBookContextChanged(newBookId: String) {
        val prevJob = fullScanJob
        if (prevJob != null && prevJob.isActive && fullScanBookId != newBookId) {
            manualFullScanPaused = true
            prevJob.cancel()
            _charScanProgress.update { if (it.active) it.copy(active = false, paused = true) else it }
        } else if (prevJob?.isActive != true) {
            manualFullScanPaused = false
        }
    }

    private fun characterTableFile(bid: String): File? {
        val r = repo ?: return null
        if (bid.isBlank()) return null
        return File(r.bookDir(bid), BookCharacterGenderStore.CACHE_FILE_NAME)
    }

    internal fun isRoleModelsReady(): Boolean = tts?.isRoleModelsReady() == true

    /** 读取指定书维护的单一干净角色表 JSON */
    internal suspend fun loadBookCharacters(bid: String, includeUnspoken: Boolean = true): List<BookCharacterEntry> =
        withContext(Dispatchers.IO) {
            val t = tts ?: return@withContext emptyList()
            if (bid.isBlank()) return@withContext emptyList()
            characterTableFile(bid)?.let { f -> t.loadBookCharacterCache(bid, f) }
            _charScanProgress.update {
                if (it.bookId == bid && it.active) it
                else CharacterScanProgress(
                    bookId = bid,
                    scannedChapters = t.nerScannedChapterCount(bid),
                    usingM1 = t.isRoleModelsReady(),
                )
            }
            t.listBookCharacters(bid, includeUnspoken = includeUnspoken)
        }

    /**
     * 手动触发全书断点续扫（与自动扫描共用按书单飞锁）：
     * - 模型就绪时：每 20 章用批量 SQLite 读盘跑 NER-only 抽角色，释放 NER 后再对本批新确认且未定向的说话人跑全书 3 桶定向性别采样；
     * - 避免 MiniRBT 时代每章 80 次 100M 性别滑窗推理与 NER+Gender 双模型内存叠加，并在前台起播/合成时真正让路。
     */
    internal fun startFullBookCharacterScan(
        bid: String,
        includeUnspoken: Boolean = true,
        onUpdated: (List<BookCharacterEntry>) -> Unit = {},
    ) {
        val t = tts ?: return
        val r = repo ?: return
        if (bid.isBlank() || modelTeardownInProgress || fullScanJob?.isActive == true) return
        manualFullScanPaused = false
        fullScanBookId = bid
        fullScanJob = scope.launch(Dispatchers.IO) {
            scheduler.cancelAndAwaitActiveScanForBook(bid)
            if (manualFullScanPaused || modelTeardownInProgress) return@launch
            if (!scheduler.tryAcquireBookScan(bid)) return@launch
            var processed = 0
            var count = 0
            val usingModels = t.isRoleModelsReady()
            try {
                val file = characterTableFile(bid)
                if (file != null) t.loadBookCharacterCache(bid, file)
                val meta = _book.value?.takeIf { it.id == bid } ?: r.readMeta(bid)
                count = meta?.chapters?.size ?: 0
                if (count <= 0) return@launch
                val bookScript = runCatching { r.bookScript(bid) }.getOrDefault(ScriptConverter.ORIG)
                val pending = (0 until count).filter { !usingModels || !t.isNerChapterScanned(bid, it) }
                val alreadyDone = count - pending.size
                _charScanProgress.value = CharacterScanProgress(
                    bookId = bid,
                    active = true,
                    paused = false,
                    done = alreadyDone,
                    total = count,
                    scannedChapters = t.nerScannedChapterCount(bid),
                    usingM1 = usingModels,
                )
                processed = alreadyDone
                val shouldStop = {
                    manualFullScanPaused || modelTeardownInProgress || (usingModels && !t.isRoleModelsReady())
                }
                val batchSize = if (usingModels) 20 else 50
                for (batch in pending.chunked(batchSize)) {
                    if (shouldStop()) break
                    val contentMap = runCatching { r.readChapterContents(bid, batch, bookScript) }.getOrDefault(emptyMap())
                    val pairs = ArrayList<Pair<Int, String>>(batch.size)
                    for (ci in batch) {
                        val content = contentMap[ci]
                        if (!content.isNullOrBlank()) pairs.add(ci to content)
                    }
                    if (usingModels) {
                        val batchStart = processed
                        t.scanChaptersWithModels(
                            bookId = bid,
                            chapters = pairs,
                            onProgress = { d, _ ->
                                _charScanProgress.update {
                                    it.copy(
                                        done = (batchStart + d).coerceAtMost(count),
                                        total = count,
                                        scannedChapters = t.nerScannedChapterCount(bid),
                                    )
                                }
                            },
                            shouldPause = shouldStop,
                            runGenderPass = false,
                            externalBusy = { isForegroundPlaybackWaiting() },
                        )
                        if (!shouldStop()) {
                            val todoSpeakers = t.untargetedConfirmedSpeakers(bid, limit = 15)
                            if (todoSpeakers.isNotEmpty()) {
                                t.targetedScanSpeakersStreaming(
                                    bookId = bid,
                                    speakerNames = todoSpeakers,
                                    chapterCount = count,
                                    readChapter = { ci -> runCatching { r.readChapter(bid, ci)?.content }.getOrNull() },
                                    sampleCount = HearBookTts.TARGETED_GENDER_SAMPLE_COUNT,
                                    shouldPause = shouldStop,
                                    readChapterBatch = { idxs ->
                                        runCatching { r.readChapterContents(bid, idxs, bookScript) }.getOrDefault(emptyMap())
                                    },
                                    externalBusy = { isForegroundPlaybackWaiting() },
                                )
                            }
                        }
                    } else {
                        t.warmupBookCharacters(bid, pairs.map { (ci, txt) -> "$bid#$ci" to txt })
                        t.invalidateBookScriptCache(bid)
                    }
                    processed = (processed + batch.size).coerceAtMost(count)
                    if (file != null && !modelTeardownInProgress) t.saveBookCharacterCache(bid, file)
                    val updated = t.listBookCharacters(bid, includeUnspoken = includeUnspoken)
                    withContext(Dispatchers.Main) { onUpdated(updated) }
                }
                // 全书 NER 完成后，对剩余尚未做 3 桶定向采样的确认说话人做一次收尾补齐
                if (usingModels && !shouldStop()) {
                    repeat(3) {
                        if (shouldStop()) return@repeat
                        val remSpeakers = t.untargetedConfirmedSpeakers(bid, limit = 15)
                        if (remSpeakers.isEmpty()) return@repeat
                        val cnt = t.targetedScanSpeakersStreaming(
                            bookId = bid,
                            speakerNames = remSpeakers,
                            chapterCount = count,
                            readChapter = { ci -> runCatching { r.readChapter(bid, ci)?.content }.getOrNull() },
                            sampleCount = HearBookTts.TARGETED_GENDER_SAMPLE_COUNT,
                            shouldPause = shouldStop,
                            readChapterBatch = { idxs ->
                                runCatching { r.readChapterContents(bid, idxs, bookScript) }.getOrDefault(emptyMap())
                            },
                            externalBusy = { isForegroundPlaybackWaiting() },
                        )
                        if (cnt <= 0) return@repeat
                        if (file != null && !modelTeardownInProgress) t.saveBookCharacterCache(bid, file)
                        val updated = t.listBookCharacters(bid, includeUnspoken = includeUnspoken)
                        withContext(Dispatchers.Main) { onUpdated(updated) }
                    }
                }
            } finally {
                scheduler.releaseBookScan(bid)
                if (fullScanBookId == bid) fullScanBookId = ""
                _charScanProgress.value = CharacterScanProgress(
                    bookId = bid,
                    active = false,
                    paused = manualFullScanPaused || modelTeardownInProgress,
                    done = processed,
                    total = count,
                    scannedChapters = t.nerScannedChapterCount(bid),
                    usingM1 = usingModels,
                )
            }
        }
    }

    internal fun pauseFullBookCharacterScan() {
        manualFullScanPaused = true
        _charScanProgress.update { if (it.active) it.copy(paused = true) else it }
    }

    /** 手动设置/新增角色性别并落盘（仅影响后续新生成音频，不动已缓存旧音频） */
    internal suspend fun setBookCharacterRole(
        bid: String,
        name: String,
        role: DialogRole,
        includeUnspoken: Boolean = true,
    ): List<BookCharacterEntry> =
        withContext(Dispatchers.IO) {
            val t = tts ?: return@withContext emptyList()
            if (bid.isBlank()) return@withContext emptyList()
            val file = characterTableFile(bid)
            if (file != null) t.loadBookCharacterCache(bid, file)
            if (t.setBookCharacterRole(bid, name, role) && file != null) {
                t.saveBookCharacterCache(bid, file)
            }
            t.listBookCharacters(bid, includeUnspoken = includeUnspoken)
        }

    /** 手动绑定或清除某角色的专属离线音色并落盘 */
    internal suspend fun setBookCharacterVoice(
        bid: String,
        name: String,
        modelId: String?,
        includeUnspoken: Boolean = true,
    ): List<BookCharacterEntry> =
        withContext(Dispatchers.IO) {
            val t = tts ?: return@withContext emptyList()
            if (bid.isBlank()) return@withContext emptyList()
            val file = characterTableFile(bid)
            if (file != null) t.loadBookCharacterCache(bid, file)
            if (t.setBookCharacterVoice(bid, name, modelId) && file != null) {
                t.saveBookCharacterCache(bid, file)
            }
            t.listBookCharacters(bid, includeUnspoken = includeUnspoken)
        }

    /**
     * 角色表修改后一键重合成指定章：
     * - 先等待在途合成/扫描任务完全静默（[quiesceAudioTasks]），再清理该章音频缓存与句起点索引，彻底消除文件写回竞态；
     * - 听书模式下自动重开/续播或高优先级入队重合成；纯阅读模式下诚实提示仅清理旧缓存、下次听书时再生。
     */
    fun regenerateChapterAudio(bid: String, chapter: Int) {
        val r = repo ?: return
        if (bid.isBlank() || chapter < 0) return
        val isCurrentBook = bid == bookId
        val snap = _play.value
        val isActiveListenChapter = isCurrentBook && hearOn && snap.chapter == chapter
        val wasPlayingThis = isActiveListenChapter && (snap.playing || snap.preparing)
        val resumeGroup = if (isActiveListenChapter) snap.curGroup.coerceAtLeast(0) else 0
        scope.launch(Dispatchers.IO) {
            quiesceAudioTasks()
            if (isActiveListenChapter) {
                withContext(Dispatchers.Main) {
                    player?.reset()
                }
            }
            r.clearChapterAudio(bid, chapter)
            sentenceStartsCache.invalidate(bid, chapter)
            tts?.invalidateBookScriptCache(bid)
            playback.clearTasks()
            scheduler.refreshReady()
            when {
                wasPlayingThis -> {
                    withContext(Dispatchers.Main) {
                        opener.openChapter(
                            chapter = chapter,
                            autoPlayGroup = resumeGroup,
                            autoPlayOffsetMs = 0,
                            navigateToReader = false,
                        )
                    }
                    _status.value = "第 ${chapter + 1} 章正在按最新角色表重新生成"
                }
                isActiveListenChapter -> {
                    withContext(Dispatchers.Main) {
                        opener.openChapter(
                            chapter = chapter,
                            autoPlayGroup = null,
                            autoPlayOffsetMs = 0,
                            navigateToReader = false,
                        )
                    }
                    _status.value = "第 ${chapter + 1} 章已按最新角色表重新生成"
                }
                isCurrentBook && hearOn -> {
                    scheduler.request(chapter, AudioTaskManager.Prio.HIGH, startFrom = 0)
                    _status.value = "第 ${chapter + 1} 章已加入队列按最新角色表重合成"
                }
                else -> {
                    _status.value = "已清除第 ${chapter + 1} 章旧音频缓存，下次听书时将按最新角色表生成"
                }
            }
            HearBookLog.info(
                "角色",
                "已处理第 ${chapter + 1} 章角色表刷新（hearOn=$hearOn, wasPlaying=$wasPlayingThis, group=$resumeGroup）",
            )
        }
    }

    /** 撤销某角色的手动更正（恢复自动识别结果） */
    internal suspend fun clearBookCharacterOverride(
        bid: String,
        name: String,
        includeUnspoken: Boolean = true,
    ): List<BookCharacterEntry> =
        withContext(Dispatchers.IO) {
            val t = tts ?: return@withContext emptyList()
            if (bid.isBlank()) return@withContext emptyList()
            val file = characterTableFile(bid)
            if (file != null) t.loadBookCharacterCache(bid, file)
            if (t.clearBookCharacterOverride(bid, name) && file != null) {
                t.saveBookCharacterCache(bid, file)
            }
            t.listBookCharacters(bid, includeUnspoken = includeUnspoken)
        }

    /** 手动合并别名并落盘 */
    internal suspend fun mergeBookCharacterAlias(
        bid: String,
        alias: String,
        targetCanonical: String,
        includeUnspoken: Boolean = true,
    ): List<BookCharacterEntry> =
        withContext(Dispatchers.IO) {
            val t = tts ?: return@withContext emptyList()
            if (bid.isBlank()) return@withContext emptyList()
            val file = characterTableFile(bid)
            if (file != null) t.loadBookCharacterCache(bid, file)
            if (t.mergeBookCharacterAlias(bid, alias, targetCanonical) && file != null) {
                t.saveBookCharacterCache(bid, file)
            }
            t.listBookCharacters(bid, includeUnspoken = includeUnspoken)
        }

    /** 手动拆分别名并落盘（写入禁并集） */
    internal suspend fun splitBookCharacterAlias(
        bid: String,
        alias: String,
        includeUnspoken: Boolean = true,
    ): List<BookCharacterEntry> =
        withContext(Dispatchers.IO) {
            val t = tts ?: return@withContext emptyList()
            if (bid.isBlank()) return@withContext emptyList()
            val file = characterTableFile(bid)
            if (file != null) t.loadBookCharacterCache(bid, file)
            if (t.splitBookCharacterAlias(bid, alias) && file != null) {
                t.saveBookCharacterCache(bid, file)
            }
            t.listBookCharacters(bid, includeUnspoken = includeUnspoken)
        }

    /** 删除并屏蔽某条角色记录（防止脏词后续重新被扫出） */
    internal suspend fun removeBookCharacter(
        bid: String,
        name: String,
        includeUnspoken: Boolean = true,
    ): List<BookCharacterEntry> =
        withContext(Dispatchers.IO) {
            val t = tts ?: return@withContext emptyList()
            if (bid.isBlank()) return@withContext emptyList()
            val file = characterTableFile(bid)
            if (file != null) t.loadBookCharacterCache(bid, file)
            if (t.removeBookCharacter(bid, name) && file != null) {
                t.saveBookCharacterCache(bid, file)
            }
            t.listBookCharacters(bid, includeUnspoken = includeUnspoken)
        }

    /** 批量删除并屏蔽多条角色记录（如一键清理未开口的次要泛称/路人噪音） */
    internal suspend fun removeBookCharacters(
        bid: String,
        names: Collection<String>,
        includeUnspoken: Boolean = true,
    ): List<BookCharacterEntry> =
        withContext(Dispatchers.IO) {
            val t = tts ?: return@withContext emptyList()
            if (bid.isBlank() || names.isEmpty()) return@withContext t.listBookCharacters(bid, includeUnspoken = includeUnspoken)
            val file = characterTableFile(bid)
            if (file != null) t.loadBookCharacterCache(bid, file)
            if (t.removeBookCharacters(bid, names) > 0 && file != null) {
                t.saveBookCharacterCache(bid, file)
            }
            t.listBookCharacters(bid, includeUnspoken = includeUnspoken)
        }
    /** 让在途合成任务全部作废：清空音频、改朗读选项时用 */
    override fun invalidateWorkers() = scheduler.invalidate()

    /** 清缓存/删模型前调用：作废在途音频任务并等待自动扫描与手动全书扫描全部安全退出，避免删完又被写回或边删边推理 */
    suspend fun quiesceAudioTasks() {
        scheduler.quiesce()
        val job = fullScanJob
        if (job != null && job.isActive) {
            val done = withTimeoutOrNull(3_000L) { job.join(); true } ?: false
            if (!done) {
                job.cancel()
                withTimeoutOrNull(1_000L) { job.join() }
            }
        }
    }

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
    fun playBookChapter(id: String, chapter: Int) = opener.playBookChapter(id, chapter)

    fun openBookChapter(id: String, chapter: Int) = opener.openBookChapter(id, chapter)

    fun openBook(id: String) = opener.openBook(id)

    fun backToShelf() = opener.backToShelf()

    fun refreshBooksOnly() = opener.refreshBooksOnly()

    /** 只算签名与引擎状态，不写全局字段（由调用方在校验后写入） */
    private suspend fun prepareSigState(
        first: Int = firstGroupSize,
        rest: Int = groupSize,
    ): BookOpener.SigState {
        val t = tts ?: return BookOpener.SigState("", false)
        val skip = progress?.skipBrackets() ?: true
        t.configure(ttsModel, ttsVoice, skip, dialogVoice, dialogFemaleVoice, presetId = progress?.speakerPreset())
        // 纯阅读模式不加载语音模型；开听书/播放时再按需加载
        val ready = hearOn && t.ensure()
        return BookOpener.SigState(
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
                // 替换规则：规则改了文本/组界，旧音频作废
                rulesV = repo?.rulesVersion() ?: "0",
                dialogFemaleVoiceId = dialogFemaleVoice,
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
    fun open(chapter: Int, intent: OpenIntent) = opener.open(chapter, intent)

    fun openChapter(chapter: Int, autoPlayGroup: Int? = null, autoPlayOffsetMs: Int = 0) =
        opener.openChapter(chapter, autoPlayGroup, autoPlayOffsetMs)

    /**
     * openChapter 的异步体：返回 true 表示正文确实打开了。
     * 读章失败 / 代次过期都返回 false，由调用方 finally 复位 loading 与 Preparing，
     * 不能靠"正常返回"当成功——早退也是正常返回。
     */

    /**
     * 按字符偏移跳章：进度条拖动用。先把偏移换算成句号，再走 jumpTo。
     */
    suspend fun jumpToOffset(chapter: Int, charOffset: Int, intent: OpenIntent) =
        opener.jumpToOffset(chapter, charOffset, intent)

    /**
     * 跳到某章某句：先把目标章的句号换算成字符偏移再落盘，最后开章。
     * 跨章跳转不能只写句号——偏移若为 0，开章会落在章首而不是命中的那句。
     */
    suspend fun jumpTo(chapter: Int, sentence: Int, intent: OpenIntent) =
        opener.jumpTo(chapter, sentence, intent)

    /** 阅读位置落盘：统一出口，UI 不直接操作 prefs（偏移取自该章分句缓存或按章正文解析） */
    fun saveReadingPosition(chapter: Int, sentence: Int) = opener.saveReadingPosition(chapter, sentence)

    /** 为连续滚动章节流登记该章精确的句偏移表（来自 ChapterLoader.parse，含分隔符） */
    fun registerChapterStarts(chapter: Int, starts: IntArray) =
        reading.registerChapterStarts(chapter, starts)

    /**
     * 无缝续读跨章：只更新当前章/锚点/路由，不重载正文
     * （正文已在 Pane 的连续章节流里，重载会断流跳动）。
     */
    fun setChapterWithoutReload(chapter: Int, sentence: Int = 0) {
        reading.setChapterWithoutReload(bookId, chapter, sentence)
        reading.setRoute(ReadingSession.ReaderRoute.Reading(bookId, chapter))
    }

    /**
     * 只换正文，完全不碰播放器和播放状态。
     * 阅读模式翻章走这条；[openChapter] 是给听书用的（会 reset 播放列表）。
     *
     * @param atEnd true = 停到该章最后一页。切上一章应该看结尾，切下一章才从开头看
     * （主流阅读器都是这个行为）。该标记随 [ReaderState.atEnd] 传给分页器，
     * 不再用可写全局变量——组合期读普通 var 会读到过期值。
     */
    fun openChapterForReading(chapter: Int, atEnd: Boolean = false) = opener.openChapterForReading(chapter, atEnd)

    /**
     * 简繁切换：写库 + 是当前打开的书就刷新书信息并重开当前章。
     * 新签名进新桶按需重合成；旧桶保留，切回去不用重新合成。
     * 阅读/听书按当前模式走。
     */
    suspend fun switchScript(bookId: String, script: String) = opener.switchScript(bookId, script)

    /** 回到目录：保留声音（按需求：切页不连播，但声音不断） */
    fun closeReader() = opener.closeReader()

    /** 从应用内悬浮药丸返回当前正在播放的正文页（不断开音频） */
    fun returnToPlayingReader() {
        val bid = reading.bookId
        val ch = playback.state.value.chapter
        if (bid.isEmpty() || ch < 0) return
        val content = reading.content.value
        val b = _book.value
        if (reading.curCh == ch && content != null && b != null) {
            val title = b.chapters.getOrNull(ch)?.title ?: "第 ${ch + 1} 章"
            reading.reader.value = ReaderState(
                chapter = ch,
                title = title,
                sentences = content.sentences,
                groups = content.ranges,
                paragraphs = content.paragraphs,
            )
            reading.setRoute(ReadingSession.ReaderRoute.Reading(bid, ch))
        } else {
            openChapterForReading(ch)
        }
    }

    // ---------------- 播放（实现见 PlaybackController，这里只留转发） ----------------

    fun playFromSentence(sentence: Int) {
        if (!hearOn) applyHearFlag(true)
        playback.playFromSentence(sentence, this)
    }

    /** 跨章选句直播（例如听书过程中滑到其他章并长按点「从此句朗读」） */
    fun playFromChapterSentence(chapter: Int, sentence: Int) {
        if (!hearOn) applyHearFlag(true)
        if (chapter == curCh && curRanges.isNotEmpty()) {
            playback.playFromSentence(sentence, this)
            return
        }
        val r = repo ?: return
        val bid = bookId
        if (bid.isEmpty() || chapter < 0) return
        scope.launch {
            val chData = r.readChapter(bid, chapter) ?: return@launch
            val parsed = ChapterLoader.parse(chData.title, chData.content, firstGroupSize, groupSize, replaceRules())
            if (parsed.ranges.isEmpty()) return@launch
            val safeSent = sentence.coerceIn(0, (parsed.sentences.size - 1).coerceAtLeast(0))
            val g = TxtParser.groupIndexOf(parsed.ranges, safeSent)
            val idxInGroup = safeSent - parsed.ranges[g].first
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                val onDisk = hasGroupOnDisk(chapter, g)
                if (!onDisk || idxInGroup > 0) {
                    playback.jumpTargetSentence = Triple(bid, chapter, safeSent)
                } else {
                    playback.jumpTargetSentence = null
                }
                opener.openChapter(chapter, g, 0, navigateToReader = true)
            }
        }
    }

    fun playFromGroup(group: Int, offsetMs: Int = 0) = playback.playFromGroup(group, offsetMs, this)

    fun resume() = playback.resume(this)

    fun pause() = playback.pause(this)

    /** 通知栏/锁屏：播放暂停一键切换 */
    fun togglePlayPause() = playback.togglePlayPause(this)

    /** 通知栏/锁屏：下一章（从头自动开播） */
    fun nextChapter() = playback.nextChapter(this)

    /** 通知栏/锁屏：上一章（从头自动开播） */
    fun prevChapter() = playback.prevChapter(this)

    /** 组内定位：该组还没合成好就先记下来，好了再从 offsetMs 出声 */
    fun seekTo(group: Int, offsetMs: Int) = playback.seekTo(group, offsetMs, this)

    fun seekGroup(group: Int) = playback.seekGroup(group, this)

    fun setSpeed(speed: Float) = playback.setSpeed(speed, this)

    /**
     * 停止：停声 + 停合成（当前这组做完就退）。保留章节，按播放键可以原地重来。
     * 播放器不释放（MediaSession 不断开），只暂停 + 丢掉当前章条目；
     * 其它章的条目保留，下次切章直接 seek，不用重建列表。
     */
    override fun stopAll() = playback.stopAll(this)

    // ---------------- 睡眠定时（实现见 SleepTimer，这里只留转发） ----------------

    private val sleepTimer = SleepTimer(scope, object : SleepTimer.Deps {
        override fun setPlayerVolume(volume: Float) {
            player?.setVolume(volume)
        }
        override fun pausePlayback() = pause()
        override fun reportStatus(text: String) {
            _status.value = text
        }
    })

    /** 剩余定时分钟数，0 = 未开启 */
    val sleepMinutes: StateFlow<Int> get() = sleepTimer.sleepMinutes

    /** 睡眠模式：分钟倒计时 / 本章播完停 / 本段播完停 */
    val sleepMode: StateFlow<SleepTimer.SleepMode> get() = sleepTimer.mode

    /** minutes <= 0 表示取消 */
    fun setSleepTimer(minutes: Int) = sleepTimer.setSleepTimer(minutes)

    /** 本章播完就停 */
    fun sleepAtChapterEnd() = sleepTimer.sleepAtChapterEnd()

    /** 本段（组）播完就停 */
    fun sleepAtGroupEnd(fromGroup: Int) = sleepTimer.sleepAtGroupEnd(fromGroup)

    /**
     * 本章播完回调：睡眠定时吃掉就停播并返回 true（调用方不再连播）。
     * 睡眠没开返回 false，调用方走正常连播。
     */
    override fun consumeChapterEnd(): Boolean {
        if (!sleepTimer.consumeChapterEnd()) return false
        pause()
        _status.value = "本章播完，已按睡眠定时停止"
        return true
    }

    /** 切组回调：本段定时吃掉就暂停并返回 true */
    fun consumeGroupChange(newGroup: Int): Boolean {
        if (!sleepTimer.consumeGroupChange(newGroup)) return false
        pause()
        _status.value = "播完本段，已按睡眠定时停止"
        return true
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
    override fun applyHearFlag(on: Boolean) {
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
            // 仅切入听书模式并把待播起点对齐到当前阅读视线，不自动合成出声；等用户点播放或选句再发声。
            // 优先取 curCh：滚动模式无缝滑入相邻章后 curCh 已更新，而 reader.chapter 仍是初始打开章。
            val r = _reader.value
            val ch = if (curCh >= 0) curCh else (r?.chapter ?: -1)
            if (ch >= 0) {
                curCh = ch
                val sent = reading.anchorFor(bookId, ch) ?: 0
                if (r != null && r.chapter == ch && r.groups.isNotEmpty()) {
                    val g = TxtParser.groupIndexOf(r.groups, sent)
                    playback.syncStandbyPosition(ch, g, r.groups.size)
                } else {
                    playback.syncStandbyPosition(ch, 0, 0)
                    val bid = bookId
                    val repoNow = repo
                    if (bid.isNotEmpty() && repoNow != null) {
                        scope.launch {
                            val chData = repoNow.readChapter(bid, ch) ?: return@launch
                            val parsed = ChapterLoader.parse(
                                chData.title, chData.content, firstGroupSize, groupSize, replaceRules(),
                            )
                            if (bookId == bid && curCh == ch && hearOn && !playback.state.value.playing) {
                                val g = if (parsed.ranges.isNotEmpty()) TxtParser.groupIndexOf(parsed.ranges, sent) else 0
                                playback.syncStandbyPosition(ch, g, parsed.ranges.size)
                            }
                        }
                    }
                }
            }
            _status.value = "听书模式已开"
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
    override fun ensureService() {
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
        // 记住最近听的书：进程被杀后通知栏媒体卡靠它重建播放列表
        appContext?.let { AppSettings.get(it).setLastAudioBook(bid) }
        // 本段睡眠：切到别的组就停
        if (consumeGroupChange(group)) {
            _status.value = "播完本段，已按睡眠定时停止"
        }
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
        opener.onChapterEnded()
    }


    // publishPlay / publishTask / publishTaskError 已搬进 PlaybackController，
    // 调用方改走 playback.*。这里不留转发函数，避免多一层无意义的透传。
}

