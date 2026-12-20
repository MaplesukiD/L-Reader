package com.github.maplesukid.lreader.hearbook.audio

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/**
 * 端侧 `gender.int8.onnx`（marker 条件模型）的输入编码、Round 2 校准单句打分与保守先验词表：
 * - 输入布局：`[CLS] + prevTokens + [unused3](3) + targetTokens + [unused4](4) + nextTokens + [SEP]`
 * - `MAX_SEQ_LEN = 224`；上下文裁剪时保留紧邻 target 的最近 token；
 * - 输出标签：`0=UNKNOWN, 1=MALE, 2=FEMALE`。
 */
internal object GenderScorer {

    const val MAX_SEQ_LEN = 224
    const val LABEL_UNKNOWN = 0
    const val LABEL_MALE = 1
    const val LABEL_FEMALE = 2

    // Round 2 dev_books 校准参数（per-channel INT8 实测掉点 0.00pp）
    const val TEMPERATURE = 0.8f
    const val T_UNKNOWN_SKIP = 0.65f
    const val T_EVIDENCE_MIN = 0.35f
    const val CLIP_C = 2.0f
    const val T_DECIDE = 0.2f
    private const val EPS = 1e-6

    /** Round 2 扩展的显式称谓/自称先验词表（用于模型给出 UNKNOWN 时的保守兜底救援） */
    val FEMALE_PRIOR: List<String> = listOf(
        "姑娘", "小姐", "夫人", "娘子", "仙子", "郡主", "公主", "女侠", "师姐", "师妹",
        "丫鬟", "侍女", "丫头", "娘娘", "贵妃", "女皇", "皇后", "太后", "王妃", "姐姐",
        "妹妹", "少女", "女子", "女人", "妇人", "美女", "美人", "本小姐", "本姑娘", "本宫",
        "老娘", "妾身", "奴家", "小女子", "姑奶奶",
    )

    val MALE_PRIOR: List<String> = listOf(
        "公子", "少爷", "王爷", "陛下", "皇帝", "先生", "老头", "大叔", "汉子", "男子",
        "少年", "青年", "将军", "大人", "殿下", "世子", "太子", "兄台", "师父", "师尊",
        "师叔", "师兄", "师弟", "本王", "本座", "老夫", "老子", "本大爷", "本少", "本尊",
        "贫道", "贫僧", "在下",
    )

    data class EncodedGenderInput(
        val inputIds: LongArray,
        val attentionMask: LongArray,
        val markerPositions: LongArray,
    )

    data class EvidenceDelta(
        val skipped: Boolean,
        val scoreDelta: Float,
        val effWeight: Float,
        val pUnknown: Float,
        val pMale: Float,
        val pFemale: Float,
    )

    /** 构造与 Python 训练/golden_vectors 完全一致的 `[CLS] prev [unused3] target [unused4] next [SEP]` 编码 */
    fun encodeMention(
        wordPiece: WordPieceTokenizer,
        prevCtx: String,
        target: String,
        nextCtx: String,
    ): EncodedGenderInput {
        val clsId = wordPiece.specialTokenId("[CLS]", 101).toLong()
        val sepId = wordPiece.specialTokenId("[SEP]", 102).toLong()
        val unused3Id = wordPiece.specialTokenId("[unused3]", 3).toLong()
        val unused4Id = wordPiece.specialTokenId("[unused4]", 4).toLong()

        val prevClean = WordPieceTokenizer.normalizeQuotes(WordPieceTokenizer.sanitize(prevCtx))
        val targetClean = WordPieceTokenizer.normalizeQuotes(WordPieceTokenizer.sanitize(target))
        val nextClean = WordPieceTokenizer.normalizeQuotes(WordPieceTokenizer.sanitize(nextCtx))

        val rawPrev = wordPiece.tokenizeSegment(prevClean)
        val rawTarget = wordPiece.tokenizeSegment(targetClean)
        val rawNext = wordPiece.tokenizeSegment(nextClean)

        val maxTarget = MAX_SEQ_LEN - 4
        val targetToks = if (rawTarget.size > maxTarget) rawTarget.subList(0, maxTarget) else rawTarget
        val budget = (MAX_SEQ_LEN - 4 - targetToks.size).coerceAtLeast(0)

        var prevCap = budget / 2
        var nextCap = budget - prevCap
        if (rawPrev.size < prevCap) {
            nextCap = (nextCap + (prevCap - rawPrev.size)).coerceAtMost(rawNext.size)
            prevCap = rawPrev.size
        } else if (rawNext.size < nextCap) {
            prevCap = (prevCap + (nextCap - rawNext.size)).coerceAtMost(rawPrev.size)
            nextCap = rawNext.size
        } else {
            prevCap = prevCap.coerceAtMost(rawPrev.size)
            nextCap = nextCap.coerceAtMost(rawNext.size)
        }

        val prevToks = if (rawPrev.size > prevCap) rawPrev.subList(rawPrev.size - prevCap, rawPrev.size) else rawPrev
        val nextToks = if (rawNext.size > nextCap) rawNext.subList(0, nextCap) else rawNext

        val total = 4 + prevToks.size + targetToks.size + nextToks.size
        val ids = LongArray(total)
        val mask = LongArray(total) { 1L }
        var p = 0
        ids[p++] = clsId
        for (id in prevToks) ids[p++] = id.toLong()
        val pos3 = p.toLong()
        ids[p++] = unused3Id
        for (id in targetToks) ids[p++] = id.toLong()
        val pos4 = p.toLong()
        ids[p++] = unused4Id
        for (id in nextToks) ids[p++] = id.toLong()
        ids[p] = sepId

        return EncodedGenderInput(
            inputIds = ids,
            attentionMask = mask,
            markerPositions = longArrayOf(pos3, pos4),
        )
    }

    /** 按 Round 2 校准参数把单条 `gender_logits [3]` 转为有界对数几率增量 */
    fun scoreLogits(logits: FloatArray): EvidenceDelta {
        if (logits.size < 3) {
            return EvidenceDelta(skipped = true, scoreDelta = 0f, effWeight = 0f, pUnknown = 1f, pMale = 0f, pFemale = 0f)
        }
        val t = TEMPERATURE.toDouble()
        val l0 = logits[0].toDouble() / t
        val l1 = logits[1].toDouble() / t
        val l2 = logits[2].toDouble() / t
        val maxL = maxOf(l0, maxOf(l1, l2))
        val e0 = exp(l0 - maxL)
        val e1 = exp(l1 - maxL)
        val e2 = exp(l2 - maxL)
        val sum = (e0 + e1 + e2).coerceAtLeast(1e-12)
        val pU = (e0 / sum).toFloat()
        val pM = (e1 / sum).toFloat()
        val pF = (e2 / sum).toFloat()

        if (pU >= T_UNKNOWN_SKIP || maxOf(pM, pF) < T_EVIDENCE_MIN) {
            return EvidenceDelta(skipped = true, scoreDelta = 0f, effWeight = 0f, pUnknown = pU, pMale = pM, pFemale = pF)
        }
        val rawLogRatio = ln((pF.toDouble() + EPS) / (pM.toDouble() + EPS))
        val clipped = rawLogRatio.coerceIn(-CLIP_C.toDouble(), CLIP_C.toDouble())
        val eff = (1f - pU).coerceIn(0f, 1f)
        val delta = (clipped * eff.toDouble()).toFloat()
        return EvidenceDelta(skipped = false, scoreDelta = delta, effWeight = eff, pUnknown = pU, pMale = pM, pFemale = pF)
    }

    /** 按聚合后的 scoreSum / effSum 给出三态结果 */
    fun decideGender(scoreSum: Float, effSum: Float, minEff: Float = 0f): CharacterGender {
        if (effSum < minEff || effSum <= 0f) return CharacterGender.UNKNOWN
        if (abs(scoreSum) < T_DECIDE) return CharacterGender.UNKNOWN
        return if (scoreSum > 0f) CharacterGender.FEMALE else CharacterGender.MALE
    }

    /** 计算文本命中的显式称谓/自称先验分值（限制在 [-2, +2]，正为女、负为男） */
    fun priorScoreText(text: String): Float {
        if (text.isBlank()) return 0f
        var f = 0
        for (w in FEMALE_PRIOR) if (text.contains(w)) f++
        var m = 0
        for (w in MALE_PRIOR) if (text.contains(w)) m++
        return (f - m).toFloat().coerceIn(-2f, 2f)
    }
}
