package com.github.maplesukid.lreader.hearbook.audio

import com.github.maplesukid.lreader.core.data.HearBookLog
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.DialogRole
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.ScriptPiece
import com.github.maplesukid.tts.local.OnnxDialogClassifier
import java.io.File

/**
 * 端侧 Stage 1 说话人 Span 预测器接口（供 ONNX 推理或单测 Mock 实现）。
 */
internal interface DialogSpeakerPredictor {
    data class Prediction(
        val narrationProb: Float,
        val speakerSpan: String?,
        val spanMargin: Float,
        val spanContextText: String = "",
        val spanCharStart: Int = -1,
    )

    fun predict(prevCtx: String, quote: String, nextCtx: String): Prediction?
}

/**
 * 剧本角色解析策略接口：
 * - [RuleDialogScriptEngine]：未下载模型时默认使用，保留原有方案 B 规则与组级解析粒度；
 * - [OnnxDialogScriptEngine]：下载 Stage 1 Span 小模型后自动切换，采用「Stage 1 说话人 Span 抽取 +
 *   Stage 2 通用无监督整书角色性别表」两阶段解耦架构，实现高精确率女声判定与保守男声回退。
 */
internal interface DialogScriptEngine {
    /** 整章加载时的可选预处理钩子（规则引擎为空操作，ONNX 引擎优先用原始章节文本保持完整引号与真实段落换行） */
    fun prepareChapter(chapterKey: String, allSentences: List<String>, rawChapterText: String = "") {}

    /** 是否需要对整本书做一次性跨章角色表预热 */
    fun needsBookWarmup(bookId: String): Boolean = false

    /** 一次性预热整书角色性别表（按章去重，不重复计票） */
    fun warmupBook(bookId: String, chapters: List<Pair<String, String>>) {}

    /** 从磁盘加载整书角色性别表缓存，命中且已预热返回 true */
    fun loadBookCharacterCache(bookId: String, file: File): Boolean = false

    /** 将整书角色性别表落盘 */
    fun saveBookCharacterCache(bookId: String, file: File) {}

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
 * 默认策略：原封不动保留现有规则引擎（方案 B）。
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
 * 两阶段解耦增强策略：
 * - Stage 1（ONNX SQuAD 2.0 统一指针）：先判是否旁白（`narrationProb >= narrationThreshold`），
 *   再在合法叙述区（物理屏蔽引号内与 `nextCtx` 首个 `\n` 后）框出说话人 Span 与 `margin = spanLogit - clsLogit`；
 * - Stage 2（通用无监督整书角色表）：`margin >= marginThreshold` 时用安全查表（精确匹配/前补 1 字，严禁危险子串）
 *   将说话人映射为 `FEMALE` / `MALE`；低 margin / 隐式说话人安全回退 `MALE`（关闭低胜率纯引号交替），
 *   严防男角色误切女声。
 */
internal class OnnxDialogScriptEngine(
    private val predictor: DialogSpeakerPredictor,
    private val bookGenderStore: BookCharacterGenderStore = BookCharacterGenderStore(),
    private val fallback: DialogScriptEngine = RuleDialogScriptEngine,
    private val marginThreshold: Float = DEFAULT_MARGIN_THRESHOLD,
    private val narrationThreshold: Float = DEFAULT_NARRATION_THRESHOLD,
) : DialogScriptEngine {

    companion object {
        /** 跨书验证集甜点档（margin=-16.0：FEMALE P ~0.935，召回最高） */
        const val DEFAULT_MARGIN_THRESHOLD = -16.0f
        const val DEFAULT_NARRATION_THRESHOLD = 0.50f
        const val MAX_SPAN_TOKENS = 6
        const val MAX_SPAN_CHARS = 6
        private val COMPLETE_QUOTE_REGEX = Regex("“([^“”\\n]{2,400})”")
        private val NON_WORD_REGEX = Regex("[^\\u4e00-\\u9fffA-Za-z0-9]+")

        private fun normalizeMatchKey(text: String): String =
            NON_WORD_REGEX.replace(text, "")

        /**
         * 从 Stage 1 SQuAD 2.0 原始 logits 解码最优合法说话人 Span 与 `margin = bestSpanLogit - clsLogit`。
         * 物理尊重 [WordPieceTokenizer.EncodedInput.validSpanMask]（屏蔽引号区、历史引号与 `nextCtx` `\n` 后），
         * 并跳过带颜色/物品后缀的无效候选（如 `月白色` 中的 `月白`）。
         */
        fun decodeBestSpan(
            encoded: WordPieceTokenizer.EncodedInput,
            output: OnnxDialogClassifier.SpanOutput,
            maxSpanTokens: Int = MAX_SPAN_TOKENS,
        ): DialogSpeakerPredictor.Prediction {
            val n = encoded.inputIds.size
            if (n == 0 || output.startLogits.size != n || output.endLogits.size != n) {
                return DialogSpeakerPredictor.Prediction(
                    narrationProb = output.narrationProb,
                    speakerSpan = null,
                    spanMargin = Float.NEGATIVE_INFINITY,
                )
            }
            val clsLogit = output.startLogits[0] + output.endLogits[0]
            var bestScore = Float.NEGATIVE_INFINITY
            var bestSpan: WordPieceTokenizer.ExtractedSpan? = null

            for (s in 1 until n) {
                if (!encoded.validSpanMask[s]) continue
                val src = encoded.tokenSources[s]
                if (src == WordPieceTokenizer.SOURCE_SPECIAL) continue
                val maxE = minOf(n - 1, s + maxSpanTokens - 1)
                val ctxText = if (src == WordPieceTokenizer.SOURCE_PREV) encoded.prevText else encoded.nextText
                for (e in s..maxE) {
                    if (!encoded.validSpanMask[e] || encoded.tokenSources[e] != src) break
                    // 2 字以上的前缀一旦紧邻颜色/物品后缀，就不能再把该后缀及后文拼进候选名
                    if (e > s && BookCharacterGenderStore.hasBlockedSuffix(ctxText, encoded.tokenCharEnds[e])) break
                    val score = output.startLogits[s] + output.endLogits[e]
                    if (score <= bestScore) continue
                    val extracted = WordPieceTokenizer.extractSpan(encoded, s, e) ?: continue
                    if (extracted.text.length > MAX_SPAN_CHARS || !extracted.text.all { BookCharacterGenderStore.isCjk(it) }) {
                        continue
                    }
                    if (BookCharacterGenderStore.hasBlockedSuffix(extracted.contextText, extracted.charEnd)) {
                        continue
                    }
                    bestScore = score
                    bestSpan = extracted
                }
            }

            return if (bestSpan != null) {
                DialogSpeakerPredictor.Prediction(
                    narrationProb = output.narrationProb,
                    speakerSpan = bestSpan.text,
                    spanMargin = bestScore - clsLogit,
                    spanContextText = bestSpan.contextText,
                    spanCharStart = bestSpan.charStart,
                )
            } else {
                DialogSpeakerPredictor.Prediction(
                    narrationProb = output.narrationProb,
                    speakerSpan = null,
                    spanMargin = Float.NEGATIVE_INFINITY,
                )
            }
        }
    }

    private data class ResolvedQuote(
        val matchKey: String,
        val role: DialogRole?,
    )

    private val lock = Any()
    private var cachedChapterKey: String? = null
    private var cachedChapterText: String = ""
    private var cachedChapterQuotes: List<ResolvedQuote> = emptyList()
    private val quoteCache = HashMap<String, DialogRole>()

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

    override fun loadBookCharacterCache(bookId: String, file: File): Boolean =
        bookGenderStore.loadFromFile(bookId, file)

    override fun saveBookCharacterCache(bookId: String, file: File) {
        bookGenderStore.saveToFile(bookId, file)
    }

    override fun prepareChapter(chapterKey: String, allSentences: List<String>, rawChapterText: String) {
        synchronized(lock) {
            if (cachedChapterKey == chapterKey) return
        }
        // 严格对齐训练口径：优先使用原始章节文本（保留真实段落 \n 与完整跨句引号），避免切句插 \n 屏蔽后置归因
        val sourceText = if (rawChapterText.isNotBlank()) rawChapterText else allSentences.joinToString("")
        val cleanText = WordPieceTokenizer.normalizeQuotes(WordPieceTokenizer.sanitize(sourceText))
        val bookId = bookIdFromChapterKey(chapterKey)
        if (bookId.isNotEmpty() && cleanText.isNotBlank()) {
            bookGenderStore.ingestChapter(bookId, chapterKey, cleanText)
        }

        val resolvedList = ArrayList<ResolvedQuote>()
        var femaleCount = 0
        var maleCount = 0
        var narrCount = 0
        var failCount = 0
        for (m in COMPLETE_QUOTE_REGEX.findAll(cleanText)) {
            val inner = m.groupValues[1]
            if (inner.length < 2) continue
            val qStart = m.range.first
            val qEnd = m.range.last
            // prevCtx 含开引号，quote 不含外层引号，nextCtx 含闭引号
            val prevCtx = cleanText.substring((qStart - WordPieceTokenizer.MAX_PREV_CHARS).coerceAtLeast(0), qStart + 1)
            val nextCtx = cleanText.substring(qEnd, (qEnd + 1 + WordPieceTokenizer.MAX_NEXT_CHARS).coerceAtMost(cleanText.length))
            val pred = predictor.predict(prevCtx, inner, nextCtx)
            val role = when {
                pred == null -> {
                    failCount++
                    null
                }
                pred.narrationProb >= narrationThreshold -> {
                    narrCount++
                    DialogRole.NARRATION
                }
                !pred.speakerSpan.isNullOrBlank() && pred.spanMargin >= marginThreshold -> {
                    val r = bookGenderStore.resolveSpeakerRole(
                        bookId = bookId,
                        rawSpan = pred.speakerSpan,
                        contextText = pred.spanContextText,
                        spanCharStart = pred.spanCharStart,
                    )
                    if (r == DialogRole.FEMALE) femaleCount++ else maleCount++
                    r
                }
                else -> {
                    maleCount++
                    DialogRole.MALE
                }
            }
            resolvedList.add(ResolvedQuote(matchKey = normalizeMatchKey(inner), role = role))
        }

        runCatching {
            HearBookLog.info(
                "对白",
                "ONNX 整章解析 $chapterKey：完整引号 ${resolvedList.size} 句（女=$femaleCount 男=$maleCount 旁白=$narrCount 失败=$failCount）",
            )
        }

        synchronized(lock) {
            cachedChapterKey = chapterKey
            cachedChapterText = cleanText
            cachedChapterQuotes = resolvedList
            quoteCache.clear()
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
        val basePieces = fallback.parseGroup(
            chapterKey = chapterKey,
            cleanedSentences = cleanedSentences,
            maxSegChars = maxSegChars,
            multiRoleEnabled = multiRoleEnabled,
            dualGender = dualGender,
            splitFn = splitFn,
        )
        if (!multiRoleEnabled || basePieces.isEmpty()) return basePieces

        val chapterQuotes = synchronized(lock) {
            if (cachedChapterKey == chapterKey) cachedChapterQuotes else emptyList()
        }

        // 已通过 prepareChapter 在完整引号粒度完成 ONNX 整章推理：直接按完整引号映射回每个 TTS 切片
        if (chapterQuotes.isNotEmpty()) {
            var qCursor = 0
            return basePieces.map { piece ->
                val norm = WordPieceTokenizer.normalizeQuotes(WordPieceTokenizer.sanitize(piece.text)).trim()
                val looksQuoted = piece.role != DialogRole.NARRATION ||
                    (norm.isNotEmpty() && (norm.first() == '“' || norm.last() == '”'))
                if (!looksQuoted) return@map piece

                val fragKey = normalizeMatchKey(norm)
                if (fragKey.isEmpty()) return@map piece

                var matchedIdx = -1
                for (i in qCursor until chapterQuotes.size) {
                    val qKey = chapterQuotes[i].matchKey
                    if (qKey.isNotEmpty() && (qKey.contains(fragKey) || fragKey.contains(qKey))) {
                        matchedIdx = i
                        break
                    }
                }
                if (matchedIdx < 0) {
                    for (i in 0 until qCursor) {
                        val qKey = chapterQuotes[i].matchKey
                        if (qKey.isNotEmpty() && (qKey.contains(fragKey) || fragKey.contains(qKey))) {
                            matchedIdx = i
                            break
                        }
                    }
                }
                if (matchedIdx >= 0) {
                    // 完整命中整章引号后推进游标，避免重复对白都映射到第一条；
                    // 长引号被 TTS 再切段时只推进到当前引号，后续碎片仍能匹配同一引号。
                    val qKey = chapterQuotes[matchedIdx].matchKey
                    if (matchedIdx >= qCursor) {
                        qCursor = if (fragKey.contains(qKey)) {
                            matchedIdx + 1
                        } else {
                            matchedIdx
                        }
                    }
                    val resolved = chapterQuotes[matchedIdx].role
                    if (resolved != null) return@map piece.copy(role = resolved)
                }
                piece
            }
        }

        // 兜底路径（未调用 prepareChapter 的单组直调场景）
        val bookId = bookIdFromChapterKey(chapterKey)
        val fullText = WordPieceTokenizer.normalizeQuotes(
            WordPieceTokenizer.sanitize(cleanedSentences.joinToString(""))
        )
        if (bookId.isNotEmpty() && fullText.isNotBlank()) {
            bookGenderStore.ingestChapter(bookId, chapterKey, fullText)
        }

        var searchCursor = 0
        return basePieces.map { piece ->
            if (piece.role == DialogRole.NARRATION) return@map piece
            val sanitizedPiece = WordPieceTokenizer.normalizeQuotes(WordPieceTokenizer.sanitize(piece.text))
            val pos = fullText.indexOf(sanitizedPiece, searchCursor).let { found ->
                if (found >= 0) found else fullText.indexOf(sanitizedPiece)
            }
            if (pos >= 0) {
                searchCursor = (pos + sanitizedPiece.length).coerceAtMost(fullText.length)
            }

            val hasOpenQuote = sanitizedPiece.length >= 2 && sanitizedPiece.first() in "“「『\""
            val hasCloseQuote = sanitizedPiece.length >= 2 && sanitizedPiece.last() in "”」』\""
            val innerStartOffset = if (hasOpenQuote) 1 else 0
            val innerEndOffset = if (hasCloseQuote) sanitizedPiece.length - 1 else sanitizedPiece.length
            val innerQuote = if (innerEndOffset > innerStartOffset) {
                sanitizedPiece.substring(innerStartOffset, innerEndOffset)
            } else {
                sanitizedPiece
            }

            val prevCtx = if (pos >= 0) {
                val contentStart = (pos + innerStartOffset).coerceAtMost(fullText.length)
                fullText.substring((contentStart - WordPieceTokenizer.MAX_PREV_CHARS).coerceAtLeast(0), contentStart)
            } else {
                ""
            }
            val nextCtx = if (pos >= 0) {
                val contentEnd = (pos + innerEndOffset).coerceAtMost(fullText.length)
                fullText.substring(contentEnd, (contentEnd + WordPieceTokenizer.MAX_NEXT_CHARS).coerceAtMost(fullText.length))
            } else {
                ""
            }

            val cacheKey = "$prevCtx\u001F$innerQuote\u001F$nextCtx"
            val cached = synchronized(lock) { quoteCache[cacheKey] }
            if (cached != null) {
                return@map piece.copy(role = cached)
            }

            val pred = predictor.predict(prevCtx, innerQuote, nextCtx)
            val resolved = when {
                pred == null -> piece.role
                pred.narrationProb >= narrationThreshold -> DialogRole.NARRATION
                !pred.speakerSpan.isNullOrBlank() && pred.spanMargin >= marginThreshold -> {
                    bookGenderStore.resolveSpeakerRole(
                        bookId = bookId,
                        rawSpan = pred.speakerSpan,
                        contextText = pred.spanContextText,
                        spanCharStart = pred.spanCharStart,
                    )
                }
                else -> DialogRole.MALE
            }
            synchronized(lock) {
                if (cachedChapterKey == chapterKey) {
                    quoteCache[cacheKey] = resolved
                }
            }
            piece.copy(role = resolved)
        }
    }
}
