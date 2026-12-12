package com.github.maplesukid.lreader.core.audio

import android.os.SystemClock
import com.github.maplesukid.lreader.core.audio.api.AudioGenerationHost
import com.github.maplesukid.lreader.core.tts.api.TtsError
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.github.maplesukid.lreader.core.text.ChapterParser
import com.github.maplesukid.lreader.core.data.api.AudioGroupMeta
import com.github.maplesukid.lreader.core.data.api.ChapterQueries
import com.github.maplesukid.lreader.core.diagnostics.DiagnosticSink
import com.github.maplesukid.lreader.core.diagnostics.error
import com.github.maplesukid.lreader.core.diagnostics.info
import com.github.maplesukid.lreader.core.diagnostics.warn
import com.github.maplesukid.lreader.core.model.playback.*
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.settings.ReplaceRule
import com.github.maplesukid.lreader.core.text.TocParser

/**
 * 音频生成调度器：排队 / 抢占 / 合成 / 落盘 / 预取 / 池淘汰，全部收敛在这里。
 *
 * 从 [HearBookSession] 拆出来——之前生成逻辑散在 Session 的十几个函数里，
 * 和开书/播放/设置代码搅在一起。拆分后 Session 只负责：
 * 开书开章编排、播放控制、设置与服务，生成只调 [request]/[batchChapters] 等入口。
 *
 * 线程模型不变：队列串行由 [AudioTaskManager] 保证单飞；
 * [runChapter] 跑在 IO 线程，只在方法边界读 [Deps] 的快照值。
 */
class GenerationScheduler(
    private val scope: CoroutineScope,
    private val playback: PlaybackController,
    private val host: AudioGenerationHost,
    private val audioCache: AudioCache?,
    private val ttsEngine: HearBookTts?,
    private val audioPlayer: HearBookPlayer?,
    private val chapterQueries: ChapterQueries?,
    private val diagnosticSink: DiagnosticSink,
    private val startsCache: SentenceStartsCache,
) {

    /** Internal adapter so the scheduler body keeps using snapshot reads. */
    private interface Deps {
        val cache: AudioCache?
        val tts: HearBookTts?
        val player: HearBookPlayer?
        val chapters: ChapterQueries?
        val diagnostics: DiagnosticSink
        val prefetchAhead: Int
        val poolChapters: Int
        val hearOn: Boolean
        val engineReady: Boolean
        val bookId: String
        val sig: String
        val groupSize: Int
        val firstGroupSize: Int
        val curCh: Int
        val curSentences: List<String>
        val curRanges: List<IntRange>
        val chapterCount: Int
        suspend fun replaceRules(): List<ReplaceRule>
        fun reportStatus(text: String)
        fun ensurePlaybackService()
    }

    private val deps: Deps = object : Deps {
        override val cache: AudioCache? get() = audioCache
        override val tts: HearBookTts? get() = ttsEngine
        override val player: HearBookPlayer? get() = audioPlayer
        override val chapters: ChapterQueries? get() = chapterQueries
        override val diagnostics: DiagnosticSink get() = diagnosticSink
        override val prefetchAhead: Int get() = host.prefetchAhead
        override val poolChapters: Int get() = host.poolChapters
        override val hearOn: Boolean get() = host.listening
        override val engineReady: Boolean get() = host.engineReady
        override val bookId: String get() = host.bookId
        override val sig: String get() = host.signature
        override val groupSize: Int get() = host.groupSize
        override val firstGroupSize: Int get() = host.firstGroupSize
        override val curCh: Int get() = host.chapter
        override val curSentences: List<String> get() = host.currentSentences
        override val curRanges: List<IntRange> get() = host.currentRanges
        override val chapterCount: Int get() = host.chapterCount
        override suspend fun replaceRules(): List<ReplaceRule> = host.replaceRules()
        override fun reportStatus(text: String) = host.reportStatus(text)
        override fun ensurePlaybackService() = host.ensurePlaybackService()
    }

    companion object {
        /** 默认向前预取章数（设置里没值时的兜底） */
        private const val PREFETCH_AHEAD = 5
    }

    /**
     * 首句预览过的组（"bid/ch/group"）：整组完成时要替换预览条目而不是追加。
     * 跑完即删；中途作废的残留无害（播放器按 id 查找，找不到就当普通追加）。
     */
    private val previewGroups = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    // 任务队列：排队/优先级/取消由 AudioTaskManager 负责
    private val taskQueue = AudioTaskManager(
        scope = scope,
        canRun = { deps.hearOn && deps.engineReady },
        onRun = ::runChapter,
        cancelNative = { deps.tts?.cancel() },
    )

    private val _ready = MutableStateFlow<Set<Int>>(emptySet())
    val ready: StateFlow<Set<Int>> = _ready

    fun clearReady() {
        _ready.value = emptySet()
    }

    /** refreshReady 结果缓存：签名和音频版本都没变就不重新读盘 */
    private var readyCacheKey: String = ""
    private var readyCacheSet: Set<Int> = emptySet()

    /** 池维护丢到后台，不挡界面；30 秒内最多跑一次（批量生成时避免 O(N²)） */
    private var lastPoolAt = 0L

    fun request(chapter: Int, prio: AudioTaskManager.Prio, startFrom: Int = 0) {
        if (deps.sig.isEmpty() || !deps.engineReady) return
        playback.ensureQueued(chapter)
        taskQueue.request(chapter, prio, startFrom)
    }

    /** 让在途合成任务全部作废：清空音频、改朗读选项时用 */
    fun invalidate() = taskQueue.invalidate()

    fun invalidateIfRunningOther(chapter: Int) {
        if (taskQueue.isRunningOther(chapter)) taskQueue.invalidate()
    }

    /** 清缓存前调用：作废在途任务并等它退出，避免删完又被写回 */
    suspend fun quiesce() = taskQueue.invalidateAndAwait()

    fun cancelBatch() {
        taskQueue.cancelLowPriority()
        deps.reportStatus("已停止后台批量生成")
    }

    fun batchChapters(indices: List<Int>) {
        if (!deps.hearOn) {
            deps.reportStatus("听书模式是关的")
            return
        }
        if (deps.sig.isEmpty()) {
            deps.reportStatus("还没准备好音频签名，重开一次书试试")
            return
        }
        if (!deps.engineReady) {
            deps.reportStatus("请先在设置中下载离线语音包或切换系统语音")
            return
        }
        // 批量只生成，绝不自动出声
        playback.pendingSeek = null
        val list = indices.filter { it >= 0 && !_ready.value.contains(it) }
        list.forEach { request(it, AudioTaskManager.Prio.LOW) }
        deps.diagnostics.info("批量", "加入队列 ${list.size} 章")
        deps.reportStatus("已加入批量队列：${list.size} 章（完成的会自动跳过）")
    }

    fun prefetchFrom(chapter: Int) {
        if (!deps.hearOn) return
        val count = deps.chapterCount
        if (count <= 0) return
        if (deps.sig.isEmpty()) return
        val end = minOf(chapter + (deps.prefetchAhead), count - 1)
        for (i in (chapter + 1)..end) {
            if (_ready.value.contains(i)) continue
            request(i, AudioTaskManager.Prio.NORMAL)
        }
    }

    fun enforcePoolLater(chapter: Int) {
        val r = deps.cache ?: return
        val bid = deps.bookId
        val ahead = deps.prefetchAhead
        val maxCh = deps.poolChapters
        if (maxCh <= 0) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastPoolAt < 30_000L) return
        lastPoolAt = now
        scope.launch {
            val protectCur = deps.curCh.takeIf { it >= 0 } ?: chapter
            runCatching { r.enforcePool(bid, protectCur, chapter + ahead, maxChapters = maxCh) }
            // 淘汰会删章；同步刷新「已完成」标记，别让界面还显示已生成
            refreshReady()
            playback.retainReady(_ready.value)
            // 播放列表同步清理：只留已完成 + 当前章，正在播的不动
            val keep = _ready.value.mapTo(mutableSetOf()) { HearBookPlayer.keyOf(bid, it) }
            keep.add(HearBookPlayer.keyOf(bid, deps.curCh))
            deps.player?.trimExcept(keep)
        }
    }

    /** 清空音频文件后，把内存里的任务/已完成状态/播放器列表彻底清掉，避免界面还显示进度或播到已删文件 */
    fun clearAudioState() {
        invalidate()
        deps.player?.reset()
        playback.clearTasks()
        playback.resetSentence()
        playback.jumpTargetSentence = null
        playback.pendingSeek = null
        playback.waitingNext = false
        playback.loaded = 0
        playback.generated = 0
        playback.ready = playback.base
        _ready.value = emptySet()
        readyCacheKey = ""
        readyCacheSet = emptySet()
        startsCache.clear()
        previewGroups.clear()
        runCatching {
            val bid = deps.bookId
            if (bid.isNotEmpty()) deps.cache?.let { File(it.bookDir(bid), ".jump_tmp").deleteRecursively() }
        }
        playback.update { it.copy(generated = 0, readyGroups = playback.base, phase = PlaybackPhase.PAUSED) }
    }

    suspend fun refreshReady() {
        val r = deps.cache ?: return
        val s = deps.sig
        val bid = deps.bookId
        if (s.isEmpty()) {
            _ready.value = emptySet()
            return
        }
        val key = "$bid|$s|${deps.cache?.generation() ?: 0}"
        if (key == readyCacheKey) {
            _ready.value = readyCacheSet
            return
        }
        // 一次列目录，只对已生成过音频的章读 _done，避免按章数 N 次读盘
        val dirs = runCatching { r.bookDir(bid).listFiles() }.getOrNull()
        val set = mutableSetOf<Int>()
        dirs?.forEach { d ->
            if (!d.isDirectory || !d.name.startsWith("a")) return@forEach
            val idx = d.name.removePrefix("a").toIntOrNull() ?: return@forEach
            if (r.isChapterReady(bid, idx, s)) set.add(idx)
        }
        readyCacheKey = key
        readyCacheSet = set
        _ready.value = set
    }

    fun markReady(ch: Int, expectGen: Int, expectBook: String, expectSig: String) {
        // 任务已作废就不再写完成集合，避免清缓存/切书后残留
        if (taskQueue.generation() != expectGen) return
        if (deps.bookId != expectBook || deps.sig != expectSig) return
        _ready.update { it + ch }
        playback.markReady(ch)
        deps.diagnostics.info("完成", "第 ${ch + 1} 章已生成")
        // 预取/批量生成的章也打一次访问戳：否则 LRU 淘汰会先把刚预取好的章删掉，
        // 用户顺着听下去反而要重新合成
        val bid = deps.bookId
        val r = deps.cache
        scope.launch { runCatching { r?.touchChapter(bid, ch) } }
        if (ch == deps.curCh) {
            playback.update { it.copy(phase = if (it.playing) PlaybackPhase.PLAYING else PlaybackPhase.PAUSED) }
            prefetchFrom(ch)
        }
    }

    private fun onGroupReady(
        ch: Int, group: Int, file: File, durMs: Int,
        expectGen: Int, expectBook: String, expectSig: String,
        tag: String = "",
        advanceLoaded: Boolean = true,
        isPreview: Boolean = false,
    ) {
        if (ch != deps.curCh) return
        // 快速切书时旧书的合成回调可能晚到：gen/book/sig 任一变化都丢弃
        if (taskQueue.generation() != expectGen) return
        if (deps.bookId != expectBook || deps.sig != expectSig) return
        val previewKey = "$expectBook/$ch/$group"
        if (tag.startsWith("T")) {
            val key = HearBookPlayer.keyOf(expectBook, ch)
            deps.player?.appendGenerated(key, group, file, playback.mediaMeta, tag = tag)
        } else if (isPreview) {
            if (group == playback.base + playback.loaded) {
                previewGroups.add(previewKey)
                val key = HearBookPlayer.keyOf(expectBook, ch)
                deps.player?.appendGenerated(key, group, file, playback.mediaMeta, tag = tag, isPreview = true)
                if (advanceLoaded) {
                    playback.loaded += 1
                    playback.ready = playback.base + playback.loaded
                }
            }
        } else if (previewGroups.remove(previewKey)) {
            val key = HearBookPlayer.keyOf(expectBook, ch)
            deps.player?.replaceGroupItem(key, group, file, playback.mediaMeta, durMs)
        } else if (group == playback.base + playback.loaded) {
            val key = HearBookPlayer.keyOf(expectBook, ch)
            deps.player?.appendGenerated(key, group, file, playback.mediaMeta, tag = tag)
            if (advanceLoaded) {
                playback.loaded += 1
                playback.ready = playback.base + playback.loaded
            }
        }
        val durations = playback.durations.toMutableList()
        if (group < durations.size) {
            durations[group] = if (tag.startsWith("T")) (durations[group] + durMs) else durMs
            playback.durations = durations
        }
        playback.update { st ->
            st.copy(
                readyGroups = playback.ready,
                knownMs = playback.durations.take(playback.ready.coerceAtMost(playback.durations.size)).sum(),
            )
        }

        val want = playback.pendingSeek
        if (want != null && want.first < playback.ready) {
            playback.pendingSeek = null
            deps.player?.seekInGroup(want.first - playback.base, want.second.toLong())
            deps.player?.play()
            deps.ensurePlaybackService()
            playback.update { it.copy(phase = PlaybackPhase.PLAYING) }
            deps.reportStatus("正在播放")
        } else if (playback.waitingNext && !tag.startsWith("T")) {
            playback.waitingNext = false
            deps.player?.seekToGroup(playback.loaded - 1)
            deps.player?.play()
            deps.ensurePlaybackService()
            playback.update { it.copy(phase = PlaybackPhase.PLAYING) }
        } else {
            playback.update { st ->
                if (st.phase == PlaybackPhase.PREPARING) {
                    st.copy(phase = if (st.playing) PlaybackPhase.PLAYING else PlaybackPhase.PAUSED)
                } else st
            }
        }
    }

    /**
     * 跳转起点未缓存时，切成「极速首包 L（10–28 字） + 流式小尾包 T0, T1, ...（每包 ≤ 42 字）」，
     * L 播着的同时 T0/T1/T2 边合成边直出 WAV 追加给播放器，消除"说完一句卡几秒"。
     */
    private fun cutJumpParts(text: String): List<String> {
        if (text.length <= 28) return listOf(text)
        val cuts = "。！？；，、,.!?;："
        var leadEnd = -1
        for (idx in 9 until minOf(34, text.length)) {
            if (text[idx] in cuts) {
                leadEnd = idx + 1
                break
            }
        }
        if (leadEnd < 0) leadEnd = minOf(24, text.length)
        val lead = text.substring(0, leadEnd)
        val rest = text.substring(leadEnd)
        if (rest.length <= 6) return listOf(text)

        val parts = ArrayList<String>(4)
        parts.add(lead)
        var pos = 0
        while (pos < rest.length) {
            val maxEnd = minOf(pos + 42, rest.length)
            var cut = -1
            if (maxEnd < rest.length) {
                for (k in maxEnd - 1 downTo pos + 10) {
                    if (rest[k] in "。！？；…!?;.\n") {
                        cut = k + 1
                        break
                    }
                }
                if (cut < 0) {
                    for (k in maxEnd - 1 downTo pos + 10) {
                        if (rest[k] in cuts) {
                            cut = k + 1
                            break
                        }
                    }
                }
            }
            if (cut < 0) cut = maxEnd
            val seg = rest.substring(pos, cut).trim()
            if (seg.isNotEmpty()) parts.add(seg)
            pos = cut
        }
        return parts
    }

    private suspend fun runChapter(ch: Int, req: AudioTaskManager.Req) {
        val r = deps.cache ?: return
        val t = deps.tts ?: return
        if (!deps.engineReady) return
        val bid = deps.bookId
        if (bid.isEmpty() || deps.sig.isEmpty()) return
        val mySig = deps.sig
        val myFirst = deps.firstGroupSize
        val mySize = deps.groupSize
        // 本轮写进哪个桶：签名定，整轮不变（中途换签名会触发代次作废）
        val bucket = AudioCache.bucketFor(mySig)
        val startFrom = req.startFrom
        val myGen = taskQueue.beginRun(ch, req.prio)

        try {
            val chapter = deps.chapters?.document(BookId(bid), ch) ?: return
            // 当前章复用界面已解析的结果，保证合成组界和显示组界一致；
            // 后台章走统一入口解析
            val parsed = if (ch == deps.curCh && deps.curSentences.isNotEmpty() && deps.curRanges.isNotEmpty()) null
            else ChapterParser.parse("", chapter.content, myFirst, mySize, deps.replaceRules())
            val sentences = parsed?.sentences ?: deps.curSentences
            val ranges = parsed?.groups ?: deps.curRanges

            if (ranges.isEmpty()) {
                r.markChapterReady(bid, ch, mySig)
                markReady(ch, myGen, bid, mySig)
                return
            }
            val total = ranges.size

            // 签名变了就清掉旧音频（换引擎/改分组/改解析规则）
            val restarted = r.beginChapterAudio(bid, ch, mySig)
            if (restarted && ch == deps.curCh) {
                playback.loaded = 0
                playback.ready = playback.base
                playback.durations = List(total) { 0 }
                // 签名变了旧条目作废：只删本章的，不动列表里别的章
                deps.player?.dropChapter(HearBookPlayer.keyOf(bid, ch))
            }
            val saved = if (restarted) null else r.readGroups(bid, ch)

            if (saved != null && saved.size == total && r.isChapterReady(bid, ch, mySig)) {
                // 通知栏点「关闭」后（stopAll）播放器里当前章条目已被清空，此时点续播会命中已完整快路径；
                // 若只调 markReady 直接返回，onGroupReady 永远不会触发、pendingSeek 永久挂起无声！
                // 这里把磁盘上已就绪的组补回播放器并消费 pendingSeek，零重新合成直接出声。
                if (ch == deps.curCh) {
                    val curStart = (playback.base + playback.loaded).coerceIn(0, total)
                    for (i in curStart until total) {
                        if (taskQueue.generation() != myGen) return
                        val f = r.resolvedGroupFile(bid, ch, i, bucket)
                        if (AudioCodec.isReadable(f)) {
                            val dur = saved[i].durationMs.takeIf { it > 0 } ?: AudioCodec.durationMsOf(f)
                            onGroupReady(ch, i, f, dur, myGen, bid, mySig)
                        }
                    }
                    val wantLeft = playback.pendingSeek
                    if (wantLeft != null && wantLeft.first in playback.base until playback.ready) {
                        playback.pendingSeek = null
                        deps.player?.seekInGroup(wantLeft.first - playback.base, wantLeft.second.toLong())
                        deps.player?.play()
                        deps.ensurePlaybackService()
                        playback.update { it.copy(phase = PlaybackPhase.PLAYING) }
                        deps.reportStatus("正在播放")
                    }
                }
                markReady(ch, myGen, bid, mySig)
                return
            }

            playback.publishTask(ch, saved?.count { it.durationMs > 0 } ?: 0, total, TaskState.RUNNING)
            val metas = mutableListOf<AudioGroupMeta>()
            var haveAudio = 0
            val chapterT0 = SystemClock.elapsedRealtime()
            for (i in ranges.indices) {
                if (taskQueue.shouldAbort(myGen, ch, i)) {
                    deps.diagnostics.warn(
                        "合成",
                        "第${ch + 1}章 中断于第 ${i + 1}/$total 段，已完成 $haveAudio 段"
                    )
                    if (metas.isNotEmpty()) r.writeGroups(bid, ch, metas, bucket)
                    playback.publishTask(ch, haveAudio, total, TaskState.QUEUED)
                    // 被更高优先级抢占：把本章按原优先级放回队列，从断点继续；
                    // 会话重置/切书则不回队（gen 或 bookId 已变）
                    // 已有同章新请求（比如远跳）时别再补一个旧起点，交给队列里的新起点
                    if (taskQueue.generation() == myGen && deps.bookId == bid && !taskQueue.contains(ch)) {
                        request(ch, req.prio, i)
                    }
                    return
                }
                val range = ranges[i]
                val resolved = r.resolvedGroupFile(bid, ch, i, bucket)
                val targetFile = r.groupFile(bid, ch, i, bucket)
                val chars = range.sumOf { sentences.getOrNull(it)?.length ?: 0 }
                val exists = AudioCodec.isReadable(resolved)

                // 跳段：用户从第 startFrom 段开始听，前面的段不推流到播放器；保留元信息占位对齐
                if (i < startFrom) {
                    val skipDur = if (exists) (saved?.getOrNull(i)?.durationMs?.takeIf { it > 0 } ?: AudioCodec.durationMsOf(resolved)) else 0
                    metas.add(AudioGroupMeta(i, range.first, range.last, chars, skipDur))
                    if (skipDur > 0) haveAudio++
                    continue
                }

                // 跳转目标：只要从指定句起跳（含未缓存组与缺句起点的已缓存组），
                // 均切成极速首包 L + 流式小尾包 T0/T1…，直出 WAV 零转码延迟
                val jt = playback.jumpTargetSentence
                if (i == startFrom && jt != null && jt.first == bid && jt.second == ch && jt.third in range) {
                    playback.jumpTargetSentence = null
                    val startSent = jt.third
                    val textFromS = TocParser.joinForSpeech(sentences, startSent..range.last)
                    if (textFromS.isNotBlank()) {
                        val parts = cutJumpParts(textFromS)
                        val leadText = parts.first()
                        val tailParts = if (parts.size > 1) parts.subList(1, parts.size) else emptyList()
                        val tmpDir = File(r.bookDir(bid), ".jump_tmp").apply {
                            mkdirs()
                            // 只清理非本代次的旧临时切片，避免删除仍在被播放器释出的文件句柄
                            listFiles()?.forEach { old ->
                                if (!old.name.contains("_g${myGen}_")) runCatching { old.deleteRecursively() }
                            }
                        }
                        val leadOut = File(tmpDir, "${ch}_${i}_g${myGen}_L.wav")
                        val relOffsets = IntArray((range.last - startSent + 1) + 1)
                        val totalSpeechLen = textFromS.length
                        for (idx in startSent..range.last) {
                            val k = idx - startSent
                            relOffsets[k + 1] = if (idx == range.last) {
                                totalSpeechLen
                            } else {
                                TocParser.joinForSpeech(sentences, startSent..idx)
                                    .length
                                    .coerceIn(relOffsets[k], totalSpeechLen)
                            }
                        }
                        if (tailParts.isNotEmpty()) deps.player?.setJumpGroupPending(i)
                        if (!t.isReady && !t.ensure()) {
                            deps.player?.clearJumpGroupPending(i)
                            return
                        }
                        try {
                            val durL = t.synthesizeTo(leadText, leadOut)
                            if (taskQueue.generation() != myGen) {
                                runCatching { leadOut.delete() }
                                return
                            }
                            val slices = linkedMapOf(
                                "L" to PlaybackController.JumpPart(0, leadText.length, durL)
                            )
                            playback.jumpSlice = PlaybackController.JumpSlice(
                                bookId = bid,
                                chapter = ch,
                                group = i,
                                startSentence = startSent,
                                endSentence = range.last,
                                relCharOffsets = relOffsets,
                                slices = slices.toMap(),
                            )
                            onGroupReady(ch, i, leadOut, durL, myGen, bid, mySig, tag = "L")

                            var charCursor = leadText.length
                            for ((tIdx, tailPart) in tailParts.withIndex()) {
                                if (taskQueue.shouldAbort(myGen, ch, i)) break
                                val tag = "T$tIdx"
                                val tailOut = File(tmpDir, "${ch}_${i}_g${myGen}_${tag}.wav")
                                val durT = t.synthesizeTo(tailPart, tailOut)
                                if (taskQueue.generation() != myGen) {
                                    runCatching { tailOut.delete() }
                                    return
                                }
                                if (tIdx == tailParts.lastIndex) {
                                    deps.player?.clearJumpGroupPending(i)
                                }
                                slices[tag] = PlaybackController.JumpPart(charCursor, tailPart.length, durT)
                                charCursor += tailPart.length
                                playback.jumpSlice = playback.jumpSlice?.copy(slices = slices.toMap())
                                onGroupReady(ch, i, tailOut, durT, myGen, bid, mySig, tag = tag, advanceLoaded = false)
                            }
                        } finally {
                            deps.player?.clearJumpGroupPending(i)
                        }
                        val savedDur = if (exists) (saved?.getOrNull(i)?.durationMs ?: 0) else 0
                        metas.add(AudioGroupMeta(i, range.first, range.last, chars, savedDur))
                        continue
                    }
                }

                val t0 = SystemClock.elapsedRealtime()
                val text = if (!exists) TocParser.joinForSpeech(sentences, range) else ""
                val durMs: Int = if (exists) {
                    saved?.getOrNull(i)?.durationMs?.takeIf { it > 0 }
                        ?: AudioCodec.durationMsOf(resolved).also {
                            if (it <= 0) deps.diagnostics.warn("合成", "第${ch + 1}章 第${i + 1}段 音频头异常，已按缺失处理")
                        }
                } else if (text.isBlank()) {
                    val sil = File(targetFile.parentFile, "${targetFile.nameWithoutExtension}.wav")
                    WavUtils.writeSilence(sil, t.sampleRate, 250)
                    250
                } else {
                    if (!t.isReady && !t.ensure()) return
                    deps.diagnostics.info("合成", "第${ch + 1}章 片段 ${i + 1}/$total（${chars}字）开始…")
                    val needFastPreview = ch == deps.curCh &&
                        (playback.pendingSeek?.first == i || i <= playback.base + 1) &&
                        !exists
                    val previewFile = if (needFastPreview) {
                        File(File(r.bookDir(bid), ".jump_tmp"), "${ch}_${i}_P.wav")
                    } else null
                    val groupSents = range.map { sentences.getOrNull(it).orEmpty() }
                    t.synthesizeGroup(
                        groupSentences = groupSents,
                        outFile = targetFile,
                        previewFile = previewFile,
                        onPreviewReady = if (previewFile != null) { pf, pMs ->
                            onGroupReady(ch, i, pf, pMs, myGen, bid, mySig, isPreview = true)
                        } else null,
                        onSentenceStarts = { starts ->
                            // 采样时间落盘：重开 App/重开章后仍按真实句起点定位，
                            // 而不是退回"按字数线性插值"（长句能偏 1~3 秒）
                            r.writeSentenceStarts(bid, ch, i, bucket, starts)
                            if (taskQueue.generation() == myGen && ch == deps.curCh) {
                                playback.sampledStarts = playback.sampledStarts + (i to starts)
                            }
                        },
                    )
                }
                val file = if (exists) resolved else r.resolvedGroupFile(bid, ch, i, bucket)
                if (!exists) {
                    // 合成期间被作废（切书/清缓存/用户跳章）：刚写的文件删掉，别再发布
                    if (taskQueue.generation() != myGen) {
                        previewGroups.remove("$bid/$ch/$i")
                        runCatching { file.delete() }
                        return
                    }
                    startsCache.invalidate(bid, ch)
                    deps.diagnostics.info(
                        "合成",
                        "第${ch + 1}章 片段 ${i + 1}/$total（${chars}字）" +
                            "${SystemClock.elapsedRealtime() - t0}ms"
                    )
                }

                metas.add(AudioGroupMeta(i, range.first, range.last, chars, durMs))
                if (metas.size % 15 == 0) r.writeGroups(bid, ch, metas, bucket)
                if (durMs > 0) haveAudio++
                if (taskQueue.generation() == myGen) {
                    playback.publishTask(ch, haveAudio, total, TaskState.RUNNING)
                    onGroupReady(ch, i, file, durMs, myGen, bid, mySig)
                    if (ch == deps.curCh) {
                        playback.generated = haveAudio
                        playback.update { it.copy(generated = haveAudio) }
                    }
                }
            }

            // 章末兜底落盘（配合循环里每 5 组的增量写）
            r.writeGroups(bid, ch, metas, bucket)

            val allDone = haveAudio >= total
            if (allDone) {
                r.markChapterReady(bid, ch, mySig)
                playback.markReady(ch)
                markReady(ch, myGen, bid, mySig)
                if (taskQueue.generation() == myGen && deps.bookId == bid) {
                    // 采样预热：这章刚生成完，顺手把句起点算好进缓存，下次打开直接命中
                    scope.launch {
                        if (taskQueue.generation() != myGen || deps.bookId != bid) return@launch
                        val m = SentenceStartsCache.computeForChapter(
                            { g -> r.resolvedGroupFile(bid, ch, g, bucket).takeIf { it.isFile } },
                            ranges,
                        )
                        if (taskQueue.generation() == myGen && deps.bookId == bid && m.isNotEmpty()) {
                            startsCache.put(bid, ch, mySig, m)
                        }
                    }
                }
            } else if (taskQueue.generation() == myGen) {
                playback.publishTask(ch, haveAudio, total, TaskState.QUEUED)
                if (ch == deps.curCh) playback.update { it.copy(phase = if (it.playing) PlaybackPhase.PLAYING else PlaybackPhase.PAUSED) }
                prefetchFrom(ch)
            }
            deps.diagnostics.info(
                "合成",
                "第${ch + 1}章 完成 ${haveAudio}/$total 段，" +
                    "共 ${SystemClock.elapsedRealtime() - chapterT0}ms"
            )
            // 每章生成完都做一次池维护（原来只对当前章做，批量生成时永远不淘汰）
            enforcePoolLater(ch)
        } catch (e: CancellationException) {
            if (taskQueue.generation() == myGen) {
                playback.retainOnlyReady()
                if (ch == deps.curCh) {
                    playback.update {
                        if (it.phase == PlaybackPhase.PREPARING ||
                            it.phase == PlaybackPhase.WAITING_AUDIO
                        ) it.copy(phase = if (it.playing) PlaybackPhase.PLAYING else PlaybackPhase.PAUSED)
                        else it
                    }
                }
            }
            throw e
        } catch (e: Throwable) {
            // 任务已作废（取消导致的 Cancelled 错误）：不是失败，直接退
            if (taskQueue.generation() != myGen) return
            if (e is HearBookTtsException && e.error == TtsError.Cancelled) return
            // 合成失败也要把「合成中」放掉，否则界面会一直转圈等一组永远不会来的音频
            if (ch == deps.curCh) playback.update { it.copy(phase = if (it.playing) PlaybackPhase.PLAYING else PlaybackPhase.PAUSED) }
            playback.publishTaskError(ch, e.message ?: "合成失败")
            deps.diagnostics.error("合成", "第 ${ch + 1} 章失败：${e.message}")
            deps.reportStatus("第 ${ch + 1} 章合成失败：${e.message}")
        } finally {
            taskQueue.endRun()
        }
    }
}
