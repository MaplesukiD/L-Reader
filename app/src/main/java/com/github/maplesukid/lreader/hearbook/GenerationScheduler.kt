package com.github.maplesukid.lreader.hearbook

import android.os.SystemClock
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
    private val deps: Deps,
    private val startsCache: SentenceStartsCache,
) {

    /**
     * 调度器需要的宿主状态。只读（写回走 [playback] 或返回值），
     * 实现方（HearBookSession）按现有字段逐个提供，不新增可变状态。
     */
    interface Deps {
        val repo: HearBookRepository?
        val tts: HearBookTts?
        val player: HearBookPlayer?
        val progress: HearBookProgress?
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
        deps.reportStatus("已停止批量（当前这组会做完）")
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
            deps.reportStatus("本地引擎不可用（模型加载失败），暂时不能生成音频")
            return
        }
        // 批量只生成，绝不自动出声
        playback.pendingSeek = null
        val list = indices.filter { it >= 0 && !_ready.value.contains(it) }
        list.forEach { request(it, AudioTaskManager.Prio.LOW) }
        HearBookLog.info("批量", "加入队列 ${list.size} 章")
        deps.reportStatus("已加入批量队列：${list.size} 章（完成的会自动跳过）")
    }

    fun prefetchFrom(chapter: Int) {
        if (!deps.hearOn) return
        val count = deps.chapterCount
        if (count <= 0) return
        if (deps.sig.isEmpty()) return
        val end = minOf(chapter + (deps.progress?.prefetchAhead() ?: PREFETCH_AHEAD), count - 1)
        for (i in (chapter + 1)..end) {
            if (_ready.value.contains(i)) continue
            request(i, AudioTaskManager.Prio.NORMAL)
        }
    }

    fun enforcePoolLater(chapter: Int) {
        val r = deps.repo ?: return
        val bid = deps.bookId
        val ahead = deps.progress?.prefetchAhead() ?: PREFETCH_AHEAD
        val maxCh = deps.progress?.poolChapters() ?: 20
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

    /** 清空音频文件后，把内存里的"任务/已完成"状态也清掉，避免界面还显示已完成 */
    fun clearAudioState() {
        invalidate()
        playback.clearTasks()
        playback.resetSentence()
        _ready.value = emptySet()
        // 文件都没了，采样缓存里的起点全部作废（下次打开重算）
        startsCache.clear()
        previewGroups.clear()
        playback.update { it.copy(generated = 0, readyGroups = playback.base) }
        scope.launch { refreshReady() }
    }

    suspend fun refreshReady() {
        val r = deps.repo ?: return
        val s = deps.sig
        val bid = deps.bookId
        if (s.isEmpty()) {
            _ready.value = emptySet()
            return
        }
        val key = "$bid|$s|${HearBookRepository.audioGeneration}"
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
        HearBookLog.info("完成", "第 ${ch + 1} 章已生成")
        // 预取/批量生成的章也打一次访问戳：否则 LRU 淘汰会先把刚预取好的章删掉，
        // 用户顺着听下去反而要重新合成
        val bid = deps.bookId
        val r = deps.repo
        scope.launch { runCatching { r?.touchChapter(bid, ch) } }
        if (ch == deps.curCh) {
            playback.update { it.copy(phase = if (it.playing) HearBookSession.PlaybackPhase.Playing else HearBookSession.PlaybackPhase.Paused) }
            prefetchFrom(ch)
        }
    }

    private fun onGroupReady(
        ch: Int, group: Int, file: File, durMs: Int,
        expectGen: Int, expectBook: String, expectSig: String,
    ) {
        if (ch != deps.curCh) return
        // 快速切书时旧书的合成回调可能晚到：gen/book/sig 任一变化都丢弃
        if (taskQueue.generation() != expectGen) return
        if (deps.bookId != expectBook || deps.sig != expectSig) return
        // 播放列表从 playBase 开始连续追加，前面的组不占位。
        // 列表是持久的：只往尾部续，乱序到达的丢弃（文件已落盘，开章时补齐）。
        // 有首句预览占位的组：原地替换成整组文件，不断声。
        if (group == playback.base + playback.loaded) {
            val key = HearBookPlayer.keyOf(expectBook, ch)
            if (previewGroups.remove("$expectBook/$ch/$group")) {
                deps.player?.replaceGroupItem(key, group, file, playback.mediaMeta, durMs)
                // 延迟删预览文件，避免 ExoPlayer 正在读 FileDataSource 时被立即删除
                val pv = File(file.parentFile, "${file.nameWithoutExtension}.preview.wav")
                scope.launch {
                    delay(2_000)
                    runCatching { pv.delete() }
                }
            } else {
                deps.player?.appendGenerated(key, group, file, playback.mediaMeta)
            }
            playback.loaded += 1
            playback.ready = playback.base + playback.loaded
        }
        val durations = playback.durations.toMutableList()
        if (group < durations.size) {
            durations[group] = durMs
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
            playback.update { it.copy(phase = if (it.playing) HearBookSession.PlaybackPhase.Playing else HearBookSession.PlaybackPhase.Paused) }
            deps.reportStatus("在播：第 ${want.first + 1}/${deps.curRanges.size} 组")
        } else if (playback.waitingNext) {
            playback.waitingNext = false
            deps.player?.seekToGroup(playback.loaded - 1)
            deps.player?.play()
            deps.ensurePlaybackService()
            playback.update { it.copy(phase = if (it.playing) HearBookSession.PlaybackPhase.Playing else HearBookSession.PlaybackPhase.Paused) }
        }
    }

    private suspend fun runChapter(ch: Int, req: AudioTaskManager.Req) {
        val r = deps.repo ?: return
        val t = deps.tts ?: return
        if (!deps.engineReady) return
        val bid = deps.bookId
        if (bid.isEmpty() || deps.sig.isEmpty()) return
        val mySig = deps.sig
        val myFirst = deps.firstGroupSize
        val mySize = deps.groupSize
        // 本轮写进哪个桶：签名定，整轮不变（中途换签名会触发代次作废）
        val bucket = HearBookRepository.bucketFor(mySig)
        val startFrom = req.startFrom
        val myGen = taskQueue.beginRun(ch, req.prio)

        try {
            val chapter = r.readChapter(bid, ch) ?: return
            // 当前章复用界面已解析的结果，保证合成组界和显示组界一致；
            // 后台章走统一入口解析
            val parsed = if (ch == deps.curCh && deps.curSentences.isNotEmpty() && deps.curRanges.isNotEmpty()) null
            else ChapterLoader.parse("", chapter.content, myFirst, mySize, deps.replaceRules())
            val sentences = parsed?.sentences ?: deps.curSentences
            val ranges = parsed?.ranges ?: deps.curRanges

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
                markReady(ch, myGen, bid, mySig)
                return
            }

            playback.publishTask(ch, saved?.count { it.durMs > 0 } ?: 0, total, HearBookSession.TaskState.RUNNING)
            val metas = mutableListOf<GroupMeta>()
            var haveAudio = 0
            val chapterT0 = SystemClock.elapsedRealtime()
            for (i in ranges.indices) {
                if (taskQueue.shouldAbort(myGen, ch, i)) {
                    HearBookLog.warn(
                        "合成",
                        "第${ch + 1}章 中断于组${i + 1}/$total，已完成 $haveAudio 组"
                    )
                    if (metas.isNotEmpty()) r.writeGroups(bid, ch, metas, bucket)
                    playback.publishTask(ch, haveAudio, total, HearBookSession.TaskState.QUEUED)
                    // 被更高优先级抢占：把本章按原优先级放回队列，从断点继续；
                    // 会话重置/切书则不回队（gen 或 bookId 已变）
                    // 已有同章新请求（比如远跳）时别再补一个旧起点，交给队列里的新起点
                    if (taskQueue.generation() == myGen && deps.bookId == bid && !taskQueue.contains(ch)) {
                        request(ch, req.prio, i)
                    }
                    return
                }
                val range = ranges[i]
                val file = r.groupFile(bid, ch, i, bucket)
                val text = range.joinToString("") { sentences.getOrNull(it) ?: "" }
                val chars = text.length
                // 文件有效性用 WAV 头校验（替代原来的长度启发式）：
                // 截断/无头文件在这里就判坏，后面当缺失重合成，不会混进播放列表播到一半炸
                val exists = WavUtils.isWavReadable(file)

                // 跳段：用户从第 startFrom 组开始听，前面的组不生成；占位保持下标对齐
                if (!exists && i < startFrom) {
                    metas.add(GroupMeta(i, range.first, range.last, chars, 0))
                    continue
                }

                val t0 = SystemClock.elapsedRealtime()
                val durMs: Int = if (exists) {
                    saved?.getOrNull(i)?.durMs?.takeIf { it > 0 }
                        ?: WavUtils.durationMsOf(file).also {
                            // 存在但头非法（截断/无头）：当缺失处理，下面 haveAudio 不计数，
                            // 章不会被标"完成"，下次打开重验；文件本身由播放器解码时报错兜底。
                            // （isAudioFileOk 已用同一套解析挡过，能到这里的极少）
                            if (it <= 0) HearBookLog.warn("合成", "第${ch + 1}章 组${i + 1} 音频头异常，已按缺失处理")
                        }
                } else if (text.isBlank()) {
                    WavUtils.writeSilence(file, t.sampleRate, 250)
                    250
                } else {
                    // 首句预播：当前章第一组先合第一句（≤80 字）顶上，点播放立刻有声；
                    // 整组随后就到。只对正在听的章做，后台预取不凑这个热闹
                    if (!exists && ch == deps.curCh && i == startFrom && text.length > 100 && deps.hearOn) {
                        val firstSent = TxtParser.splitSentences(text).firstOrNull()?.take(80).orEmpty()
                        if (firstSent.isNotEmpty()) {
                            val pvFile = File(file.parentFile, "${file.nameWithoutExtension}.preview.wav")
                            val pvDur = runCatching { t.synthesizeTo(firstSent, pvFile) }.getOrNull() ?: 0
                            if (pvDur > 0 && taskQueue.generation() == myGen && deps.bookId == bid) {
                                val dd = playback.durations.toMutableList()
                                // 当前章的 durations 表可能还没建（签名刚换）：按需补齐
                                while (dd.size <= i) dd.add(0)
                                dd[i] = pvDur
                                playback.durations = dd
                                deps.player?.appendGenerated(HearBookPlayer.keyOf(bid, ch), i, pvFile, playback.mediaMeta)
                                previewGroups.add("$bid/$ch/$i")
                                // 等的就是这一组：直接从预览出声，不用等整组
                                val want = playback.pendingSeek
                                if (want != null && want.first == i) {
                                    playback.pendingSeek = null
                                    deps.player?.seekInGroup(i - playback.base, 0)
                                    deps.player?.play()
                                    deps.ensurePlaybackService()
                                    playback.update { it.copy(phase = if (it.playing) HearBookSession.PlaybackPhase.Playing else HearBookSession.PlaybackPhase.Paused) }
                                    deps.reportStatus("在播：第 ${i + 1}/${ranges.size} 组")
                                }
                            } else {
                                runCatching { pvFile.delete() }
                            }
                        }
                    }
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
                    // 该组刚重写：同章整章合并与句起点采样都已过期，先删掉，整章齐了再重拼
                    r.deleteMergedChapter(bid, ch, bucket)
                    startsCache.invalidate(bid, ch)
                    HearBookLog.info(
                        "合成",
                        "第${ch + 1}章 组${i + 1}/$total ${chars}字 " +
                            "${SystemClock.elapsedRealtime() - t0}ms"
                    )
                }

                metas.add(GroupMeta(i, range.first, range.last, chars, durMs))
                // 每 5 组落一次盘：原来每组都重写整个列表，一章 N 组是 O(N²)。
                // 丢数据风险很小——重跑时 exists 的音频会被复用，元数据可重算。
                if (metas.size % 5 == 0) r.writeGroups(bid, ch, metas, bucket)
                if (durMs > 0) haveAudio++
                playback.publishTask(ch, haveAudio, total, HearBookSession.TaskState.RUNNING)
                onGroupReady(ch, i, file, durMs, myGen, bid, mySig)
                if (ch == deps.curCh) {
                    playback.generated = haveAudio
                    playback.update { it.copy(generated = haveAudio) }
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
                    // 整章齐了：后台拼成单个文件（通知栏进度条按条目走，单条目就是章粒度）。
                    // 拼失败不影响：下次打开仍用分组播，只是不触发合并模式
                    r.tryMergeChapter(bid, ch, bucket, total, mySig)
                    // 采样预热：这章刚生成完，顺手把句起点算好进缓存，下次打开直接命中
                    scope.launch {
                        if (taskQueue.generation() != myGen || deps.bookId != bid) return@launch
                        val m = SentenceStartsCache.computeForChapter(
                            { g -> r.groupFile(bid, ch, g, bucket).takeIf { it.isFile } },
                            ranges,
                        )
                        if (taskQueue.generation() == myGen && deps.bookId == bid && m.isNotEmpty()) {
                            startsCache.put(bid, ch, mySig, m)
                        }
                    }
                }
            } else {
                // 跳段生成：本章不完整，标记回"未完成"，下次从头补
                playback.publishTask(ch, haveAudio, total, HearBookSession.TaskState.QUEUED)
                if (ch == deps.curCh) playback.update { it.copy(phase = if (it.playing) HearBookSession.PlaybackPhase.Playing else HearBookSession.PlaybackPhase.Paused) }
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
            if (ch == deps.curCh) playback.update { it.copy(phase = if (it.playing) HearBookSession.PlaybackPhase.Playing else HearBookSession.PlaybackPhase.Paused) }
            playback.publishTaskError(ch, e.message ?: "合成失败")
            HearBookLog.error("合成", "第 ${ch + 1} 章失败：${e.message}")
            deps.reportStatus("第 ${ch + 1} 章合成失败：${e.message}")
        } finally {
            taskQueue.endRun()
        }
    }
}
