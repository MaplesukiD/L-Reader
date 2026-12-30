package com.github.maplesukid.lreader.hearbook.audio

import android.os.SystemClock
import com.github.maplesukid.tts.local.TtsError
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.github.maplesukid.lreader.core.data.ChapterLoader
import com.github.maplesukid.lreader.core.data.GroupMeta
import com.github.maplesukid.lreader.core.data.HearBookLog
import com.github.maplesukid.lreader.core.data.HearBookProgress
import com.github.maplesukid.lreader.core.data.HearBookRepository
import com.github.maplesukid.lreader.hearbook.session.HearBookSession
import com.github.maplesukid.lreader.core.data.ReplaceRule
import com.github.maplesukid.lreader.core.data.ScriptConverter
import com.github.maplesukid.lreader.core.data.TxtParser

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
        /** 外部是否请求暂停后台角色/性别扫描（仅在移除/切换模型包期间置 true） */
        val characterScanPaused: Boolean get() = false
        /** 前台听书是否正处于起播/等音频状态，供后台 NER/性别扫描让路 */
        val isForegroundWaiting: Boolean get() = false
        suspend fun replaceRules(): List<ReplaceRule>
        fun reportStatus(text: String)
        fun ensurePlaybackService()
    }

    companion object {
        /** 默认向前预取章数（设置里没值时的兜底） */
        private const val PREFETCH_AHEAD = 1
        private const val JUMP_LEAD_LIMIT = 28
        private const val JUMP_TAIL_LIMIT = 42
        private const val JUMP_SOFT_CUTS = "。！？；，、,.!?;："
        private const val JUMP_STRONG_CUTS = "。！？；…!?;.\n"
        /** 后台角色扫描失败/暂停后的短冷却节流（不永久封杀同章新发现说话人的定向补扫） */
        private const val SCAN_RETRY_COOLDOWN_MS = 10_000L

        /**
         * 将单段文本按标点切出不超过 [maxLen] 的前缀与余段（保证前缀非空且严格变短）。
         * 若余段去掉引号与空白后为空，则不切分，避免留下孤立引号碎片。
         */
        private fun splitJumpTextAt(text: String, maxLen: Int, isLead: Boolean): Pair<String, String> {
            if (text.length <= maxLen || maxLen <= 0) return text to ""
            var cut = -1
            if (isLead) {
                val minIdx = minOf(9, maxLen - 1).coerceAtLeast(1)
                val upper = minOf(maxLen, text.length)
                for (idx in minIdx until upper) {
                    if (text[idx] in JUMP_SOFT_CUTS) {
                        cut = idx + 1
                        break
                    }
                }
                if (cut < 0) cut = minOf(maxLen, text.length)
            } else {
                val minIdx = minOf(10, maxLen - 1).coerceAtLeast(1)
                for (k in maxLen - 1 downTo minIdx) {
                    if (text[k] in JUMP_STRONG_CUTS) {
                        cut = k + 1
                        break
                    }
                }
                if (cut < 0) {
                    for (k in maxLen - 1 downTo minIdx) {
                        if (text[k] in JUMP_SOFT_CUTS) {
                            cut = k + 1
                            break
                        }
                    }
                }
                if (cut < 0) cut = maxLen
            }
            val head = text.substring(0, cut)
            val rest = text.substring(cut)
            val meaningfulRest = rest.trim('“', '”', '「', '」', '『', '』', '"', '\'', ' ', '\t')
            if (meaningfulRest.isEmpty() || rest.length <= 4) {
                return text to ""
            }
            return head to rest
        }

        /**
         * 把已按整章上下文解析好角色的 [DialogScriptParser.ScriptPiece] 列表，
         * 打包成「极速首包 L (≤28字) + 流式尾包 T0, T1… (每包 ≤42字)」：
         * 超长片段切分后仍原样继承 [DialogScriptParser.ScriptPiece.role] 与 `sentenceIndex`，
         * 既保住秒出声，又不劈断引号导致后半截丢男女音色。
         */
        internal fun packJumpPieceBatches(
            pieces: List<DialogScriptParser.ScriptPiece>,
            leadLimit: Int = JUMP_LEAD_LIMIT,
            tailLimit: Int = JUMP_TAIL_LIMIT,
        ): List<List<DialogScriptParser.ScriptPiece>> {
            val queue = ArrayDeque<DialogScriptParser.ScriptPiece>(pieces.size)
            for (p in pieces) {
                if (p.text.isNotBlank()) queue.addLast(p)
            }
            if (queue.isEmpty()) return emptyList()

            val batches = ArrayList<List<DialogScriptParser.ScriptPiece>>(4)
            while (queue.isNotEmpty()) {
                val isLead = batches.isEmpty()
                val limit = if (isLead) leadLimit else tailLimit
                val batch = ArrayList<DialogScriptParser.ScriptPiece>(4)
                var curLen = 0

                while (queue.isNotEmpty()) {
                    val p = queue.removeFirst()
                    val len = p.text.length
                    if (curLen + len <= limit) {
                        batch.add(p)
                        curLen += len
                        continue
                    }
                    val remaining = limit - curLen
                    // 已有足够字数且剩余预算太小时，直接收包，不把下一段切出极短残片
                    if (curLen >= 10 && remaining < 8) {
                        queue.addFirst(p)
                        break
                    }
                    val splitBudget = if (curLen == 0) limit else remaining
                    val (head, rest) = splitJumpTextAt(p.text, splitBudget, isLead = isLead && curLen == 0)
                    batch.add(p.copy(text = head))
                    if (rest.isNotEmpty()) {
                        queue.addFirst(p.copy(text = rest))
                    }
                    break
                }
                if (batch.isNotEmpty()) batches.add(batch)
            }
            return batches
        }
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

    /** 失败/暂停后的短冷却节流时间戳（按 bookId），防止异常时高频空转但不封杀新说话人补扫 */
    private val lastFailedScanAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** 按书单飞锁：同一本书同时只允许一个后台 NER/定向性别扫描或手动全书扫描协程 */
    private val activeBookScans = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    /** 当前在途的后台角色/性别扫描任务，供 [quiesce] 在删模型前等其安全退出 */
    @Volatile
    private var activeScanJob: kotlinx.coroutines.Job? = null
    @Volatile
    private var activeScanBookId: String = ""

    internal fun tryAcquireBookScan(bookId: String): Boolean =
        bookId.isNotBlank() && activeBookScans.add(bookId)

    internal fun releaseBookScan(bookId: String) {
        if (bookId.isNotBlank()) activeBookScans.remove(bookId)
    }

    internal fun clearWarmupThrottle(bookId: String = "") {
        if (bookId.isBlank()) lastFailedScanAt.clear() else lastFailedScanAt.remove(bookId)
    }

    /** 取消并等待指定书正在进行的自动后台角色扫描（供手动全书分析接管单飞锁） */
    internal suspend fun cancelAndAwaitActiveScanForBook(bookId: String) {
        if (bookId.isBlank() || activeScanBookId != bookId) return
        val scanJob = activeScanJob ?: return
        if (scanJob.isActive) {
            scanJob.cancel()
            kotlinx.coroutines.withTimeoutOrNull(2_000L) { scanJob.join() }
        }
    }

    private fun flushDirtyCharacterCache(t: HearBookTts, r: HearBookRepository, bid: String) {
        if (bid.isBlank() || !t.isBookCharacterCacheDirty(bid)) return
        val cacheFile = File(r.bookDir(bid), BookCharacterGenderStore.CACHE_FILE_NAME)
        runCatching { t.saveBookCharacterCache(bid, cacheFile) }
    }

    /** 按需启动单飞后台角色扫描：分两阶段——先极速扫当前章 NER + 当前章角色 3 桶定向性别，再补扫邻章（ch+1/ch-1） */
    private fun launchBackgroundCharacterScanIfNeeded(
        t: HearBookTts,
        r: HearBookRepository,
        bid: String,
        ch: Int,
        curContent: String,
    ) {
        val count = deps.chapterCount
        if (bid.isBlank() || count <= 0 || deps.characterScanPaused || !deps.hearOn || deps.bookId != bid) return
        val hasUnscannedNear = {
            !t.isNerChapterScanned(bid, ch) || (ch + 1 < count && !t.isNerChapterScanned(bid, ch + 1))
        }
        val needWarmup = t.needsBookCharacterWarmup(bid)
        val needNer = t.isRoleModelsReady() && hasUnscannedNear()
        val needTargeted = t.isRoleModelsReady() && t.untargetedConfirmedSpeakers(bid, limit = 1).isNotEmpty()
        if (!needWarmup && !needNer && !needTargeted) return

        val cacheFile = File(r.bookDir(bid), BookCharacterGenderStore.CACHE_FILE_NAME)
        val cacheHit = t.loadBookCharacterCache(bid, cacheFile)
        val stillNeedNer = t.isRoleModelsReady() && hasUnscannedNear()
        val stillNeedTargeted = t.isRoleModelsReady() && t.untargetedConfirmedSpeakers(bid, limit = 1).isNotEmpty()
        if (cacheHit && !stillNeedNer && !stillNeedTargeted) {
            val chars = t.listBookCharacters(bid)
            val femCnt = chars.count { it.gender == CharacterGender.FEMALE }
            val manCnt = chars.count { it.gender == CharacterGender.MALE }
            val unkCnt = chars.count { it.gender == CharacterGender.UNKNOWN }
            val manualCnt = chars.count { it.isManual }
            HearBookLog.info("角色", "载入角色表：共 ${chars.size} 人（女 $femCnt / 男 $manCnt / 待确认 $unkCnt / 手动 $manualCnt，已分析 ${t.nerScannedChapterCount(bid)} 章）")
            return
        }

        val now = SystemClock.elapsedRealtime()
        val lastFail = lastFailedScanAt[bid] ?: 0L
        if (lastFail > 0L && now - lastFail < SCAN_RETRY_COOLDOWN_MS) return

        if (!activeBookScans.add(bid)) return

        activeScanBookId = bid
        val job = scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val modelScanMode = t.isRoleModelsReady()
            val shouldPauseScan = {
                deps.characterScanPaused || (modelScanMode && !t.isRoleModelsReady()) || deps.bookId != bid || !deps.hearOn
            }
            var pausedOrFailed = false
            try {
                if (modelScanMode) {
                    val bookScript = runCatching { r.bookScript(bid) }.getOrDefault(ScriptConverter.ORIG)
                    val readBatch: suspend (List<Int>) -> Map<Int, String> = { idxs ->
                        runCatching {
                            val map = r.readChapterContents(bid, idxs, bookScript)
                            if (ch in idxs && curContent.isNotEmpty() && ch !in map) {
                                map + (ch to curContent)
                            } else {
                                map
                            }
                        }.getOrDefault(emptyMap())
                    }
                    val readSingle: suspend (Int) -> String? = { idx ->
                        if (idx == ch) curContent else runCatching { r.readChapter(bid, idx)?.content }.getOrNull()
                    }
                    var dirty = t.isBookCharacterCacheDirty(bid)

                    // 阶段 A（极速热身当前章）：先单章 NER（~0.6s）→ 释放 NER → 立刻定向采样当前章出场角色并失效剧本缓存，
                    // 让当前章从后续片段起立刻切入真实男女声，不再等整章播完才事后补扫。
                    if (!pausedOrFailed && curContent.isNotBlank() && !t.isNerChapterScanned(bid, ch)) {
                        runCatching {
                            val n = t.scanChaptersWithModels(
                                bookId = bid,
                                chapters = listOf(ch to curContent),
                                shouldPause = shouldPauseScan,
                                runGenderPass = false,
                                externalBusy = { deps.isForegroundWaiting },
                            )
                            if (n > 0) dirty = true
                        }.onFailure {
                            if (it is CancellationException) throw it
                            pausedOrFailed = true
                        }
                    }
                    if (shouldPauseScan()) pausedOrFailed = true

                    if (!pausedOrFailed) {
                        // 阶段 A 优先扫本章尚未确定性别（UNKNOWN）的角色并按本章首次出场顺序排最前，
                        // 已自带性别称谓（如“长腿少女”“阿宝叔”）排在后面复核，避免开篇真角色被堵死成旁白。
                        val curSpeakers = t.untargetedConfirmedSpeakers(bid, limit = 15)
                            .filter { curContent.isEmpty() || it in curContent }
                            .sortedWith(
                                compareBy<String> { t.hasResolvedCharacterGender(bid, it) }
                                    .thenBy { name ->
                                        if (curContent.isEmpty()) 0
                                        else curContent.indexOf(name).let { pos -> if (pos >= 0) pos else Int.MAX_VALUE }
                                    }
                            )
                        if (curSpeakers.isNotEmpty()) {
                            runCatching {
                                val scannedCnt = t.targetedScanSpeakersStreaming(
                                    bookId = bid,
                                    speakerNames = curSpeakers,
                                    chapterCount = count,
                                    readChapter = readSingle,
                                    sampleCount = HearBookTts.TARGETED_GENDER_SAMPLE_COUNT,
                                    shouldPause = shouldPauseScan,
                                    readChapterBatch = readBatch,
                                    externalBusy = { deps.isForegroundWaiting },
                                    intraOpThreads = 1,
                                )
                                if (scannedCnt > 0) dirty = true
                            }.onFailure {
                                if (it is CancellationException) throw it
                                pausedOrFailed = true
                            }
                            if (dirty && !deps.characterScanPaused) {
                                runCatching { t.saveBookCharacterCache(bid, cacheFile) }
                                dirty = false
                            }
                        }
                    }
                    if (shouldPauseScan()) pausedOrFailed = true

                    // 阶段 B（邻章预热）：批量读取 ch+1 / ch-1 跑单线程 NER-only，释放 NER 后补齐剩余未定向角色
                    var nextContent = ""
                    if (!pausedOrFailed) {
                        val adjIndices = ArrayList<Int>(2)
                        if (ch + 1 < count && !t.isNerChapterScanned(bid, ch + 1)) adjIndices.add(ch + 1)
                        if (ch - 1 >= 0 && !t.isNerChapterScanned(bid, ch - 1)) adjIndices.add(ch - 1)
                        if (adjIndices.isNotEmpty()) {
                            val adjContents = runCatching { r.readChapterContents(bid, adjIndices, bookScript) }.getOrDefault(emptyMap())
                            nextContent = adjContents[ch + 1].orEmpty()
                            val adjTodo = ArrayList<Pair<Int, String>>(adjIndices.size)
                            for (idx in adjIndices) {
                                if (shouldPauseScan()) {
                                    pausedOrFailed = true
                                    break
                                }
                                val content = adjContents[idx]
                                if (!content.isNullOrBlank()) adjTodo.add(idx to content)
                            }
                            if (!pausedOrFailed && adjTodo.isNotEmpty()) {
                                runCatching {
                                    val n = t.scanChaptersWithModels(
                                        bookId = bid,
                                        chapters = adjTodo,
                                        shouldPause = shouldPauseScan,
                                        runGenderPass = false,
                                        externalBusy = { deps.isForegroundWaiting },
                                        intraOpThreads = 1,
                                    )
                                    if (n > 0) dirty = true
                                }.onFailure {
                                    if (it is CancellationException) throw it
                                    pausedOrFailed = true
                                }
                            }
                        }
                    }
                    if (shouldPauseScan()) pausedOrFailed = true

                    val rawSpeakers = if (!pausedOrFailed) t.untargetedConfirmedSpeakers(bid, limit = 15) else emptyList()
                    val todoSpeakers = if (rawSpeakers.size > 1) {
                        rawSpeakers.sortedWith(
                            compareBy<String> { t.hasResolvedCharacterGender(bid, it) }
                                .thenByDescending { name ->
                                    when {
                                        curContent.isNotEmpty() && name in curContent -> 2
                                        nextContent.isNotEmpty() && name in nextContent -> 1
                                        else -> 0
                                    }
                                }
                        )
                    } else rawSpeakers
                    if (todoSpeakers.isNotEmpty()) {
                        runCatching {
                            val scannedCnt = t.targetedScanSpeakersStreaming(
                                bookId = bid,
                                speakerNames = todoSpeakers,
                                chapterCount = count,
                                readChapter = readSingle,
                                sampleCount = HearBookTts.TARGETED_GENDER_SAMPLE_COUNT,
                                shouldPause = shouldPauseScan,
                                readChapterBatch = readBatch,
                                externalBusy = { deps.isForegroundWaiting },
                                intraOpThreads = 1,
                            )
                            if (scannedCnt > 0) dirty = true
                        }.onFailure {
                            if (it is CancellationException) throw it
                            pausedOrFailed = true
                        }
                    }
                    if (dirty && !deps.characterScanPaused) {
                        runCatching { t.saveBookCharacterCache(bid, cacheFile) }
                    }
                } else {
                    // 纯规则兜底模式极快，使用批量读正文轻量滑窗预热
                    val indices = LinkedHashSet<Int>(42)
                    for (idx in 0 until minOf(count, 10)) indices.add(idx)
                    for (idx in (ch - 15).coerceAtLeast(0)..minOf(ch + 15, count - 1)) indices.add(idx)
                    val bookScript = runCatching { r.bookScript(bid) }.getOrDefault(ScriptConverter.ORIG)
                    val contentMap = runCatching { r.readChapterContents(bid, indices.toList(), bookScript) }.getOrDefault(emptyMap())
                    val warmupChapters = ArrayList<Pair<String, String>>(indices.size)
                    for (idx in indices) {
                        if (deps.characterScanPaused || deps.bookId != bid || !deps.hearOn) {
                            pausedOrFailed = true
                            break
                        }
                        val content = if (idx == ch) curContent else contentMap[idx]
                        if (!content.isNullOrBlank()) warmupChapters.add("$bid#$idx" to content)
                    }
                    if (!pausedOrFailed) {
                        runCatching {
                            t.warmupBookCharacters(bid, warmupChapters)
                            t.saveBookCharacterCache(bid, cacheFile)
                            val chars = t.listBookCharacters(bid)
                            val femCnt = chars.count { it.gender == CharacterGender.FEMALE }
                            val manCnt = chars.count { it.gender == CharacterGender.MALE }
                            val unkCnt = chars.count { it.gender == CharacterGender.UNKNOWN }
                            val manualCnt = chars.count { it.isManual }
                            HearBookLog.info("角色", "滑窗预热完成（规则）：共 ${chars.size} 人（女 $femCnt / 男 $manCnt / 待确认 $unkCnt / 手动 $manualCnt）")
                        }.onFailure {
                            if (it is CancellationException) throw it
                            pausedOrFailed = true
                        }
                    }
                }
            } finally {
                if (pausedOrFailed || shouldPauseScan()) {
                    lastFailedScanAt[bid] = SystemClock.elapsedRealtime()
                } else {
                    lastFailedScanAt.remove(bid)
                }
                activeScanJob = null
                activeScanBookId = ""
                activeBookScans.remove(bid)
            }
        }
        activeScanJob = job
    }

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

    /** 清缓存/删模型前调用：作废音频任务并等待在途后台角色扫描退出，避免删完又被写回或边删边推理 */
    suspend fun quiesce() {
        taskQueue.invalidateAndAwait()
        val scanJob = activeScanJob
        if (scanJob != null && scanJob.isActive) {
            val done = kotlinx.coroutines.withTimeoutOrNull(3_000L) { scanJob.join(); true } ?: false
            if (!done) {
                scanJob.cancel()
                kotlinx.coroutines.withTimeoutOrNull(1_000L) { scanJob.join() }
            }
        }
    }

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
        HearBookLog.info("批量", "加入队列 ${list.size} 章")
        deps.reportStatus("已加入批量队列：${list.size} 章（完成的会自动跳过）")
    }

    fun prefetchFrom(chapter: Int) {
        if (!deps.hearOn) return
        val count = deps.chapterCount
        if (count <= 0) return
        if (deps.sig.isEmpty()) return
        val end = minOf(chapter + PREFETCH_AHEAD, count - 1)
        for (i in (chapter + 1)..end) {
            if (_ready.value.contains(i)) continue
            request(i, AudioTaskManager.Prio.NORMAL)
        }
    }

    fun enforcePoolLater(chapter: Int) {
        val r = deps.repo ?: return
        val bid = deps.bookId
        val now = SystemClock.elapsedRealtime()
        if (now - lastPoolAt < 30_000L) return
        lastPoolAt = now
        scope.launch {
            val protectCur = deps.curCh.takeIf { it >= 0 } ?: chapter
            val curBucket = if (deps.sig.isNotEmpty()) HearBookRepository.bucketFor(deps.sig) else ""
            runCatching {
                r.enforcePool(
                    bookId = bid,
                    protectFrom = protectCur,
                    protectTo = chapter + PREFETCH_AHEAD,
                    maxChapters = Int.MAX_VALUE,
                    protectBucket = curBucket,
                )
            }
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
            if (bid.isNotEmpty()) File(deps.repo?.bookDir(bid), ".jump_tmp").deleteRecursively()
        }
        playback.update { it.copy(generated = 0, readyGroups = playback.base, phase = HearBookSession.PlaybackPhase.Paused) }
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
            playback.update { it.copy(phase = HearBookSession.PlaybackPhase.Playing) }
            deps.reportStatus("正在播放")
        } else if (playback.waitingNext && !tag.startsWith("T")) {
            playback.waitingNext = false
            deps.player?.seekToGroup(playback.loaded - 1)
            deps.player?.play()
            deps.ensurePlaybackService()
            playback.update { it.copy(phase = HearBookSession.PlaybackPhase.Playing) }
        } else {
            playback.update { st ->
                if (st.phase == HearBookSession.PlaybackPhase.Preparing) {
                    st.copy(phase = if (st.playing) HearBookSession.PlaybackPhase.Playing else HearBookSession.PlaybackPhase.Paused)
                } else st
            }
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
                // 通知栏点「关闭」后（stopAll）播放器里当前章条目已被清空，此时点续播会命中已完整快路径；
                // 若只调 markReady 直接返回，onGroupReady 永远不会触发、pendingSeek 永久挂起无声！
                // 这里把磁盘上已就绪的组补回播放器并消费 pendingSeek，零重新合成直接出声。
                if (ch == deps.curCh) {
                    val curStart = (playback.base + playback.loaded).coerceIn(0, total)
                    for (i in curStart until total) {
                        if (taskQueue.generation() != myGen) return
                        val f = r.resolvedGroupFile(bid, ch, i, bucket)
                        if (AudioCodec.isReadable(f)) {
                            val dur = saved[i].durMs.takeIf { it > 0 } ?: AudioCodec.durationMsOf(f)
                            onGroupReady(ch, i, f, dur, myGen, bid, mySig)
                        }
                    }
                    val wantLeft = playback.pendingSeek
                    if (wantLeft != null && wantLeft.first in playback.base until playback.ready) {
                        playback.pendingSeek = null
                        deps.player?.seekInGroup(wantLeft.first - playback.base, wantLeft.second.toLong())
                        deps.player?.play()
                        deps.ensurePlaybackService()
                        playback.update { it.copy(phase = HearBookSession.PlaybackPhase.Playing) }
                        deps.reportStatus("正在播放")
                    }
                }
                markReady(ch, myGen, bid, mySig)
                return
            }

            playback.publishTask(ch, saved?.count { it.durMs > 0 } ?: 0, total, HearBookSession.TaskState.RUNNING)
            launchBackgroundCharacterScanIfNeeded(t, r, bid, ch, chapter.content)
            val metas = mutableListOf<GroupMeta>()
            var haveAudio = 0
            val chapterT0 = SystemClock.elapsedRealtime()
            for (i in ranges.indices) {
                if (taskQueue.shouldAbort(myGen, ch, i)) {
                    HearBookLog.warn(
                        "合成",
                        "第${ch + 1}章 中断于第 ${i + 1}/$total 段，已完成 $haveAudio 段"
                    )
                    if (taskQueue.generation() == myGen && metas.isNotEmpty()) {
                        r.writeGroups(bid, ch, metas, bucket)
                    }
                    flushDirtyCharacterCache(t, r, bid)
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
                val resolved = r.resolvedGroupFile(bid, ch, i, bucket)
                val targetFile = r.groupFile(bid, ch, i, bucket)
                val chars = range.sumOf { sentences.getOrNull(it)?.length ?: 0 }
                val exists = AudioCodec.isReadable(resolved)

                // 跳段：用户从第 startFrom 段开始听，前面的段不推流到播放器；保留元信息占位对齐
                if (i < startFrom) {
                    val skipDur = if (exists) (saved?.getOrNull(i)?.durMs?.takeIf { it > 0 } ?: AudioCodec.durationMsOf(resolved)) else 0
                    metas.add(GroupMeta(i, range.first, range.last, chars, skipDur))
                    if (skipDur > 0) haveAudio++
                    continue
                }

                // 跳转目标：只要从指定句起跳（含未缓存组与缺句起点的已缓存组），
                // 先按整章上下文与角色性别表完成男女识别，再切成极速首包 L + 流式小尾包 T0/T1…，
                // 既保持直出 WAV 零转码延迟，又杜绝跳播丢整书角色表或硬切劈断引号。
                val jt = playback.jumpTargetSentence
                if (i == startFrom && jt != null && jt.first == bid && jt.second == ch && jt.third in range) {
                    playback.jumpTargetSentence = null
                    val startSent = jt.third
                    val jumpSentences = (startSent..range.last).map { sentences.getOrNull(it).orEmpty() }
                    val chKey = "$bid#$ch"
                    t.prepareChapterScript(chKey, sentences, rawChapterText = chapter.content)
                    val parsedPieces = t.parseGroupPieces(
                        groupSentences = jumpSentences,
                        chapterKey = chKey,
                        groupStartSentenceIndex = startSent,
                    )
                    val batches = packJumpPieceBatches(parsedPieces)
                    if (batches.isNotEmpty()) {
                        val leadBatch = batches.first()
                        val tailBatches = if (batches.size > 1) batches.subList(1, batches.size) else emptyList()
                        val tmpDir = File(r.bookDir(bid), ".jump_tmp").apply {
                            mkdirs()
                            // 只清理非本代次的旧临时切片，避免删除仍在被播放器释出的文件句柄
                            listFiles()?.forEach { old ->
                                if (!old.name.contains("_g${myGen}_")) runCatching { old.deleteRecursively() }
                            }
                        }
                        val leadOut = File(tmpDir, "${ch}_${i}_g${myGen}_L.wav")
                        val sentLens = IntArray(jumpSentences.size)
                        for (batch in batches) {
                            for (p in batch) {
                                if (p.sentenceIndex in sentLens.indices) {
                                    sentLens[p.sentenceIndex] += p.text.length
                                }
                            }
                        }
                        val relOffsets = IntArray(jumpSentences.size + 1)
                        for (k in sentLens.indices) {
                            relOffsets[k + 1] = relOffsets[k] + sentLens[k]
                        }
                        if (tailBatches.isNotEmpty()) deps.player?.setJumpGroupPending(i)
                        if (!t.isReady && !t.ensure()) {
                            deps.player?.clearJumpGroupPending(i)
                            return
                        }
                        try {
                            val durL = t.synthesizePreparsedPieces(leadBatch, leadOut, chapterKey = chKey)
                            if (taskQueue.generation() != myGen) {
                                runCatching { leadOut.delete() }
                                return
                            }
                            val leadLen = leadBatch.sumOf { it.text.length }
                            val slices = linkedMapOf(
                                "L" to PlaybackController.JumpPart(0, leadLen, durL)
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

                            var charCursor = leadLen
                            for ((tIdx, tailBatch) in tailBatches.withIndex()) {
                                if (taskQueue.shouldAbort(myGen, ch, i)) break
                                val tag = "T$tIdx"
                                val tailOut = File(tmpDir, "${ch}_${i}_g${myGen}_${tag}.wav")
                                val durT = t.synthesizePreparsedPieces(tailBatch, tailOut, chapterKey = chKey)
                                if (taskQueue.generation() != myGen) {
                                    runCatching { tailOut.delete() }
                                    return
                                }
                                if (tIdx == tailBatches.lastIndex) {
                                    deps.player?.clearJumpGroupPending(i)
                                }
                                val tailLen = tailBatch.sumOf { it.text.length }
                                slices[tag] = PlaybackController.JumpPart(charCursor, tailLen, durT)
                                charCursor += tailLen
                                playback.jumpSlice = playback.jumpSlice?.copy(slices = slices.toMap())
                                onGroupReady(ch, i, tailOut, durT, myGen, bid, mySig, tag = tag, advanceLoaded = false)
                            }
                        } finally {
                            deps.player?.clearJumpGroupPending(i)
                        }
                        val savedDur = if (exists) (saved?.getOrNull(i)?.durMs ?: 0) else 0
                        metas.add(GroupMeta(i, range.first, range.last, chars, savedDur))
                        continue
                    }
                }

                val t0 = SystemClock.elapsedRealtime()
                val text = if (!exists) TxtParser.joinForSpeech(sentences, range) else ""
                val durMs: Int = if (exists) {
                    if (ch == deps.curCh) {
                        HearBookLog.info("合成", "第${ch + 1}章 片段 ${i + 1}/$total 命中磁盘缓存（未重合成）")
                    }
                    saved?.getOrNull(i)?.durMs?.takeIf { it > 0 }
                        ?: AudioCodec.durationMsOf(resolved).also {
                            if (it <= 0) HearBookLog.warn("合成", "第${ch + 1}章 第${i + 1}段 音频头异常，已按缺失处理")
                        }
                } else if (text.isBlank()) {
                    val sil = File(targetFile.parentFile, "${targetFile.nameWithoutExtension}.wav")
                    WavUtils.writeSilence(sil, t.sampleRate, 250)
                    250
                } else {
                    if (!t.isReady && !t.ensure()) return
                    HearBookLog.info("合成", "第${ch + 1}章 片段 ${i + 1}/$total（${chars}字）开始…")
                    val needFastPreview = ch == deps.curCh &&
                        (playback.pendingSeek?.first == i || i <= playback.base + 1) &&
                        !exists
                    val previewFile = if (needFastPreview) {
                        File(File(r.bookDir(bid), ".jump_tmp"), "${ch}_${i}_P.wav")
                    } else null
                    val chKey = "$bid#$ch"
                    t.prepareChapterScript(chKey, sentences, rawChapterText = chapter.content)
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
                        chapterKey = chKey,
                        groupStartSentenceIndex = range.first,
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
                    HearBookLog.info(
                        "合成",
                        "第${ch + 1}章 片段 ${i + 1}/$total（${chars}字）" +
                            "${SystemClock.elapsedRealtime() - t0}ms"
                    )
                }

                metas.add(GroupMeta(i, range.first, range.last, chars, durMs))
                if (metas.size % 15 == 0) r.writeGroups(bid, ch, metas, bucket)
                if (durMs > 0) haveAudio++
                if (taskQueue.generation() == myGen) {
                    playback.publishTask(ch, haveAudio, total, HearBookSession.TaskState.RUNNING)
                    onGroupReady(ch, i, file, durMs, myGen, bid, mySig)
                    if (ch == deps.curCh) {
                        playback.generated = haveAudio
                        playback.update { it.copy(generated = haveAudio) }
                    }
                }
            }

            // 章末兜底落盘（配合循环里每 15 组的增量写）+ 同步落盘本章新发现的说话人计数并按需补扫定向性别
            r.writeGroups(bid, ch, metas, bucket)
            flushDirtyCharacterCache(t, r, bid)
            if (taskQueue.generation() == myGen && deps.bookId == bid) {
                launchBackgroundCharacterScanIfNeeded(t, r, bid, ch, chapter.content)
            }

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
                playback.publishTask(ch, haveAudio, total, HearBookSession.TaskState.QUEUED)
                if (ch == deps.curCh) playback.update { it.copy(phase = if (it.playing) HearBookSession.PlaybackPhase.Playing else HearBookSession.PlaybackPhase.Paused) }
            }
            HearBookLog.info(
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
                        if (it.phase == HearBookSession.PlaybackPhase.Preparing ||
                            it.phase == HearBookSession.PlaybackPhase.WaitingAudio
                        ) it.copy(phase = if (it.playing) HearBookSession.PlaybackPhase.Playing else HearBookSession.PlaybackPhase.Paused)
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
            if (ch == deps.curCh) playback.update { it.copy(phase = if (it.playing) HearBookSession.PlaybackPhase.Playing else HearBookSession.PlaybackPhase.Paused) }
            playback.publishTaskError(ch, e.message ?: "合成失败")
            HearBookLog.error("合成", "第 ${ch + 1} 章失败：${e.message}")
            deps.reportStatus("第 ${ch + 1} 章合成失败：${e.message}")
        } finally {
            taskQueue.endRun()
        }
    }
}
