package com.github.maplesukid.lreader.hearbook.audio

import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.DialogRole
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.ScriptPiece

/**
 * 端侧对白分类预测器接口（供 ONNX 推理或单测 Mock 实现）。
 */
internal interface DialogQuotePredictor {
    data class Prediction(
        val role: DialogRole,
        val confidence: Float,
    )

    fun predict(prevCtx: String, quote: String, nextCtx: String): Prediction?
}

/**
 * 剧本角色解析策略接口：
 * - [RuleDialogScriptEngine]：未下载模型时默认使用，保留原有方案 B 规则与组级解析粒度；
 * - [OnnxDialogScriptEngine]：下载小模型后自动切换，启用整章级上下文缓存 + 模型推理 + 低置信度回退规则兜底。
 */
internal interface DialogScriptEngine {
    /** 整章加载时的可选预处理钩子（规则引擎为空操作，ONNX 引擎用于构建整章上下文缓存） */
    fun prepareChapter(chapterKey: String, allSentences: List<String>) {}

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
 * 增强策略：基于蒸馏 ONNX 小模型的整章级上下文解析 + 置信度门控。
 *
 * - 高置信度（>= [confidenceThreshold]）：直接采信模型输出（MALE / FEMALE / NARRATION）；
 * - 低置信度或模型未返回结果：无缝保留 [fallback]（规则引擎）的判定，保证最差不低于规则基线。
 */
internal class OnnxDialogScriptEngine(
    private val predictor: DialogQuotePredictor,
    private val fallback: DialogScriptEngine = RuleDialogScriptEngine,
    private val confidenceThreshold: Float = 0.75f,
) : DialogScriptEngine {

    private val lock = Any()
    private var cachedChapterKey: String? = null
    private var cachedChapterText: String = ""
    private val quoteCache = HashMap<String, DialogRole>()

    override fun prepareChapter(chapterKey: String, allSentences: List<String>) {
        synchronized(lock) {
            if (cachedChapterKey == chapterKey) return
            cachedChapterKey = chapterKey
            cachedChapterText = allSentences.joinToString("\n")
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

        val fullText = synchronized(lock) {
            if (cachedChapterKey == chapterKey && cachedChapterText.isNotEmpty()) {
                cachedChapterText
            } else {
                cleanedSentences.joinToString("\n")
            }
        }

        return basePieces.map { piece ->
            if (piece.role == DialogRole.NARRATION) return@map piece
            val cached = synchronized(lock) { quoteCache[piece.text] }
            if (cached != null) {
                return@map piece.copy(role = cached)
            }
            val pos = fullText.indexOf(piece.text)
            val prevCtx = if (pos > 0) fullText.substring((pos - WordPieceTokenizer.MAX_PREV_CHARS).coerceAtLeast(0), pos) else ""
            val afterStart = if (pos >= 0) (pos + piece.text.length).coerceAtMost(fullText.length) else fullText.length
            val nextCtx = if (afterStart < fullText.length) {
                fullText.substring(afterStart, (afterStart + WordPieceTokenizer.MAX_NEXT_CHARS).coerceAtMost(fullText.length))
            } else {
                ""
            }
            val pred = predictor.predict(prevCtx, piece.text, nextCtx)
            val resolved = if (pred != null && pred.confidence >= confidenceThreshold) {
                pred.role
            } else {
                piece.role
            }
            synchronized(lock) {
                if (cachedChapterKey == chapterKey) {
                    quoteCache[piece.text] = resolved
                }
            }
            piece.copy(role = resolved)
        }
    }
}
