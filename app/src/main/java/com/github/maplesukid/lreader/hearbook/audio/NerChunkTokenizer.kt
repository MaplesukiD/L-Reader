package com.github.maplesukid.lreader.hearbook.audio

import java.io.File
import kotlin.math.exp

/**
 * M1 叙述段人名 BIO NER（`m1_ner.int8.onnx`）的分词、压缩打包与受约束 BIO 解码器：
 * - 复用 [WordPieceTokenizer] 词表与分词逻辑，杜绝两端 WordPiece 漂移；
 * - 将成对且长度合理的引号（<=400 字符、无异常未闭合嵌套）压缩为 `“”`，保留句法边界并减少 ~35% token；
 * - 连续叙述行打包至 [MAX_SEQ_LEN] = 224（`[CLS]` + body + `[SEP]`）；
 * - 使用无 CRF 的受约束 BIO 转移解码（禁止孤立 `I-PER` 起始），彻底不依赖姓氏白名单。
 */
internal class NerChunkTokenizer(
    private val wordPiece: WordPieceTokenizer,
) {
    data class EncodedChunk(
        val inputIds: LongArray,
        val attentionMask: LongArray,
        val tokenCharStarts: IntArray,
        val tokenCharEnds: IntArray,
        val text: String,
    )

    data class BioSpan(
        val text: String,
        val rawText: String,
        val charStart: Int,
        val charEnd: Int,
        val avgProb: Float,
        val tokenCount: Int,
    )

    companion object {
        const val MAX_SEQ_LEN = 224
        const val MAX_BODY_TOKENS = MAX_SEQ_LEN - 2
        const val MAX_COMPRESS_QUOTE_CHARS = 400
        const val LABEL_O = 0
        const val LABEL_B_PER = 1
        const val LABEL_I_PER = 2

        /**
         * M1 解码入库硬下限与单次说话人二次门槛：
         * - [HIGH_FREQ_PROB_THRESHOLD] (0.85f) 同时用作 M1 解码入库下限，低于此值的候选不入 `m1Entities`；
         * - 当仅命中 1 次真实 Stage 1 ONNX 说话人时，再按 [SINGLE_SHOT_PROB_THRESHOLD] (0.90f) 过滤。
         */
        const val HIGH_FREQ_PROB_THRESHOLD = 0.85f
        const val SINGLE_SHOT_PROB_THRESHOLD = 0.90f

        private val BALANCED_QUOTE_REGEX = Regex("“[^“”\\n]{1,$MAX_COMPRESS_QUOTE_CHARS}”")
        private val SENTENCE_BOUNDARY_REGEX = Regex("(?<=[。！？!?；;])")
        private val BRACKET_STRIP_REGEX = Regex("[【】\\[\\]]")

        private val PRONOUN_STOP_WORDS = setOf(
            "他", "她", "它", "我", "你", "您", "我们", "你们", "他们", "她们", "它们", "咱们", "自己", "众人", "大家",
        )

        /** 极小范围纯泛称/非人名过滤（严禁扩展为姓氏白名单，仅剔除明显非具体角色的泛词） */
        private val MINIMAL_GENERIC_STOP_WORDS = setOf(
            "书生", "兄长", "先生", "大师", "女帝", "上苍", "元神", "六神", "京兆府",
            "众人", "大家", "两人", "二人", "三人", "几人", "少年", "少女", "女子", "男子",
            "女人", "男人", "老者", "大汉", "姑娘", "仙子", "丫鬟", "系统", "提示",
        )

        fun fromFile(vocabFile: File): NerChunkTokenizer =
            NerChunkTokenizer(WordPieceTokenizer.fromFile(vocabFile))

        /** 清洗并归一化引号，将合理长度的成对引号压缩为占位符 `“”`（异常未闭合引号不跨行吞并） */
        fun compressQuotes(rawText: String): String {
            val normalized = WordPieceTokenizer.normalizeQuotes(WordPieceTokenizer.sanitize(rawText))
            return BALANCED_QUOTE_REGEX.replace(normalized, "“”")
        }

        /** 最小实体清洗：去括号与首尾空白，过滤单字、纯代词与明显泛称；保留外文名/罕见姓/昵称 */
        fun cleanEntityName(raw: String): String? {
            val cleaned = BRACKET_STRIP_REGEX.replace(raw, "").trim()
            if (cleaned.length !in 2..12) return null
            if (cleaned.any { it.isWhitespace() || it == '“' || it == '”' }) return null
            if (cleaned in PRONOUN_STOP_WORDS || cleaned in MINIMAL_GENERIC_STOP_WORDS) return null
            return cleaned
        }

        private fun softmax3(logits: FloatArray): FloatArray {
            val l0 = logits[0]
            val l1 = logits[1]
            val l2 = logits[2]
            val m = maxOf(l0, maxOf(l1, l2))
            val e0 = exp((l0 - m).toDouble()).toFloat()
            val e1 = exp((l1 - m).toDouble()).toFloat()
            val e2 = exp((l2 - m).toDouble()).toFloat()
            val sum = (e0 + e1 + e2).coerceAtLeast(1e-12f)
            return floatArrayOf(e0 / sum, e1 / sum, e2 / sum)
        }

        /**
         * 受约束 BIO 合法转移解码：
         * - 禁止孤立 `I-PER` 起始（`O` 态遇到 `I-PER` 视为 `O`）；
         * - 计算 span 内所选 BIO 标签的平均 softmax 概率 [BioSpan.avgProb]；
         * - 若提供 [applyMinimalFilter]=true，同时做最小泛称/单字/括号清洗。
         */
        fun decodeBioEntities(
            chunk: EncodedChunk,
            bioLogits: Array<FloatArray>,
            minAvgProb: Float = 0f,
            applyMinimalFilter: Boolean = true,
        ): List<BioSpan> {
            val n = chunk.inputIds.size
            if (n == 0 || bioLogits.size != n) return emptyList()
            val out = ArrayList<BioSpan>()
            var curStartTok = -1
            var curEndTok = -1
            var curProbSum = 0f
            var curTokCount = 0

            fun flush() {
                if (curStartTok < 0 || curEndTok < curStartTok || curTokCount <= 0) {
                    curStartTok = -1
                    curEndTok = -1
                    curProbSum = 0f
                    curTokCount = 0
                    return
                }
                val cs = chunk.tokenCharStarts[curStartTok]
                val ce = chunk.tokenCharEnds[curEndTok]
                val avgProb = curProbSum / curTokCount.toFloat()
                if (cs >= 0 && ce > cs && ce <= chunk.text.length && avgProb >= minAvgProb) {
                    val raw = chunk.text.substring(cs, ce)
                    val finalText = if (applyMinimalFilter) cleanEntityName(raw) else raw.trim().takeIf { it.isNotEmpty() }
                    if (finalText != null) {
                        out.add(
                            BioSpan(
                                text = finalText,
                                rawText = raw,
                                charStart = cs,
                                charEnd = ce,
                                avgProb = avgProb,
                                tokenCount = curTokCount,
                            )
                        )
                    }
                }
                curStartTok = -1
                curEndTok = -1
                curProbSum = 0f
                curTokCount = 0
            }

            for (i in 0 until n) {
                val cs = chunk.tokenCharStarts[i]
                if (cs < 0) {
                    flush()
                    continue
                }
                val probs = softmax3(bioLogits[i])
                val label = when {
                    probs[LABEL_B_PER] >= probs[LABEL_O] && probs[LABEL_B_PER] >= probs[LABEL_I_PER] -> LABEL_B_PER
                    probs[LABEL_I_PER] >= probs[LABEL_O] && probs[LABEL_I_PER] > probs[LABEL_B_PER] -> LABEL_I_PER
                    else -> LABEL_O
                }
                when (label) {
                    LABEL_B_PER -> {
                        flush()
                        curStartTok = i
                        curEndTok = i
                        curProbSum = probs[LABEL_B_PER]
                        curTokCount = 1
                    }
                    LABEL_I_PER -> {
                        if (curStartTok >= 0) {
                            curEndTok = i
                            curProbSum += probs[LABEL_I_PER]
                            curTokCount++
                        } else {
                            // 合法转移约束：非实体态不允许孤立 I-PER 起始
                            flush()
                        }
                    }
                    else -> flush()
                }
            }
            flush()
            return out
        }

        /** 按 logits 直接返回受约束 BIO 标签序列（供 golden_vectors 单测核验非法转移拦截） */
        fun decodeLegalTagSequence(bioLogits: Array<FloatArray>): IntArray {
            val tags = IntArray(bioLogits.size)
            var inEntity = false
            for (i in bioLogits.indices) {
                val probs = softmax3(bioLogits[i])
                val raw = when {
                    probs[LABEL_B_PER] >= probs[LABEL_O] && probs[LABEL_B_PER] >= probs[LABEL_I_PER] -> LABEL_B_PER
                    probs[LABEL_I_PER] >= probs[LABEL_O] && probs[LABEL_I_PER] > probs[LABEL_B_PER] -> LABEL_I_PER
                    else -> LABEL_O
                }
                val legal = when {
                    raw == LABEL_I_PER && !inEntity -> LABEL_O
                    else -> raw
                }
                tags[i] = legal
                inEntity = legal != LABEL_O
            }
            return tags
        }
    }

    private val clsId: Int = wordPiece.specialTokenId("[CLS]", 101)
    private val sepId: Int = wordPiece.specialTokenId("[SEP]", 102)

    fun encodeChunk(chunkText: String): EncodedChunk {
        val tokens = wordPiece.tokenizeWithOffsets(chunkText)
        val bodyCount = minOf(tokens.size, MAX_BODY_TOKENS)
        val total = bodyCount + 2
        val ids = LongArray(total)
        val mask = LongArray(total) { 1L }
        val starts = IntArray(total) { -1 }
        val ends = IntArray(total) { -1 }
        ids[0] = clsId.toLong()
        for (i in 0 until bodyCount) {
            val t = tokens[i]
            ids[i + 1] = t.id.toLong()
            starts[i + 1] = t.charStart
            ends[i + 1] = t.charEnd
        }
        ids[total - 1] = sepId.toLong()
        return EncodedChunk(
            inputIds = ids,
            attentionMask = mask,
            tokenCharStarts = starts,
            tokenCharEnds = ends,
            text = chunkText,
        )
    }

    /**
     * 将整章原文压缩成对引号后，按连续叙述行打包为 <= 224 token 的 chunk 列表（不丢弃超长单行）。
     */
    fun packChapterChunks(rawChapterText: String): List<EncodedChunk> {
        val compressed = compressQuotes(rawChapterText)
        if (compressed.isBlank()) return emptyList()
        val rawLines = compressed.split('\n')
        val segments = ArrayList<String>(rawLines.size)
        for (line in rawLines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val tokCount = wordPiece.tokenizeWithOffsets(trimmed).size
            if (tokCount <= MAX_BODY_TOKENS) {
                segments.add(trimmed)
            } else {
                val parts = SENTENCE_BOUNDARY_REGEX.split(trimmed)
                val buf = StringBuilder()
                var bufTokens = 0
                for (part in parts) {
                    if (part.isEmpty()) continue
                    val pTokens = wordPiece.tokenizeWithOffsets(part).size
                    if (pTokens > MAX_BODY_TOKENS) {
                        if (buf.isNotEmpty()) {
                            segments.add(buf.toString())
                            buf.setLength(0)
                            bufTokens = 0
                        }
                        var pos = 0
                        while (pos < part.length) {
                            val end = minOf(part.length, pos + MAX_BODY_TOKENS)
                            segments.add(part.substring(pos, end))
                            pos = end
                        }
                    } else if (bufTokens + pTokens > MAX_BODY_TOKENS && buf.isNotEmpty()) {
                        segments.add(buf.toString())
                        buf.setLength(0)
                        buf.append(part)
                        bufTokens = pTokens
                    } else {
                        buf.append(part)
                        bufTokens += pTokens
                    }
                }
                if (buf.isNotEmpty()) segments.add(buf.toString())
            }
        }

        val chunks = ArrayList<EncodedChunk>()
        val curText = StringBuilder()
        var curTokens = 0
        for (seg in segments) {
            val segTokens = wordPiece.tokenizeWithOffsets(seg).size
            if (segTokens == 0) continue
            if (curText.isNotEmpty() && curTokens + segTokens > MAX_BODY_TOKENS) {
                chunks.add(encodeChunk(curText.toString()))
                curText.setLength(0)
                curTokens = 0
            }
            if (curText.isNotEmpty()) curText.append('\n')
            curText.append(seg)
            curTokens += segTokens
        }
        if (curText.isNotEmpty()) {
            chunks.add(encodeChunk(curText.toString()))
        }
        return chunks
    }
}
