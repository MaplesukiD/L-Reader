package com.github.maplesukid.lreader.hearbook.audio

import java.io.File
import kotlin.math.exp

/**
 * 端侧 5 类角色与称谓 BIO NER（`ner.int8.onnx`）的分词、压缩打包与受约束 BIO 解码器：
 * - 复用 [WordPieceTokenizer] 词表与清洗规则，杜绝两端 WordPiece 漂移；
 * - 成对且长度合理的引号（<=400 字符、不跨行）压缩为 `“”`；
 * - 超长句严格按 token 边界切分（[MAX_BODY_TOKENS] = 222），绝不丢失尾部 token；
 * - 无 CRF 受约束 5 类合法 BIO 转移解码（`0=O, 1=B-PER, 2=I-PER, 3=B-ROLE, 4=I-ROLE`）。
 */
internal class NerChunkTokenizer(
    private val wordPiece: WordPieceTokenizer,
) {
    enum class EntityKind { PER, ROLE }

    data class EncodedChunk(
        val inputIds: LongArray,
        val attentionMask: LongArray,
        val tokenCharStarts: IntArray,
        val tokenCharEnds: IntArray,
        val text: String,
    )

    data class EncodedChunkWithOrigin(
        val chunk: EncodedChunk,
        /** chunk.text 每个字符对应未压缩归一化原文的起始索引；合成换行分隔符为 -1 */
        val rawCharStarts: IntArray,
        /** chunk.text 每个字符对应未压缩归一化原文的结束索引（不含）；合成换行分隔符为 -1 */
        val rawCharEnds: IntArray,
    )

    data class BioSpan(
        val text: String,
        val rawText: String,
        val charStart: Int,
        val charEnd: Int,
        val avgProb: Float,
        val tokenCount: Int,
        val kind: EntityKind = EntityKind.PER,
    )

    companion object {
        const val MAX_SEQ_LEN = 224
        const val MAX_BODY_TOKENS = MAX_SEQ_LEN - 2
        const val MAX_COMPRESS_QUOTE_CHARS = 400
        const val NUM_LABELS = 5

        const val LABEL_O = 0
        const val LABEL_B_PER = 1
        const val LABEL_I_PER = 2
        const val LABEL_B_ROLE = 3
        const val LABEL_I_ROLE = 4

        /**
         * Round 2 建议置信门槛：
         * - [HIGH_FREQ_PROB_THRESHOLD] (0.85f) 用于高频角色及 NER 解码下限；
         * - [SINGLE_SHOT_PROB_THRESHOLD] (0.90f) 用于单次说话人二次门槛。
         */
        const val HIGH_FREQ_PROB_THRESHOLD = 0.85f
        const val SINGLE_SHOT_PROB_THRESHOLD = 0.90f

        private val BALANCED_QUOTE_REGEX = Regex("“[^“”\\n]{1,$MAX_COMPRESS_QUOTE_CHARS}”")
        private val SENTENCE_BOUNDARY_REGEX = Regex("(?<=[。！？!?；;])")
        private val BRACKET_STRIP_REGEX = Regex("[【】\\[\\]]")

        private val PRONOUN_STOP_WORDS = setOf(
            "他", "她", "它", "我", "你", "您", "我们", "你们", "他们", "她们", "它们", "咱们",
            "自己", "本人", "对方", "彼此", "人家", "诸位", "各位",
            "众人", "大家", "大伙", "大伙儿", "所有人", "其他人", "旁人", "外人", "众人等",
        )

        /** 极小范围纯泛称/非人名过滤（剔除明显非具体角色词与常见群像/抽象名词，保留外文名/罕见姓/昵称） */
        private val MINIMAL_GENERIC_STOP_WORDS = setOf(
            "书生", "兄长", "先生", "大师", "女帝", "上苍", "元神", "六神", "京兆府",
            "众人", "大家", "两人", "二人", "三人", "几人", "少年", "少女", "女子", "男子",
            "女人", "男人", "老者", "大汉", "姑娘", "仙子", "丫鬟", "系统", "提示",
            "青年", "中年", "老人", "老头", "老太", "老太太", "小孩", "孩子", "小伙", "小伙子",
            "小姑娘", "丫头", "仆人", "下人", "伙计", "掌柜", "小二", "店小二", "侍卫", "护卫",
            "士兵", "衙役", "捕快", "百姓", "村民", "路人", "食客", "宾客", "观众", "群众",
            "网友", "太监", "宫女", "车夫", "大夫", "郎中", "黑衣人", "白衣人", "神秘人", "来人",
            "敌人", "对手", "家伙", "小子", "东西", "玩意", "声音", "身影", "背影", "人物",
            "角色", "主角", "配角", "反派", "朝廷", "官府", "皇宫", "京城", "宗门", "家族",
            "学院", "书院", "天地", "苍穹", "世界", "面板", "界面", "任务", "提示音",
        )

        /** 无论 NER 标成 PER 还是 ROLE 都绝不可能是具体角色的非人名/群像/抽象词 */
        private val ABSTRACT_NON_PERSON_WORDS = setOf(
            "系统", "提示", "提示音", "面板", "界面", "任务", "天地", "苍穹", "世界",
            "朝廷", "官府", "皇宫", "京城", "宗门", "学院", "书院", "声音", "身影", "背影",
            "众人", "大家", "所有人", "其他人", "两人", "二人", "三人", "几人", "人们",
            "群众", "百姓", "围观群众", "村民", "路人", "东西", "玩意",
        )

        /**
         * 指示词+泛称 / 数词+量词群像前缀：
         * - 拦掉 NER 常见的“一个青年/那个女孩/两名侍卫/这小子/那家伙/所有人”等脏切片；
         * - 刻意放行数词+排行称谓（如 二小姐/三姑娘/四小姐/五小姐/七姑娘/三老太），避免误杀古言/宅斗高频角色。
         */
        private val NOISE_PREFIX_REGEX = Regex(
            """^(?:(?:这|那|哪|某|每|各|另|别|其|所|众|诸)(?:个|位|名|群|批|伙|帮|拨|对|双|些|众|余|人|男子|女子|男人|女人|少年|少女|青年|中年|老者|老人|老头|老太|姑娘|小姐|家伙|小子|丫头|孩子|小孩|大汉|壮汉|侍卫|黑衣人|白衣人|修士|声音|身影|背影|东西|玩意)|(?:一|两|俩|三|四|五|六|七|八|九|十|几|多|数)(?:个|位|名|群|批|伙|帮|拨|对|双|些|众|余|人|黑衣人|白衣人|侍卫|护卫|士兵|修士|男子|女子|男人|女人|少年|少女|青年|中年|老者|大汉|壮汉|声音|身影|背影|东西|玩意))"""
        )

        /** 明显动作/身体部位/声音拖尾（拦掉 NER 误把后接谓语或部位词框进实体的脏切片） */
        private val NOISE_TRAILING_REGEX = Regex(
            """(?:说道|笑道|问道|答道|喊道|叫道|喝道|叹道|哼道|怒道|骂道|轻笑|冷笑|沉声|低声|轻声|高声|大声|开口|回应|抬头|低头|转身|回头|点头|摇头|看着|望着|盯着|听着|笑着|说着|哭着|走来|过来|过去|出来|进去|起来|下来|手里|手中|身上|身子|脸上|眼里|心中|眼中|耳边|声音|背影|身影|脚步|目光|眼神|眉头|嘴角|双手|拳头)$"""
        )

        private val TRAILING_PARTICLE_CHARS = "的了着过"

        fun fromFile(vocabFile: File): NerChunkTokenizer =
            NerChunkTokenizer(WordPieceTokenizer.fromFile(vocabFile))

        /** 清洗并归一化引号，返回（归一化原文、压缩引号后文本、压缩字符到原文索引映射） */
        private fun compressQuotesWithMap(rawText: String): Triple<String, String, IntArray> {
            val normalized = WordPieceTokenizer.normalizeQuotes(WordPieceTokenizer.sanitize(rawText))
            val sb = StringBuilder(normalized.length)
            val rawStarts = ArrayList<Int>(normalized.length)
            var cursor = 0
            for (m in BALANCED_QUOTE_REGEX.findAll(normalized)) {
                val start = m.range.first
                val endExcl = m.range.last + 1
                for (i in cursor until start) {
                    sb.append(normalized[i])
                    rawStarts.add(i)
                }
                sb.append('“')
                rawStarts.add(start)
                sb.append('”')
                rawStarts.add(m.range.last)
                cursor = endExcl
            }
            for (i in cursor until normalized.length) {
                sb.append(normalized[i])
                rawStarts.add(i)
            }
            return Triple(normalized, sb.toString(), rawStarts.toIntArray())
        }

        /** 清洗并归一化引号，将合理长度的成对引号压缩为占位符 `“”`（异常未闭合引号不跨行吞并） */
        fun compressQuotes(rawText: String): String =
            compressQuotesWithMap(rawText).second

        /** 最小实体清洗：去括号、修剪拖尾助词（的/了/着/过），过滤单字、数字、代词、指示量词脏切与动作拖尾；保留外文名/罕见姓/昵称 */
        fun cleanEntityName(raw: String, kind: EntityKind = EntityKind.PER): String? {
            var cleaned = BRACKET_STRIP_REGEX.replace(raw, "").trim()
            while (cleaned.length >= 3 && cleaned.last() in TRAILING_PARTICLE_CHARS) {
                cleaned = cleaned.substring(0, cleaned.length - 1).trim()
            }
            if (cleaned.length !in 2..12) return null
            if (cleaned.first() == '·' || cleaned.first() == '・' || cleaned.last() == '·' || cleaned.last() == '・') {
                return null
            }
            if (cleaned.any {
                    it.isWhitespace() || it.isDigit() ||
                        it == '“' || it == '”' || it == '「' || it == '」' || it == '『' || it == '』' ||
                        it == '"' || it == '\'' || it == '，' || it == '。' || it == '！' || it == '？' ||
                        it == '；' || it == '：' || it == '、' || it == ',' || it == '.' || it == '!' ||
                        it == '?' || it == ';' || it == ':' || it == '\n'
                }
            ) {
                return null
            }
            if (cleaned in PRONOUN_STOP_WORDS || cleaned in ABSTRACT_NON_PERSON_WORDS) return null
            if (NOISE_PREFIX_REGEX.containsMatchIn(cleaned)) return null
            if (NOISE_TRAILING_REGEX.containsMatchIn(cleaned)) return null
            if (kind == EntityKind.PER && cleaned in MINIMAL_GENERIC_STOP_WORDS) return null
            return cleaned
        }

        private fun softmax5(logits: FloatArray): FloatArray {
            var m = logits[0]
            for (c in 1 until NUM_LABELS) {
                if (logits[c] > m) m = logits[c]
            }
            val exps = FloatArray(NUM_LABELS)
            var sum = 0f
            for (c in 0 until NUM_LABELS) {
                val e = exp((logits[c] - m).toDouble()).toFloat()
                exps[c] = e
                sum += e
            }
            val denom = sum.coerceAtLeast(1e-12f)
            for (c in 0 until NUM_LABELS) {
                exps[c] /= denom
            }
            return exps
        }

        private fun argmax5(probs: FloatArray): Int {
            var bestIdx = 0
            var bestVal = probs[0]
            for (c in 1 until NUM_LABELS) {
                if (probs[c] > bestVal) {
                    bestVal = probs[c]
                    bestIdx = c
                }
            }
            return bestIdx
        }

        private fun enforceLegalTag(rawTag: Int, prevTag: Int): Int = when (rawTag) {
            LABEL_I_PER -> if (prevTag == LABEL_B_PER || prevTag == LABEL_I_PER) LABEL_I_PER else LABEL_O
            LABEL_I_ROLE -> if (prevTag == LABEL_B_ROLE || prevTag == LABEL_I_ROLE) LABEL_I_ROLE else LABEL_O
            LABEL_O, LABEL_B_PER, LABEL_B_ROLE -> rawTag
            else -> LABEL_O
        }

        /**
         * 受约束 5 类 BIO 合法转移解码：
         * - 禁止孤立 `I-PER` / `I-ROLE` 起始；
         * - 禁止 `I-ROLE` 接在 `PER` 后、`I-PER` 接在 `ROLE` 后；
         * - 计算 span 内所选 BIO 标签的平均 softmax 概率 [BioSpan.avgProb]；
         * - 分别输出 [EntityKind.PER] 与 [EntityKind.ROLE]。
         */
        fun decodeBioEntities(
            chunk: EncodedChunk,
            bioLogits: Array<FloatArray>,
            minAvgProb: Float = 0f,
            applyMinimalFilter: Boolean = true,
        ): List<BioSpan> {
            val n = chunk.inputIds.size
            if (n == 0 || bioLogits.size != n || bioLogits.any { it.size < NUM_LABELS }) return emptyList()
            val out = ArrayList<BioSpan>()
            var curKind: EntityKind? = null
            var curStartTok = -1
            var curEndTok = -1
            var curProbSum = 0f
            var curTokCount = 0
            var prevLegal = LABEL_O

            fun flush() {
                val kind = curKind
                if (kind != null && curStartTok >= 0 && curEndTok >= curStartTok && curTokCount > 0) {
                    val cs = chunk.tokenCharStarts[curStartTok]
                    val ce = chunk.tokenCharEnds[curEndTok]
                    val avgProb = curProbSum / curTokCount.toFloat()
                    if (cs >= 0 && ce > cs && ce <= chunk.text.length && avgProb >= minAvgProb) {
                        val raw = chunk.text.substring(cs, ce)
                        val finalText = if (applyMinimalFilter) cleanEntityName(raw, kind) else raw.trim().takeIf { it.isNotEmpty() }
                        if (finalText != null) {
                            out.add(
                                BioSpan(
                                    text = finalText,
                                    rawText = raw,
                                    charStart = cs,
                                    charEnd = ce,
                                    avgProb = avgProb,
                                    tokenCount = curTokCount,
                                    kind = kind,
                                )
                            )
                        }
                    }
                }
                curKind = null
                curStartTok = -1
                curEndTok = -1
                curProbSum = 0f
                curTokCount = 0
            }

            for (i in 0 until n) {
                val cs = chunk.tokenCharStarts[i]
                if (cs < 0) {
                    flush()
                    prevLegal = LABEL_O
                    continue
                }
                val probs = softmax5(bioLogits[i])
                val legal = enforceLegalTag(argmax5(probs), prevLegal)
                when (legal) {
                    LABEL_B_PER -> {
                        flush()
                        curKind = EntityKind.PER
                        curStartTok = i
                        curEndTok = i
                        curProbSum = probs[LABEL_B_PER]
                        curTokCount = 1
                    }
                    LABEL_I_PER -> {
                        if (curKind == EntityKind.PER && curStartTok >= 0) {
                            curEndTok = i
                            curProbSum += probs[LABEL_I_PER]
                            curTokCount++
                        } else {
                            flush()
                        }
                    }
                    LABEL_B_ROLE -> {
                        flush()
                        curKind = EntityKind.ROLE
                        curStartTok = i
                        curEndTok = i
                        curProbSum = probs[LABEL_B_ROLE]
                        curTokCount = 1
                    }
                    LABEL_I_ROLE -> {
                        if (curKind == EntityKind.ROLE && curStartTok >= 0) {
                            curEndTok = i
                            curProbSum += probs[LABEL_I_ROLE]
                            curTokCount++
                        } else {
                            flush()
                        }
                    }
                    else -> flush()
                }
                prevLegal = legal
            }
            flush()
            return out
        }

        /** 按 logits 直接返回受约束 5 类 BIO 标签序列（供 golden_vectors 单测核验非法转移拦截） */
        fun decodeLegalTagSequence(bioLogits: Array<FloatArray>): IntArray {
            if (bioLogits.any { it.size < NUM_LABELS }) return IntArray(0)
            val tags = IntArray(bioLogits.size)
            var prevLegal = LABEL_O
            for (i in bioLogits.indices) {
                val legal = enforceLegalTag(argmax5(softmax5(bioLogits[i])), prevLegal)
                tags[i] = legal
                prevLegal = legal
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
     * 将整章原文压缩成对引号后，按连续叙述行打包为 <= 224 token 的 chunk 列表。
     * 超长无标点单行严格按 **token 边界** 切分，确保极端非纯中文场景也不丢失尾部 token。
     */
    fun packChapterChunks(rawChapterText: String): List<EncodedChunk> =
        packChapterChunksWithOrigin(rawChapterText).second.map { it.chunk }

    /**
     * 与 [packChapterChunks] 完全相同的切分与编码，额外返回未压缩归一化原文及每个 chunk 字符到原文的精确偏移，
     * 供 `gender.int8.onnx` 读取包含完整引号内容与跨 chunk 连续上下文的窗口。
     */
    fun packChapterChunksWithOrigin(rawChapterText: String): Pair<String, List<EncodedChunkWithOrigin>> {
        val (normalized, compressed, compressedToRawStart) = compressQuotesWithMap(rawChapterText)
        if (compressed.isBlank()) return normalized to emptyList()
        data class SegWithOffset(val text: String, val compressedStart: Int)
        val segments = ArrayList<SegWithOffset>()
        var lineStart = 0
        while (lineStart <= compressed.length) {
            val nl = compressed.indexOf('\n', lineStart)
            val lineEnd = if (nl >= 0) nl else compressed.length
            var trimStart = lineStart
            while (trimStart < lineEnd && compressed[trimStart].isWhitespace()) trimStart++
            var trimEnd = lineEnd
            while (trimEnd > trimStart && compressed[trimEnd - 1].isWhitespace()) trimEnd--
            if (trimEnd > trimStart) {
                val trimmed = compressed.substring(trimStart, trimEnd)
                val tokCount = wordPiece.tokenizeWithOffsets(trimmed).size
                if (tokCount <= MAX_BODY_TOKENS) {
                    segments.add(SegWithOffset(trimmed, trimStart))
                } else {
                    val parts = SENTENCE_BOUNDARY_REGEX.split(trimmed)
                    val buf = StringBuilder()
                    var bufTokens = 0
                    var bufCompressedStart = -1
                    var partOffset = 0
                    for (part in parts) {
                        val partCompressedStart = trimStart + partOffset
                        partOffset += part.length
                        if (part.isEmpty()) continue
                        val partTokens = wordPiece.tokenizeWithOffsets(part)
                        val pTokens = partTokens.size
                        if (pTokens > MAX_BODY_TOKENS) {
                            if (buf.isNotEmpty()) {
                                segments.add(SegWithOffset(buf.toString(), bufCompressedStart))
                                buf.setLength(0)
                                bufTokens = 0
                                bufCompressedStart = -1
                            }
                            // 按 token 边界切分，严禁拿 MAX_BODY_TOKENS 当字符数切 substring 丢尾
                            var idx = 0
                            while (idx < partTokens.size) {
                                val end = minOf(partTokens.size, idx + MAX_BODY_TOKENS)
                                val cs = partTokens[idx].charStart
                                val ce = partTokens[end - 1].charEnd
                                if (cs >= 0 && ce > cs && ce <= part.length) {
                                    segments.add(SegWithOffset(part.substring(cs, ce), partCompressedStart + cs))
                                }
                                idx = end
                            }
                        } else if (bufTokens + pTokens > MAX_BODY_TOKENS && buf.isNotEmpty()) {
                            segments.add(SegWithOffset(buf.toString(), bufCompressedStart))
                            buf.setLength(0)
                            buf.append(part)
                            bufTokens = pTokens
                            bufCompressedStart = partCompressedStart
                        } else {
                            if (buf.isEmpty()) bufCompressedStart = partCompressedStart
                            buf.append(part)
                            bufTokens += pTokens
                        }
                    }
                    if (buf.isNotEmpty()) segments.add(SegWithOffset(buf.toString(), bufCompressedStart))
                }
            }
            if (nl < 0) break
            lineStart = nl + 1
        }

        val chunks = ArrayList<EncodedChunkWithOrigin>()
        val curText = StringBuilder()
        val curRawStarts = ArrayList<Int>()
        val curRawEnds = ArrayList<Int>()
        var curTokens = 0
        fun flushChunk() {
            if (curText.isEmpty()) return
            val chunk = encodeChunk(curText.toString())
            chunks.add(
                EncodedChunkWithOrigin(
                    chunk = chunk,
                    rawCharStarts = curRawStarts.toIntArray(),
                    rawCharEnds = curRawEnds.toIntArray(),
                )
            )
            curText.setLength(0)
            curRawStarts.clear()
            curRawEnds.clear()
            curTokens = 0
        }
        for (seg in segments) {
            val segTokens = wordPiece.tokenizeWithOffsets(seg.text).size
            if (segTokens == 0) continue
            if (curText.isNotEmpty() && curTokens + segTokens > MAX_BODY_TOKENS) {
                flushChunk()
            }
            if (curText.isNotEmpty()) {
                curText.append('\n')
                curRawStarts.add(-1)
                curRawEnds.add(-1)
            }
            curText.append(seg.text)
            for (k in seg.text.indices) {
                val cIdx = seg.compressedStart + k
                val rStart = compressedToRawStart.getOrElse(cIdx) { -1 }
                curRawStarts.add(rStart)
                curRawEnds.add(if (rStart >= 0) rStart + 1 else -1)
            }
            curTokens += segTokens
        }
        flushChunk()
        return normalized to chunks
    }
}
