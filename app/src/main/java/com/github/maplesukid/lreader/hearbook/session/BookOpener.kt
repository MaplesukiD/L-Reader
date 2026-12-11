package com.github.maplesukid.lreader.hearbook.session

import androidx.media3.common.MediaMetadata
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.github.maplesukid.lreader.hearbook.audio.AudioTaskManager
import com.github.maplesukid.lreader.hearbook.data.BookMeta
import com.github.maplesukid.lreader.hearbook.data.ChapterLoader
import com.github.maplesukid.lreader.hearbook.audio.GenerationScheduler
import com.github.maplesukid.lreader.hearbook.data.HearBookLog
import com.github.maplesukid.lreader.hearbook.audio.HearBookPlayer
import com.github.maplesukid.lreader.hearbook.data.HearBookProgress
import com.github.maplesukid.lreader.hearbook.data.HearBookRepository
import com.github.maplesukid.lreader.hearbook.audio.HearBookTts
import com.github.maplesukid.lreader.hearbook.data.HearChapter
import com.github.maplesukid.lreader.hearbook.audio.PlaybackController
import com.github.maplesukid.lreader.hearbook.data.ReplaceRule
import com.github.maplesukid.lreader.hearbook.data.ScriptConverter
import com.github.maplesukid.lreader.hearbook.audio.SentenceStartsCache
import com.github.maplesukid.lreader.hearbook.audio.WavUtils

/**
 * 开书开章编排：书生命周期 + 章节打开 + 跳转，之前全堆在 HearBookSession 里。
 *
 * 从 Session 搬过来时只换引用（状态走构造器进来的 reading/playback/scheduler，
 * 宿主能力走 [Deps]），行为逐行一致：
 * 开书时的两次挂起校验、换书代次作废、失败兜底不清 loading、合并播校验口径，
 * 一个都没动。
 */
class BookOpener(
    private val scope: CoroutineScope,
    private val reading: ReadingSession,
    private val playback: PlaybackController,
    private val scheduler: GenerationScheduler,
    private val startsCache: SentenceStartsCache,
    private val deps: Deps,
) {

    /** 签名与引擎状态：算出来先校验再写回（调用方负责），这里只算不写 */
    data class SigState(val sig: String, val engineReady: Boolean)

    interface Deps {
        val repo: HearBookRepository?
        val tts: HearBookTts?
        val player: HearBookPlayer?
        val progress: HearBookProgress?
        val hearOn: Boolean
        val voiceLabel: String
        suspend fun replaceRules(): List<ReplaceRule>
        /** 本章播完回调：睡眠定时吃掉就返回 true（直接停，不再连播） */
        fun consumeChapterEnd(): Boolean
        fun isCurrentModelMissing(): Boolean
        /** 算签名（读 tts/设置/当前书脚本，行为和原来 Session.prepareSigState 一致） */
        suspend fun computeSigState(first: Int, rest: Int): SigState
        fun applyHearFlag(on: Boolean)
        fun stopAll()
        fun reportStatus(text: String)
        fun ensureService()
    }

    private val lock = Any()

    /** 朗读签名：决定音频内容的每一项，换了就进新桶重合成 */
    @Volatile
    var sig: String = ""

    /** 本地引擎是否可用：进书时加载模型，失败整条音频链路降级为只读 */
    @Volatile
    var engineReady: Boolean = false

    /** 上次听到的章/组：开章没显式指定起点时回到这里（不自动出声） */
    @Volatile
    private var savedAudioChapter: Int = -1

    @Volatile
    private var savedAudioGroup: Int = 0

    fun openBookChapter(id: String, chapter: Int) {
        // 同下：Loading 必须在 openBook 之后设置
        openBook(id)
        reading.setRoute(ReadingSession.ReaderRoute.Loading(id))
        val gen = reading.currentOpen()
        scope.launch {
            repeat(60) {
                val bk = reading.book.value
                if (bk?.id == id) {
                    withContext(Dispatchers.Main) {
                        if (chapter !in bk.chapters.indices) {
                            // 越界：清 loading 并把路由退回目录，别停在"正在打开"
                            if (reading.isCurrentOpen(gen)) {
                                reading.setRoute(ReadingSession.ReaderRoute.Catalog(id))
                            }
                        } else {
                            // Listen(null) = 读 audio_progress 续播，不要从章首重来
                            open(chapter, if (deps.hearOn) HearBookSession.OpenIntent.Listen() else HearBookSession.OpenIntent.Read())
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

    /**
     * 音频管理页的「播放」：语义就是出声，不受当前阅读/听书模式影响。
     * 直接打开听书模式再开章，避免纯阅读状态下点播放却跳正文。
     */
    fun playBookChapter(id: String, chapter: Int) {
        // 只改标志，不调用 setHearMode：否则会先给旧书当前章起一次合成
        if (!deps.hearOn) deps.applyHearFlag(true)
        // openBook 自己会把路由设成目录，Loading 必须放在它之后，否则永远被覆盖
        openBook(id)
        reading.setRoute(ReadingSession.ReaderRoute.Loading(id))
        val gen = reading.currentOpen()
        scope.launch {
            repeat(60) {
                val bk = reading.book.value
                if (bk?.id == id) {
                    withContext(Dispatchers.Main) {
                        if (chapter !in bk.chapters.indices) {
                            // 越界不能卡在"正在打开"
                            if (reading.isCurrentOpen(gen)) {
                                reading.setRoute(ReadingSession.ReaderRoute.Catalog(id))
                            }
                        } else {
                            // 音频管理页的播放：显式从该章开头出声
                            open(chapter, HearBookSession.OpenIntent.Listen(0))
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
        deps.stopAll()
        // 换书清播放列表：别书的条目留着没用，还会干扰章节边界判断
        deps.player?.reset()
        val gen = reading.beginOpen()
        reading.clearAnchor()
        reading.setRoute(ReadingSession.ReaderRoute.Catalog(id))
        playback.clearTasks()
        playback.state.value = HearBookSession.PlayState()
        playback.base = 0
        playback.loaded = 0
        playback.generated = 0
        synchronized(lock) { reading.bookId = id }
        reading.reader.value = null
        scope.launch {
            val r = deps.repo ?: return@launch
            val meta = r.readMeta(id) ?: return@launch
            // 用户快速换了另一本书：旧协程不许再写任何全局状态
            if (!reading.isCurrentOpen(gen) || reading.bookId != id) return@launch

            // 两次挂起（读收听进度、准备签名）都放在写回之前，签名用传参不与全局字段竞争
            val ap = deps.progress?.audioProgress(id)
            val newFirst = if (meta.firstGroupSize > 0) meta.firstGroupSize else HearBookTts.DEFAULT_FIRST_GROUP_SIZE
            val sigState = deps.computeSigState(newFirst, meta.groupSize)
            if (!reading.isCurrentOpen(gen) || reading.bookId != id) return@launch

            // 最后一次校验之后只做非挂起写回
            reading.groupSize = meta.groupSize
            reading.firstGroupSize = newFirst
            savedAudioChapter = ap?.first ?: -1
            savedAudioGroup = ap?.second ?: 0
            sig = sigState.sig
            engineReady = sigState.engineReady
            reading.book.value = meta
            reading.curCh = -1
            scheduler.refreshReady()
            // 老书（v2 时代导入的）没有 FTS 行：后台补一次，不挡开书
            scope.launch { runCatching { r.ensureFts(id) } }
            deps.reportStatus(
                if (deps.hearOn) "共 ${meta.chapters.size} 章 · 朗读音色：${deps.voiceLabel}"
                else "共 ${meta.chapters.size} 章"
            )
        }
    }

    fun backToShelf() {
        reading.beginOpen()
        reading.clearAnchor()
        reading.setRoute(ReadingSession.ReaderRoute.Shelf)
        deps.stopAll()
        playback.clearTasks()
        playback.state.value = HearBookSession.PlayState()
        playback.base = 0
        playback.loaded = 0
        playback.generated = 0
        synchronized(lock) { reading.bookId = "" }
        sig = ""
        reading.curCh = -1
        reading.reader.value = null
        reading.book.value = null
        playback.clearTasks()
        scheduler.clearReady()
        deps.reportStatus("")
    }

    fun refreshBooksOnly() {
        scope.launch { reading.book.value = deps.repo?.readMeta(reading.bookId) }
    }

    /** 统一开章入口：目录、搜索、划线、抽屉、书架「继续」都走这里 */
    fun open(chapter: Int, intent: HearBookSession.OpenIntent) {
        when (intent) {
            is HearBookSession.OpenIntent.Read -> openChapterForReading(chapter, intent.atEnd)
            is HearBookSession.OpenIntent.Listen -> openChapter(chapter, intent.autoPlayGroup, intent.offsetMs)
        }
    }

    fun openChapter(
        chapter: Int,
        autoPlayGroup: Int? = null,
        autoPlayOffsetMs: Int = 0,
        navigateToReader: Boolean = true,
    ) {
        val r = deps.repo ?: return
        val b = reading.book.value ?: return
        if (chapter < 0 || chapter >= b.chapters.size) return

        val openGen = reading.beginOpen()
        val bid = reading.bookId
        // 纯阅读不该动播放器：上一本书还在播时不能因为翻章被静默切断。
        // （切章不再 reset：播放列表按章保留，openChapterInternal 里 ensure + seek。）
        reading.curCh = chapter
        // 没显式指定起点时，听书模式下回到上次听到的组（不自动出声，点播放才响）
        val resumeGroup = autoPlayGroup
            ?: if (deps.hearOn && chapter == savedAudioChapter && savedAudioGroup > 0) savedAudioGroup else null
        playback.base = resumeGroup?.coerceAtLeast(0) ?: 0
        playback.loaded = 0
        playback.ready = playback.base
        playback.generated = 0
        playback.resetSentence()
        playback.pendingSeek = autoPlayGroup?.let { it to autoPlayOffsetMs }
        playback.waitingNext = false
        playback.state.value = HearBookSession.PlayState(
            chapter = chapter,
            phase = if (deps.hearOn) HearBookSession.PlaybackPhase.Preparing else HearBookSession.PlaybackPhase.Paused,
            playBase = playback.base,
        )

        scope.launch {
            var opened = false
            try {
                opened = openChapterInternal(r, b, bid, chapter, openGen, navigateToReader)
            } finally {
                // 失败兜底：读章失败/过期都不能卡在"正在打开"和 Preparing
                if (!opened && reading.bookId == bid && reading.isCurrentOpen(openGen)) {
                    if (navigateToReader) reading.setRoute(ReadingSession.ReaderRoute.Catalog(bid))
                    playback.update {
                        if (it.chapter == chapter && it.phase == HearBookSession.PlaybackPhase.Preparing)
                            it.copy(phase = HearBookSession.PlaybackPhase.Paused)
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
        navigateToReader: Boolean = true,
    ): Boolean {
            val ch = r.readChapter(bid, chapter) ?: return false
            if (reading.bookId != bid || !reading.isCurrentOpen(openGen)) return false
            val parsed = ChapterLoader.parse(ch.title, ch.content, reading.firstGroupSize, reading.groupSize, deps.replaceRules())
            if (reading.bookId != bid || !reading.isCurrentOpen(openGen)) return false
            val sents = parsed.sentences
            val paras = parsed.paragraphs
            val ranges = parsed.ranges
            reading.setContent(chapter, parsed)

            // 听书：先加载引擎，签名里才会有真实采样率。
            // 顺序反了会出现「WAV 按真实采样率写、签名记着模型常量」，下次开书整章判废重生成。
            if (deps.hearOn && !engineReady) {
                engineReady = deps.tts?.ensure() == true
                if (engineReady) {
                    val fresh = deps.computeSigState(reading.firstGroupSize, reading.groupSize).sig
                    if (fresh != sig && reading.bookId == bid && reading.isCurrentOpen(openGen)) sig = fresh
                }
            }

            // 一次读盘拿全（_sig + groups.json + 组文件），不再各自读一遍
            val info = r.loadChapterAudio(reading.bookId, chapter, sig)
            // 缺失/异常时长按字数插值补齐（只影响高亮与总时长显示，不写库）：
            // 跳段占位组（chars=0）自然保持 0，不会被估出奇怪的值
            val charCounts = ranges.map { rg -> rg.sumOf { sents.getOrNull(it)?.length ?: 0 } }
            val rawDurs = ranges.indices.map { i -> info.metas.getOrNull(i)?.durMs ?: 0 }
            playback.durations = WavUtils.resolveDurations(charCounts, rawDurs)
            playback.generated = info.generated
            r.touchChapter(reading.bookId, chapter)
            // 章末组粒度判定用：开章就把总组数告诉播放器
            deps.player?.setChapterTotalGroups(ranges.size)

            val cover = r.coverFile(reading.bookId).takeIf { it.exists() }
            playback.mediaMeta = MediaMetadata.Builder()
                .setTitle("${b.name} · ${ch.title}")
                .setArtist(b.name)
                .apply { if (cover != null) setArtworkUri(android.net.Uri.fromFile(cover)) }
                .build()

            // 如果等待加载引擎期间发生了句级跳转（pendingSeek 指向了更靠后的组），同步对齐 base 避免白白从旧锚点生成
            val jumpSeek = playback.pendingSeek
            if (jumpSeek != null && jumpSeek.first != playback.base) {
                playback.base = jumpSeek.first.coerceAtLeast(0)
            }
            // 只把 playBase 起连续存在的组列出来，前面的组不占位。
            // 文件存在性来自 loadChapterAudio 的一次目录扫描，不再逐组 open 读头
            var n = 0
            while (playback.base + n < ranges.size && info.existing.contains(playback.base + n)) n++
            playback.loaded = n
            playback.ready = playback.base + n
            val bucket = HearBookRepository.bucketFor(sig)
            val chapterFiles = (0 until n).map { i ->
                (playback.base + i) to r.resolvedGroupFile(reading.bookId, chapter, playback.base + i, bucket)
            }

            val saved = ChapterLoader.sentenceIndexAt(
                parsed.sentenceStarts,
                deps.progress?.savedOffset(bid, chapter) ?: 0,
            )
            reading.setAnchor(bid, chapter, saved)
            if (navigateToReader) {
                reading.reader.value = HearBookSession.ReaderState(chapter, ch.title, sents, ranges, paras)
                reading.setRoute(ReadingSession.ReaderRoute.Reading(bid, chapter))
            }
            playback.update { it.copy(
                chapter = chapter,
                playBase = playback.base,
                totalGroups = ranges.size,
                readyGroups = playback.ready,
                generated = playback.generated,
                knownMs = playback.durations.take(playback.ready.coerceAtMost(playback.durations.size)).sum(),
            ) }

            // 播放列表是持久的：ensure 该章条目连续存在（快速切章直接复用），
            // 然后定位过去。pendingSeek 的目标还没生成就不清，等 onGroupReady 到了再跳。
            val want = playback.pendingSeek
            val key = HearBookPlayer.keyOf(bid, chapter)
            if (want != null) {
                val idx = want.first - playback.base
                if (idx in 0 until playback.loaded) {
                    playback.pendingSeek = null
                    deps.player?.openChapter(key, chapterFiles, playback.mediaMeta, idx, want.second.toLong(), playback.base, autoPlay = true)
                    deps.ensureService()
                    playback.update { it.copy(phase = HearBookSession.PlaybackPhase.Playing) }
                } else {
                    deps.player?.openChapter(key, chapterFiles, playback.mediaMeta, 0, 0, playback.base)
                }
            } else {
                deps.player?.openChapter(key, chapterFiles, playback.mediaMeta, 0, 0, playback.base)
            }

            // 句起点采样：先查缓存（预取/上次打开算过就不再读盘），miss 才后台流式算。
            // 开章不同步等：先线性顶着，量出来自动换更准的（snapshot 每次现取）。
            // 合并播不影响：采样对象是组文件，合并只是换了条目组织，音频是同一批
            playback.sampledStarts = emptyMap()
            val cacheKey = sig
            scope.launch(Dispatchers.IO) {
                val cached = startsCache.get(bid, chapter, cacheKey)
                if (cached != null && reading.bookId == bid && reading.isCurrentOpen(openGen)) {
                    HearBookLog.info("采样", "第 ${chapter + 1} 章命中缓存，不重算")
                    playback.sampledStarts = cached
                    return@launch
                }
                val map = SentenceStartsCache.computeForChapter(
                    { g -> r.resolvedGroupFile(bid, chapter, g, bucket).takeIf { it.isFile } },
                    ranges,
                )
                if (reading.bookId == bid && reading.isCurrentOpen(openGen) && sig == cacheKey) {
                    playback.sampledStarts = map
                    startsCache.put(bid, chapter, cacheKey, map)
                }
            }

            if (!deps.hearOn) {
                deps.reportStatus("阅读模式：${ch.title}")
                return true
            }
            if (!engineReady) {
                playback.update { it.copy(phase = if (it.playing) HearBookSession.PlaybackPhase.Playing else HearBookSession.PlaybackPhase.Paused) }
                deps.reportStatus(
                    if (deps.isCurrentModelMissing()) "请先在设置中下载语音包或切换系统语音"
                    else ""
                )
                return true
            }
            val allReady = playback.generated >= ranges.size
            deps.reportStatus(
                if (allReady) "「${ch.title}」音频已备好，点播放"
                else "「${ch.title}」先看着，音频后台生成中…",
            )

            // 仅开章浏览（未点播放）时，引擎就绪即可落回 Paused，不再让界面一直在 Preparing 转圈
            if (playback.pendingSeek == null && !playback.waitingNext) {
                playback.update {
                    if (it.chapter == chapter && it.phase == HearBookSession.PlaybackPhase.Preparing) {
                        it.copy(phase = if (it.playing) HearBookSession.PlaybackPhase.Playing else HearBookSession.PlaybackPhase.Paused)
                    } else it
                }
            }
            // 显式指定起播组或句级跳播时立即抢占同章旧合成，避免旧任务继续推流或吞掉新起点
            if (playback.jumpTargetSentence != null || playback.pendingSeek != null) scheduler.invalidate()
            else scheduler.invalidateIfRunningOther(chapter)
            scheduler.request(chapter, AudioTaskManager.Prio.HIGH, playback.base)
            if (allReady) scheduler.prefetchFrom(chapter)
            scheduler.enforcePoolLater(chapter)
            return true
    }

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
        val r = deps.repo ?: return null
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

    /**
     * 按字符偏移跳章：进度条拖动用。先把偏移换算成句号，再走 jumpTo。
     */
    suspend fun jumpToOffset(chapter: Int, charOffset: Int, intent: HearBookSession.OpenIntent) {
        val bid = reading.bookId
        val r = deps.repo
        if (bid.isEmpty() || r == null) return
        val sentence = if (chapter == reading.curCh) {
            reading.sentenceIndexAt(charOffset)
        } else {
            val ch = r.readChapter(bid, chapter) ?: return
            val parsed = ChapterLoader.parse(ch.title, ch.content, reading.firstGroupSize, reading.groupSize, deps.replaceRules())
            ChapterLoader.sentenceIndexAt(parsed.sentenceStarts, charOffset)
        }
        jumpTo(chapter, sentence, intent)
    }

    /**
     * 跳到某章某句：先把目标章的句号换算成字符偏移再落盘，最后开章。
     * 跨章跳转不能只写句号——偏移若为 0，开章会落在章首而不是命中的那句。
     */
    suspend fun jumpTo(chapter: Int, sentence: Int, intent: HearBookSession.OpenIntent) {
        val bid = reading.bookId
        val r = deps.repo
        if (bid.isNotEmpty() && r != null) {
            val offset = if (chapter == reading.curCh) {
                // 当前章已经解析过，O(1)
                reading.offsetOfSentence(sentence)
            } else {
                // 跨章：只读一次目标章，把句号换成字符偏移
                val ch = r.readChapter(bid, chapter)
                if (ch == null) 0 else {
                    val parsed = ChapterLoader.parse(ch.title, ch.content, reading.firstGroupSize, reading.groupSize, deps.replaceRules())
                    parsed.sentenceStarts.getOrElse(sentence) { 0 }
                }
            }
            reading.setAnchor(bid, chapter, sentence)
            deps.progress?.saveText(bid, chapter, sentence, offset)
        }
        withContext(Dispatchers.Main) { open(chapter, intent) }
    }

    fun saveReadingPosition(chapter: Int, sentence: Int) {
        val bid = reading.bookId
        reading.setAnchor(bid, chapter, sentence)
        if (bid.isEmpty() || chapter < 0) return
        val cachedOffset = reading.offsetOfSentenceIn(chapter, sentence)
        scope.launch {
            val offset = cachedOffset ?: run {
                // 该章尚不在分章偏移缓存内（如无缝滚动刚跨章）：按该章自身正文算偏移，绝不写 0 覆盖或错章偏移
                val ch = deps.repo?.readChapter(bid, chapter) ?: return@launch
                val parsed = ChapterLoader.parse(ch.title, ch.content, reading.firstGroupSize, reading.groupSize, deps.replaceRules())
                reading.registerChapterSentences(chapter, parsed.sentences)
                parsed.sentenceStarts.getOrElse(sentence) { 0 }
            }
            deps.progress?.saveText(bid, chapter, sentence, offset)
        }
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
        val r = deps.repo ?: return
        val b = reading.book.value ?: return
        if (chapter < 0 || chapter >= b.chapters.size) return
        val gen = reading.beginOpen()
        val bid = reading.bookId
        scope.launch {
            val savedOffset = deps.progress?.savedOffset(bid, chapter) ?: 0
            if (reading.bookId != bid || !reading.isCurrentOpen(gen)) return@launch
            reading.openChapterForReading(
                chapter = chapter,
                atEnd = atEnd,
                bookId = bid,
                savedOffset = savedOffset,
                gen = gen,
                loadChapter = { r.readChapter(bid, it) },
                touch = { r.touchChapter(bid, it) },
                rules = deps.replaceRules(),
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
        deps.repo?.setScript(bookId, script)
        if (bookId == reading.bookId) {
            reading.book.value = deps.repo?.readMeta(bookId)
            val ch = reading.reader.value?.chapter ?: return
            if (deps.hearOn) open(ch, HearBookSession.OpenIntent.Listen()) else openChapterForReading(ch)
        }
    }

    /** 回到目录：保留声音（按需求：切页不连播，但声音不断） */
    fun closeReader() {
        reading.setRoute(ReadingSession.ReaderRoute.Catalog(reading.bookId))
        reading.closeReader()
        playback.waitingNext = false
        // 关键：清掉"待自动开播"，否则后台补音频到那一组会突然自己响起来
        playback.pendingSeek = null
    }

    /**
     * 章节边界：播放器播进了别的章的条目（player 已暂停并退回源条目开头）。
     * 直接复用本章播完的逻辑：等生成 / 连播下一章 / 停。
     * 跨书的条目直接忽略（换书时会清播放列表，这里是兜底）。
     */
    fun onChapterEnded() {
        if (!deps.hearOn) return
        val ch = reading.curCh
        if (ch < 0) return
        val total = reading.curRanges.size
        if (total == 0) return

        if (playback.ready < total) {
            playback.waitingNext = true
            playback.update { it.copy(phase = HearBookSession.PlaybackPhase.WaitingAudio) }
            deps.reportStatus("等后面音频生成…")
            return
        }
        // 无缝连播：后台/锁屏照样接下一章，不再要求"停在阅读页"
        // 睡眠定时（本章完）：吃掉这次连播，直接停
        if (deps.consumeChapterEnd()) return
        if (deps.progress?.autoNext() == false) {
            deps.reportStatus("本章播完（已关闭自动连播）")
            return
        }
        val b = reading.book.value ?: return
        val next = ch + 1
        if (next >= b.chapters.size) {
            deps.reportStatus("全书播完了")
            return
        }
        val inReader = reading.route.value is ReadingSession.ReaderRoute.Reading
        deps.reportStatus("自动播放第 ${next + 1} 章")
        openChapter(next, 0, navigateToReader = inReader)
        deps.ensureService()
    }

    /**
     * 给后台预分页读一章正文（不开章、不碰播放器）。
     * 目录标注/正文预读走这里，不经过 open 编排。
     */
    suspend fun readChapterForPrefetch(bookId: String, chapter: Int): HearChapter? =
        withContext(Dispatchers.IO) { deps.repo?.readChapter(bookId, chapter) }
}
