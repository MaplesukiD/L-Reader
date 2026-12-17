package com.github.maplesukid.lreader.hearbook.audio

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
    /** 整章加载时的可选预处理钩子（规则引擎为空操作，ONNX 引擎用于构建整章上下文缓存与增量更新整书角色表） */
    fun prepareChapter(chapterKey: String, allSentences: List<String>) {}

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
        /** 稳健甜点档：跨书验证集对话内 FEMALE 精确率 ~0.954，兼顾召回 */
        const val DEFAULT_MARGIN_THRESHOLD = -4.0f
        const val DEFAULT_NARRATION_THRESHOLD = 0.50f
        const val MAX_SPAN_TOKENS = 6
        const val MAX_SPAN_CHARS = 6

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

    private val lock = Any()
    private var cachedChapterKey: String? = null
    private var cachedChapterText: String = ""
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

    override fun prepareChapter(chapterKey: String, allSentences: List<String>) {
        val joined = allSentences.joinToString("\n")
        val bookId = bookIdFromChapterKey(chapterKey)
        if (bookId.isNotEmpty() && joined.isNotBlank()) {
            bookGenderStore.ingestChapter(bookId, chapterKey, joined)
        }
        synchronized(lock) {
            if (cachedChapterKey == chapterKey) return
            cachedChapterKey = chapterKey
            cachedChapterText = joined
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

        val bookId = bookIdFromChapterKey(chapterKey)
        val fullText = WordPieceTokenizer.normalizeQuotes(
            WordPieceTokenizer.sanitize(
                synchronized(lock) {
                    if (cachedChapterKey == chapterKey && cachedChapterText.isNotEmpty()) {
                        cachedChapterText
                    } else {
                        cleanedSentences.joinToString("\n")
                    }
                }
            )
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

            // 与训练口径严格对齐：quote 不含外层引号，prevCtx 含开引号，nextCtx 含闭引号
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
