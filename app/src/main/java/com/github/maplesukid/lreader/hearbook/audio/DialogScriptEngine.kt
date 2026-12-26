package com.github.maplesukid.lreader.hearbook.audio

import com.github.maplesukid.lreader.core.data.HearBookLog
import com.github.maplesukid.lreader.core.data.TxtParser
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.DialogRole
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.ScriptPiece
import com.github.maplesukid.tts.local.OnnxDialogClassifier
import java.io.File
import java.util.Locale

/**
 * 端侧 Speaker v5.4 多句联合窗口预测器接口（供 [OnnxDialogClassifier] 或单测 Mock 实现）。
 */
internal interface DialogWindowPredictor {
    fun predictWindow(window: SpeakerV5WindowEncoder.EncodedWindow): OnnxDialogClassifier.WindowOutput?
}

/**
 * 剧本角色解析策略接口：
 * - [RuleDialogScriptEngine]：无状态内置规则引擎（兜底结构切段与离线规则）；
 * - [BookRuleDialogScriptEngine]：未下载模型包时默认使用，复用整书 [BookCharacterGenderStore]；
 * - [SpeakerV5DialogScriptEngine]：下载模型包后自动切换，采用 Speaker v5.4 动态多句滑窗联合 Span + Coref 聚类。
 */
internal interface DialogScriptEngine {
    /** 整章加载时的预处理钩子（构建整章完整引号索引与动态窗口，0 次 ONNX 推理） */
    fun prepareChapter(chapterKey: String, allSentences: List<String>, rawChapterText: String = "") {}

    /** 是否需要对整本书做一次性跨章角色表预热 */
    fun needsBookWarmup(bookId: String): Boolean = false

    /** 一次性预热整书角色性别表（按章去重，不重复计票） */
    fun warmupBook(bookId: String, chapters: List<Pair<String, String>>) {}

    /** 从磁盘加载整书角色性别表缓存，命中且已预热返回 true */
    fun loadBookCharacterCache(bookId: String, file: File, expectedModelPackId: String = ""): Boolean = false

    /** 将整书角色性别表落盘 */
    fun saveBookCharacterCache(bookId: String, file: File) {}

    /** 角色性别表被用户手动修改或后台扫描更新后，失效该书内存中的角色解析缓存（不动磁盘旧音频） */
    fun invalidateBookCache(bookId: String) {}

    fun parseGroup(
        chapterKey: String,
        cleanedSentences: List<String>,
        maxSegChars: Int,
        multiRoleEnabled: Boolean,
        dualGender: Boolean,
        splitFn: (String, Int) -> List<String>,
    ): List<ScriptPiece>
}

/**
 * 默认无状态规则策略（同时作为结构化引号切段器被其他策略复用）。
 */
internal object RuleDialogScriptEngine : DialogScriptEngine {
    override fun parseGroup(
        chapterKey: String,
        cleanedSentences: List<String>,
        maxSegChars: Int,
        multiRoleEnabled: Boolean,
        dualGender: Boolean,
        splitFn: (String, Int) -> List<String>,
    ): List<ScriptPiece> = DialogScriptParser.parseGroup(
        cleanedSentences = cleanedSentences,
        maxSegChars = maxSegChars,
        multiRoleEnabled = multiRoleEnabled,
        dualGender = dualGender,
        splitFn = splitFn,
    )
}

/**
 * 接入整书角色性别表的规则策略（未下载 ONNX 模型包时使用）：
 * 复用同一份 [BookCharacterGenderStore]，让自动提取与用户手动更正的角色性别在纯规则模式下同样生效。
 */
internal class BookRuleDialogScriptEngine(
    private val bookGenderStore: BookCharacterGenderStore,
    private val logDecisions: Boolean = true,
) : DialogScriptEngine {
    private fun bookIdFromChapterKey(chapterKey: String): String =
        chapterKey.substringBefore('#').ifEmpty { chapterKey }

    override fun needsBookWarmup(bookId: String): Boolean =
        bookGenderStore.needsWarmup(bookId)

    override fun warmupBook(bookId: String, chapters: List<Pair<String, String>>) {
        if (bookId.isBlank()) return
        for ((chKey, rawText) in chapters) {
            if (rawText.isNotBlank()) {
                bookGenderStore.ingestChapter(bookId, chKey, rawText)
            }
        }
        bookGenderStore.markWarmedUp(bookId)
    }

    override fun loadBookCharacterCache(bookId: String, file: File, expectedModelPackId: String): Boolean =
        bookGenderStore.loadFromFile(bookId, file, expectedModelPackId)

    override fun saveBookCharacterCache(bookId: String, file: File) {
        bookGenderStore.saveToFile(bookId, file)
    }

    override fun prepareChapter(chapterKey: String, allSentences: List<String>, rawChapterText: String) {
        val bookId = bookIdFromChapterKey(chapterKey)
        val sourceText = if (rawChapterText.isNotBlank()) rawChapterText else allSentences.joinToString("")
        if (bookId.isNotEmpty() && sourceText.isNotBlank()) {
            bookGenderStore.ingestChapter(bookId, chapterKey, sourceText)
        }
    }

    override fun parseGroup(
        chapterKey: String,
        cleanedSentences: List<String>,
        maxSegChars: Int,
        multiRoleEnabled: Boolean,
        dualGender: Boolean,
        splitFn: (String, Int) -> List<String>,
    ): List<ScriptPiece> {
        val bookId = bookIdFromChapterKey(chapterKey)
        val roles = if (multiRoleEnabled && bookId.isNotEmpty()) {
            bookGenderStore.resolvedRolesMap(bookId)
        } else {
            emptyMap()
        }
        val pieces = DialogScriptParser.parseGroup(
            cleanedSentences = cleanedSentences,
            maxSegChars = maxSegChars,
            multiRoleEnabled = multiRoleEnabled,
            dualGender = dualGender,
            splitFn = splitFn,
            bookCharacterRoles = roles,
        )
        if (multiRoleEnabled && logDecisions) {
            val chTag = if ('#' in chapterKey) "#${chapterKey.substringAfter('#')}" else chapterKey
            for (p in pieces) {
                if (p.role != DialogRole.NARRATION) {
                    val snippet = p.text.trim().take(16)
                    runCatching {
                        HearBookLog.info("对白", "规则 $chTag「$snippet」=> ${p.role}")
                    }
                }
            }
        }
        return pieces
    }
}

/**
 * Speaker v5.4 B-Lite 100M 多句联合 Span + Coref 剧本引擎：
 * - [prepareChapter] 仅做文本清洗、引号抽取与动态 `<=512` 滑窗规划（0 次 ONNX 推理，不阻塞首包）；
 * - [parseGroup] 命中某槽位时，按需懒推理覆盖该槽位的最小前缀窗口（首组仅推第 0 窗），复跑直接命中缓存；
 * - [invalidateBookCache] 仅重置纯 CPU 聚类解码会话并保留已算好的原始模型输出（`WindowOutput`），
 *   用户手动改性别或后台定向扫描落盘后下一组 `<1ms` 即刻生效，杜绝重复 ONNX 推理与说话人计数重复累加；
 * - 聚类解码严格走 [SpeakerV5ClusterDecoder]（默认 `STRICT_93` 听书安全档：Fix-1..5 + `compMargin`），
 *   配合 [SfxQuoteFilter] 拦截纯标点/拟声引语，仅将高置信度显式非代词实名写入 [BookCharacterGenderStore]。
 */
internal class SpeakerV5DialogScriptEngine(
    private val tokenizer: WordPieceTokenizer,
    private val predictor: DialogWindowPredictor,
    private val bookGenderStore: BookCharacterGenderStore = BookCharacterGenderStore(),
    private val fallback: DialogScriptEngine = RuleDialogScriptEngine,
    @Volatile
    private var config: SpeakerV5ClusterDecoder.Config = SpeakerV5ClusterDecoder.Config.STRICT_93,
    private val engineTag: String = "SpeakerV5.4",
) : DialogScriptEngine {

    companion object {
        private const val MAX_CACHED_CHAPTERS = 4
        private const val MAX_FALLBACK_CACHE = 128
        private val NON_WORD_REGEX = Regex("[^\\u4e00-\\u9fffA-Za-z0-9]+")

        private fun normalizeMatchKey(text: String): String =
            NON_WORD_REGEX.replace(text, "")
    }

    private class QuoteSlotEntry(
        val qIdx: Int,
        val ownerWindowIndex: Int,
        val matchKey: String,
        val strippedMatchKey: String,
        val inner: String,
    )

    private class ChapterSession(
        val bookId: String,
        val cleanText: String,
        val quotes: List<SpeakerV5WindowEncoder.QuoteSpan>,
        val windows: List<SpeakerV5WindowEncoder.EncodedWindow>,
        val slots: List<QuoteSlotEntry>,
        val quoteTexts: Map<Int, String>,
        val sfxFlagsByWindow: Array<BooleanArray>,
        val cachedOutputs: Array<OnnxDialogClassifier.WindowOutput?> = arrayOfNulls(windows.size),
        val windowAttempted: BooleanArray = BooleanArray(windows.size),
        val recordedQuotes: BooleanArray = BooleanArray(quotes.size),
        var decoder: SpeakerV5ClusterDecoder.IncrementalSession,
        var nextWindowIndex: Int = 0,
    )

    private val lock = Any()
    private val chapterCache = object : LinkedHashMap<String, ChapterSession>(MAX_CACHED_CHAPTERS + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ChapterSession>?): Boolean =
            size > MAX_CACHED_CHAPTERS
    }
    private val fallbackGroupCache = object : LinkedHashMap<String, List<DialogRole?>>(MAX_FALLBACK_CACHE + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<DialogRole?>>?): Boolean =
            size > MAX_FALLBACK_CACHE
    }

    private fun bookIdFromChapterKey(chapterKey: String): String =
        chapterKey.substringBefore('#').ifEmpty { chapterKey }

    private fun shortChTag(chapterKey: String): String =
        if ('#' in chapterKey) "#${chapterKey.substringAfter('#')}" else chapterKey

    private fun createDecoderSession(
        bookId: String,
        cleanText: String,
        quoteTexts: Map<Int, String>,
        recordedQuotes: BooleanArray?,
        mergeCrossWindowPerWindow: Boolean,
    ): SpeakerV5ClusterDecoder.IncrementalSession = SpeakerV5ClusterDecoder.IncrementalSession(
        quoteTexts = quoteTexts,
        sourceText = cleanText,
        resolver = SpeakerV5ClusterDecoder.BookStoreSpanResolver(bookGenderStore, bookId),
        config = config,
        mergeCrossWindowPerWindow = mergeCrossWindowPerWindow,
        onAcceptedExplicit = { qIdx, resolved, absStart, _ ->
            if (bookId.isNotEmpty() && resolved.isConcrete && !resolved.isPronoun && !resolved.isGeneric) {
                val alreadyRecorded = recordedQuotes != null && qIdx in recordedQuotes.indices && recordedQuotes[qIdx]
                if (!alreadyRecorded) {
                    if (recordedQuotes != null && qIdx in recordedQuotes.indices) {
                        recordedQuotes[qIdx] = true
                    }
                    bookGenderStore.recordOnnxSpeaker(
                        bookId = bookId,
                        rawSpan = resolved.span,
                        contextText = cleanText,
                        spanCharStart = absStart,
                    )
                }
            }
        },
    )

    override fun needsBookWarmup(bookId: String): Boolean =
        bookGenderStore.needsWarmup(bookId)

    override fun warmupBook(bookId: String, chapters: List<Pair<String, String>>) {
        if (bookId.isBlank()) return
        for ((chKey, rawText) in chapters) {
            if (rawText.isNotBlank()) {
                bookGenderStore.ingestChapter(bookId, chKey, rawText)
            }
        }
        bookGenderStore.markWarmedUp(bookId)
    }

    override fun loadBookCharacterCache(bookId: String, file: File, expectedModelPackId: String): Boolean =
        bookGenderStore.loadFromFile(bookId, file, expectedModelPackId)

    override fun saveBookCharacterCache(bookId: String, file: File) {
        bookGenderStore.saveToFile(bookId, file)
    }

    /**
     * 角色性别表更新时，仅重置纯 CPU 聚类解码会话并保留已缓存的原始 `WindowOutput`：
     * - 后续 `parseGroup` 在 `<1ms` 内按最新角色表重算簇与音色，无需重跑 ONNX 推理；
     * - 保留 `recordedQuotes` 去重标记，防止重解时重复抬高 `speakerCount`。
     */
    override fun invalidateBookCache(bookId: String) {
        if (bookId.isBlank()) return
        val affected = synchronized(lock) {
            fallbackGroupCache.clear()
            chapterCache.values.filter { it.bookId == bookId }
        }
        for (session in affected) {
            synchronized(session) {
                session.decoder = createDecoderSession(
                    bookId = session.bookId,
                    cleanText = session.cleanText,
                    quoteTexts = session.quoteTexts,
                    recordedQuotes = session.recordedQuotes,
                    mergeCrossWindowPerWindow = true,
                )
                session.nextWindowIndex = 0
            }
        }
    }

    /**
     * 运行期热切换解码档位：仅重置纯 CPU 聚类解码会话并复用已缓存的原始 `WindowOutput`，
     * 下一组合成在 `<1ms` 内按新档位生效，无需重跑 ONNX 推理。
     */
    internal fun updateConfig(newConfig: SpeakerV5ClusterDecoder.Config): Boolean {
        if (newConfig == config) return false
        config = newConfig
        val allSessions = synchronized(lock) {
            fallbackGroupCache.clear()
            chapterCache.values.toList()
        }
        for (session in allSessions) {
            synchronized(session) {
                session.decoder = createDecoderSession(
                    bookId = session.bookId,
                    cleanText = session.cleanText,
                    quoteTexts = session.quoteTexts,
                    recordedQuotes = session.recordedQuotes,
                    mergeCrossWindowPerWindow = true,
                )
                session.nextWindowIndex = 0
            }
        }
        return true
    }

    internal fun decodedWindowCount(chapterKey: String): Int {
        val session = synchronized(lock) { chapterCache[chapterKey] } ?: return 0
        return synchronized(session) { session.nextWindowIndex }
    }

    internal fun totalWindowCount(chapterKey: String): Int =
        synchronized(lock) { chapterCache[chapterKey]?.windows?.size ?: 0 }

    override fun prepareChapter(chapterKey: String, allSentences: List<String>, rawChapterText: String) {
        val sourceText = if (rawChapterText.isNotBlank()) rawChapterText else allSentences.joinToString("\n")
        val cleanText = WordPieceTokenizer.normalizeQuotes(WordPieceTokenizer.sanitize(sourceText))
        synchronized(lock) {
            val existing = chapterCache[chapterKey]
            if (existing != null && existing.cleanText == cleanText) return
        }
        val bookId = bookIdFromChapterKey(chapterKey)
        if (bookId.isNotEmpty() && cleanText.isNotBlank()) {
            bookGenderStore.ingestChapter(bookId, chapterKey, cleanText)
        }

        val quotes = SpeakerV5WindowEncoder.extractQuotes(cleanText)
        val windows = SpeakerV5WindowEncoder.packWindows(cleanText, quotes, tokenizer)
        val ownerWindow = IntArray(quotes.size)
        for (w in windows) {
            val firstNew = if (w.windowIndex == 0) 0 else w.actualOverlap
            for (k in firstNew until w.k) {
                val qi = w.quoteQIdx[k]
                if (qi in ownerWindow.indices) ownerWindow[qi] = w.windowIndex
            }
        }

        val quoteTexts = LinkedHashMap<Int, String>(quotes.size)
        val slots = ArrayList<QuoteSlotEntry>(quotes.size)
        for (q in quotes) {
            quoteTexts[q.qIdx] = q.quoteText
            val rawKey = normalizeMatchKey(q.quoteText)
            val strippedKey = normalizeMatchKey(TxtParser.stripBrackets(q.quoteText))
            slots.add(
                QuoteSlotEntry(
                    qIdx = q.qIdx,
                    ownerWindowIndex = ownerWindow[q.qIdx],
                    matchKey = rawKey,
                    strippedMatchKey = if (strippedKey != rawKey) strippedKey else "",
                    inner = q.quoteText,
                )
            )
        }

        val sfxFlagsByWindow = Array(windows.size) { wi ->
            computeWindowSfxFlags(cleanText, quotes, windows[wi])
        }
        val recordedQuotes = BooleanArray(quotes.size)
        val decoder = createDecoderSession(
            bookId = bookId,
            cleanText = cleanText,
            quoteTexts = quoteTexts,
            recordedQuotes = recordedQuotes,
            mergeCrossWindowPerWindow = true,
        )

        synchronized(lock) {
            chapterCache[chapterKey] = ChapterSession(
                bookId = bookId,
                cleanText = cleanText,
                quotes = quotes,
                windows = windows,
                slots = slots,
                quoteTexts = quoteTexts,
                sfxFlagsByWindow = sfxFlagsByWindow,
                recordedQuotes = recordedQuotes,
                decoder = decoder,
            )
        }
        runCatching {
            HearBookLog.info("对白", "$engineTag 章节索引 $chapterKey：完整引号 ${quotes.size} 句，动态窗 ${windows.size} 个（按需懒推理）")
        }
    }

    private fun computeWindowSfxFlags(
        cleanText: String,
        quotes: List<SpeakerV5WindowEncoder.QuoteSpan>,
        window: SpeakerV5WindowEncoder.EncodedWindow,
    ): BooleanArray = BooleanArray(window.k) { k ->
        val q = quotes[window.quoteQIdx[k]]
        val r = SfxQuoteFilter.CONTEXT_WINDOW_CHARS
        val prevStart = (q.charStart - r).coerceAtLeast(0)
        val prevEnd = (q.charStart + 1).coerceAtMost(cleanText.length)
        val nextStart = (q.charEnd - 1).coerceAtLeast(0)
        val nextEnd = (q.charEnd + r).coerceAtMost(cleanText.length)
        val prevCtx = if (prevStart < prevEnd) cleanText.substring(prevStart, prevEnd) else ""
        val nextCtx = if (nextStart < nextEnd) cleanText.substring(nextStart, nextEnd) else ""
        SfxQuoteFilter.classifySfxOrPunctReason(prevCtx, q.quoteText, nextCtx) != null
    }

    private fun ensureDecodedThrough(chapterKey: String, session: ChapterSession, targetWinIdx: Int) {
        synchronized(session) {
            val cappedTarget = targetWinIdx.coerceAtMost(session.windows.lastIndex)
            while (session.nextWindowIndex <= cappedTarget) {
                val wi = session.nextWindowIndex
                val win = session.windows[wi]
                val out: OnnxDialogClassifier.WindowOutput? = if (session.windowAttempted[wi]) {
                    session.cachedOutputs[wi]
                } else {
                    session.windowAttempted[wi] = true
                    predictor.predictWindow(win).also { computed ->
                        session.cachedOutputs[wi] = computed
                        if (computed == null) {
                            runCatching {
                                HearBookLog.warn("对白", "$engineTag ${shortChTag(chapterKey)} 窗口 #$wi (K=${win.k}, S=${win.seqLen}) 推理返回空，回退规则")
                            }
                        }
                    }
                }
                if (out != null) {
                    session.decoder.consumeEncodedWindow(win, out, session.sfxFlagsByWindow[wi])
                }
                session.nextWindowIndex = wi + 1
            }
        }
    }

    /**
     * 严格分层引号匹配，杜绝短对白（如“好”“嗯”“走吧”）子串误命中长引号：
     * 1. 精确匹配（含跳过括号后的键）绝对优先，先在 `[cursor, size)` 顺序查找，再回绕 `[0, cursor)`；
     * 2. 完整包含匹配（切片含整句引号且 `qKey.length >= 2`）；
     * 3. 片段子串匹配仅允许长引号切段碎片（缺开/闭引号）或长度 `>= 6` 的较长片段。
     */
    private fun findMatchingSlotIndex(
        slots: List<QuoteSlotEntry>,
        cursor: Int,
        fragKey: String,
        isSplitFragment: Boolean,
    ): Pair<Int, Boolean> {
        fun slotMatches(slot: QuoteSlotEntry, predicate: (String) -> Boolean): Boolean {
            if (slot.matchKey.isNotEmpty() && predicate(slot.matchKey)) return true
            if (slot.strippedMatchKey.isNotEmpty() && predicate(slot.strippedMatchKey)) return true
            return false
        }
        fun search(predicate: (String) -> Boolean): Int {
            for (i in cursor until slots.size) {
                if (slotMatches(slots[i], predicate)) return i
            }
            for (i in 0 until cursor) {
                if (slotMatches(slots[i], predicate)) return i
            }
            return -1
        }
        val exact = search { qKey -> qKey == fragKey }
        if (exact >= 0) return exact to true
        val containsFull = search { qKey -> qKey.length >= 2 && fragKey.contains(qKey) }
        if (containsFull >= 0) return containsFull to true
        if (isSplitFragment || fragKey.length >= 6) {
            val minLen = if (isSplitFragment) 2 else 6
            if (fragKey.length >= minLen) {
                val partial = search { qKey -> qKey.length > fragKey.length && qKey.contains(fragKey) }
                if (partial >= 0) return partial to false
            }
        }
        return -1 to false
    }

    override fun parseGroup(
        chapterKey: String,
        cleanedSentences: List<String>,
        maxSegChars: Int,
        multiRoleEnabled: Boolean,
        dualGender: Boolean,
        splitFn: (String, Int) -> List<String>,
    ): List<ScriptPiece> {
        val basePieces = fallback.parseGroup(
            chapterKey = chapterKey,
            cleanedSentences = cleanedSentences,
            maxSegChars = maxSegChars,
            multiRoleEnabled = multiRoleEnabled,
            dualGender = dualGender,
            splitFn = splitFn,
        )
        if (!multiRoleEnabled || basePieces.isEmpty()) return basePieces

        val session = synchronized(lock) { chapterCache[chapterKey] }
        if (session != null && session.slots.isNotEmpty()) {
            val slots = session.slots
            var qCursor = 0
            return basePieces.map { piece ->
                val norm = WordPieceTokenizer.normalizeQuotes(WordPieceTokenizer.sanitize(piece.text)).trim()
                val hasOpen = norm.startsWith('“')
                val hasClose = norm.endsWith('”')
                val looksQuoted = piece.role != DialogRole.NARRATION || hasOpen || hasClose
                if (!looksQuoted) return@map piece

                val fragKey = normalizeMatchKey(norm)
                if (fragKey.isEmpty()) return@map piece

                val isSplitFragment = !(hasOpen && hasClose)
                val (matchedIdx, advanceNext) = findMatchingSlotIndex(
                    slots = slots,
                    cursor = qCursor,
                    fragKey = fragKey,
                    isSplitFragment = isSplitFragment,
                )
                if (matchedIdx >= 0) {
                    if (matchedIdx >= qCursor) {
                        qCursor = if (advanceNext) matchedIdx + 1 else matchedIdx
                    }
                    val slot = slots[matchedIdx]
                    ensureDecodedThrough(chapterKey, session, slot.ownerWindowIndex)
                    val decision = synchronized(session) {
                        if (session.cachedOutputs[slot.ownerWindowIndex] == null) null
                        else session.decoder.decisionFor(slot.qIdx)
                    }
                    if (decision != null) {
                        runCatching {
                            val mStr = if (decision.margin.isFinite()) String.format(Locale.US, "%.2f", decision.margin) else "-inf"
                            val nStr = String.format(Locale.US, "%.2f", decision.narrationProb)
                            HearBookLog.info(
                                "对白",
                                "$engineTag ${shortChTag(chapterKey)} Q${slot.qIdx}「${slot.inner.take(16)}」span=${decision.rawSpan ?: "-"} " +
                                    "m=$mStr narr=$nStr cl=${decision.clusterId ?: "-"} canon=${decision.clusterCanonical ?: "-"} => ${decision.predVoice}",
                            )
                        }
                        return@map piece.copy(role = decision.predVoice)
                    }
                } else if (piece.role != DialogRole.NARRATION) {
                    val snippet = norm.trim('“', '”').take(16)
                    runCatching {
                        HearBookLog.warn("对白", "$engineTag ${shortChTag(chapterKey)} 槽位未命中「$snippet」回退规则=${piece.role}")
                    }
                }
                piece
            }
        }

        // 未调用 prepareChapter 时的单组临时滑窗兜底路径
        val bookId = bookIdFromChapterKey(chapterKey)
        val cleanText = WordPieceTokenizer.normalizeQuotes(
            WordPieceTokenizer.sanitize(cleanedSentences.joinToString("\n"))
        )
        if (cleanText.isBlank()) return basePieces
        if (bookId.isNotEmpty()) {
            bookGenderStore.ingestChapter(bookId, chapterKey, cleanText)
        }
        val cacheKey = "$chapterKey\u001F$cleanText"
        val cachedRoles = synchronized(lock) { fallbackGroupCache[cacheKey] }
        val quotes = SpeakerV5WindowEncoder.extractQuotes(cleanText)
        if (quotes.isEmpty()) return basePieces

        val rolesByQuote: List<DialogRole?> = cachedRoles ?: run {
            val windows = SpeakerV5WindowEncoder.packWindows(cleanText, quotes, tokenizer)
            val quoteTexts = LinkedHashMap<Int, String>(quotes.size).apply {
                for (q in quotes) put(q.qIdx, q.quoteText)
            }
            val tempDecoder = createDecoderSession(
                bookId = bookId,
                cleanText = cleanText,
                quoteTexts = quoteTexts,
                recordedQuotes = null,
                mergeCrossWindowPerWindow = false,
            )
            val failed = BooleanArray(windows.size)
            for (win in windows) {
                val out = predictor.predictWindow(win)
                if (out == null) {
                    failed[win.windowIndex] = true
                } else {
                    val sfxFlags = computeWindowSfxFlags(cleanText, quotes, win)
                    tempDecoder.consumeEncodedWindow(win, out, sfxFlags)
                }
            }
            tempDecoder.finalizeCrossWindowMerges()
            val ownerWin = IntArray(quotes.size)
            for (w in windows) {
                val firstNew = if (w.windowIndex == 0) 0 else w.actualOverlap
                for (k in firstNew until w.k) {
                    val qi = w.quoteQIdx[k]
                    if (qi in ownerWin.indices) ownerWin[qi] = w.windowIndex
                }
            }
            List(quotes.size) { qi ->
                if (failed[ownerWin[qi]]) null else tempDecoder.decisionFor(qi)?.predVoice
            }.also { computed ->
                synchronized(lock) { fallbackGroupCache[cacheKey] = computed }
            }
        }

        val tempSlots = quotes.map { q ->
            val rawKey = normalizeMatchKey(q.quoteText)
            val strippedKey = normalizeMatchKey(TxtParser.stripBrackets(q.quoteText))
            QuoteSlotEntry(
                qIdx = q.qIdx,
                ownerWindowIndex = 0,
                matchKey = rawKey,
                strippedMatchKey = if (strippedKey != rawKey) strippedKey else "",
                inner = q.quoteText,
            )
        }
        var qCursor = 0
        return basePieces.map { piece ->
            val norm = WordPieceTokenizer.normalizeQuotes(WordPieceTokenizer.sanitize(piece.text)).trim()
            val hasOpen = norm.startsWith('“')
            val hasClose = norm.endsWith('”')
            val looksQuoted = piece.role != DialogRole.NARRATION || hasOpen || hasClose
            if (!looksQuoted) return@map piece
            val fragKey = normalizeMatchKey(norm)
            if (fragKey.isEmpty()) return@map piece
            val isSplitFragment = !(hasOpen && hasClose)
            val (matchedIdx, advanceNext) = findMatchingSlotIndex(tempSlots, qCursor, fragKey, isSplitFragment)
            if (matchedIdx >= 0) {
                if (matchedIdx >= qCursor) {
                    qCursor = if (advanceNext) matchedIdx + 1 else matchedIdx
                }
                val resolved = rolesByQuote.getOrNull(matchedIdx)
                if (resolved != null) return@map piece.copy(role = resolved)
            }
            piece
        }
    }
}
