package com.github.maplesukid.lreader.hearbook.audio

import java.io.File

/**
 * 极简纯 Kotlin WordPiece 分词器，严格对齐 Hugging Face `BertTokenizer`（hfl/minirbt-h256）
 * 与 Stage 1 SQuAD 2.0 说话人 Span 抽取输入格式：
 *
 * `[CLS] prevCtx(<=120) [unused1] quoteTrunc(前32+后16) [unused2] nextCtx(<=80) [SEP]`
 * - `token_type_ids`：仅 `[unused1] quoteTrunc [unused2]` 区域为 1，叙述区全为 0；
 * - `validSpanMask`：允许 `[CLS]`（代表隐式无说话人）与合法叙述区 token，物理屏蔽引号区、
 *   `prevCtx` 中历史引号内部以及 `nextCtx` 首个 `\n` 之后的全部 token。
 */
internal class WordPieceTokenizer(
    private val vocab: Map<String, Int>,
) {
    data class EncodedInput(
        val inputIds: LongArray,
        val attentionMask: LongArray,
        val tokenTypeIds: LongArray,
        /** 送入 ONNX 模型的 span_mask（int64）：[CLS]、全部 prev、next 首个 `\n` 前为 1，其余为 0 */
        val spanMask: LongArray,
        /** 解码阶段严格有效位：在 spanMask 基础上进一步屏蔽历史引号内部与紧邻引号符 */
        val validSpanMask: BooleanArray,
        val tokenSources: ByteArray,
        val tokenCharStarts: IntArray,
        val tokenCharEnds: IntArray,
        val prevText: String,
        val nextText: String,
    )

    data class ExtractedSpan(
        val text: String,
        val contextText: String,
        val charStart: Int,
        val charEnd: Int,
    )

    internal data class TokenPiece(
        val id: Int,
        val charStart: Int,
        val charEnd: Int,
    )

    companion object {
        const val MAX_SEQ_LEN = 384
        const val MAX_PREV_CHARS = 120
        const val QUOTE_HEAD_CHARS = 32
        const val QUOTE_TAIL_CHARS = 16
        const val MAX_QUOTE_CHARS = QUOTE_HEAD_CHARS + QUOTE_TAIL_CHARS
        const val MAX_NEXT_CHARS = 80
        const val MAX_WORD_CHARS = 100

        const val SOURCE_SPECIAL: Byte = 0
        const val SOURCE_PREV: Byte = 1
        const val SOURCE_NEXT: Byte = 2

        /**
         * 与 Python 训练侧完全一致的文本清洗：
         * - `\r\n` / `\r` 统一为 `\n`；
         * - 移除非 BMP 字符（代理项）以保证 Python 码点切片与 Kotlin UTF-16 切片等价；
         * - 移除除 `\n`、`\t` 外的控制/格式字符。
         */
        fun sanitize(text: String): String {
            if (text.isEmpty()) return ""
            val sb = StringBuilder(text.length)
            var i = 0
            while (i < text.length) {
                val ch = text[i]
                when {
                    ch == '\r' -> {
                        if (i + 1 < text.length && text[i + 1] == '\n') i++
                        sb.append('\n')
                    }
                    ch == '\n' || ch == '\t' -> sb.append(ch)
                    Character.isHighSurrogate(ch) || Character.isLowSurrogate(ch) -> {
                        // 跳过非 BMP 字符及孤立代理项
                    }
                    else -> {
                        val type = Character.getType(ch)
                        if (type != Character.CONTROL.toInt() && type != Character.FORMAT.toInt()) {
                            sb.append(ch)
                        }
                    }
                }
                i++
            }
            return sb.toString()
        }

        /** 将日轻/竖排直角引号归一化为中文弯引号，保证与训练侧口径一致 */
        fun normalizeQuotes(text: String): String {
            if (text.isEmpty()) return ""
            var needsChange = false
            for (ch in text) {
                if (ch == '「' || ch == '」' || ch == '『' || ch == '』') {
                    needsChange = true
                    break
                }
            }
            if (!needsChange) return text
            val sb = StringBuilder(text.length)
            for (ch in text) {
                when (ch) {
                    '「', '『' -> sb.append('“')
                    '」', '』' -> sb.append('”')
                    else -> sb.append(ch)
                }
            }
            return sb.toString()
        }

        /** 对白头尾截断（前 32 字 + 后 16 字），兼顾呼语/语气与端侧推理速度 */
        fun truncateQuote(quote: String): String {
            if (quote.length <= MAX_QUOTE_CHARS) return quote
            return quote.substring(0, QUOTE_HEAD_CHARS) + quote.substring(quote.length - QUOTE_TAIL_CHARS)
        }

        fun extractSpan(encoded: EncodedInput, startIdx: Int, endIdx: Int): ExtractedSpan? {
            if (startIdx <= 0 || endIdx < startIdx || endIdx >= encoded.inputIds.size) return null
            val src = encoded.tokenSources[startIdx]
            if (src == SOURCE_SPECIAL || encoded.tokenSources[endIdx] != src) return null
            val ctx = if (src == SOURCE_PREV) encoded.prevText else encoded.nextText
            val cs = encoded.tokenCharStarts[startIdx]
            val ce = encoded.tokenCharEnds[endIdx]
            if (cs < 0 || ce <= cs || ce > ctx.length) return null
            val text = ctx.substring(cs, ce).trim()
            if (text.isEmpty()) return null
            return ExtractedSpan(text = text, contextText = ctx, charStart = cs, charEnd = ce)
        }

        /** 标记字符串中位于引号内部的字符（含跨窗截断的半边残余引号与末尾紧邻开引号） */
        internal fun buildPrevQuotedMask(prevStr: String): BooleanArray {
            val masked = BooleanArray(prevStr.length)
            var inQuote = false
            var openIdx = -1
            for (i in prevStr.indices) {
                when (prevStr[i]) {
                    '“' -> {
                        inQuote = true
                        openIdx = i
                        masked[i] = true
                    }
                    '”' -> {
                        if (inQuote && openIdx >= 0) {
                            for (k in openIdx..i) masked[k] = true
                        } else {
                            // 窗口起点之前开启的残余引号，整段头部均视为引号内
                            for (k in 0..i) masked[k] = true
                        }
                        inQuote = false
                        openIdx = -1
                    }
                    else -> if (inQuote) masked[i] = true
                }
            }
            if (inQuote && openIdx >= 0) {
                for (k in openIdx until prevStr.length) masked[k] = true
            }
            return masked
        }

        /** 标记 nextCtx 中禁止被选为说话人 Span 的字符：首个 `\n` 及之后全部字符、紧邻闭引号及后续引号内部 */
        internal fun buildNextBlockedMask(nextStr: String): BooleanArray {
            val blocked = BooleanArray(nextStr.length)
            val nl = nextStr.indexOf('\n')
            val limit = if (nl >= 0) nl else nextStr.length
            for (i in limit until nextStr.length) blocked[i] = true
            var inQuote = false
            for (i in 0 until limit) {
                when (nextStr[i]) {
                    '”' -> {
                        blocked[i] = true
                        inQuote = false
                    }
                    '“' -> {
                        blocked[i] = true
                        inQuote = true
                    }
                    else -> if (inQuote) blocked[i] = true
                }
            }
            return blocked
        }

        fun fromFile(vocabFile: File): WordPieceTokenizer {
            val map = HashMap<String, Int>(25_000)
            vocabFile.useLines { lines ->
                lines.forEachIndexed { idx, line ->
                    val tok = line.trimEnd('\r', '\n')
                    if (tok.isNotEmpty()) map[tok] = idx
                }
            }
            return WordPieceTokenizer(map)
        }
    }

    private val clsId: Int = vocab["[CLS]"] ?: 101
    private val sepId: Int = vocab["[SEP]"] ?: 102
    private val unkId: Int = vocab["[UNK]"] ?: 100
    private val unused1Id: Int = vocab["[unused1]"] ?: 1
    private val unused2Id: Int = vocab["[unused2]"] ?: 2

    fun encode(prevCtx: String, quote: String, nextCtx: String): EncodedInput {
        val prevStr = normalizeQuotes(sanitize(prevCtx)).takeLast(MAX_PREV_CHARS)
        val quoteStr = truncateQuote(normalizeQuotes(sanitize(quote)))
        val nextStr = normalizeQuotes(sanitize(nextCtx)).take(MAX_NEXT_CHARS)

        val prevTokens = tokenizeWithOffsets(prevStr)
        val quoteTokens = tokenizeWithOffsets(quoteStr)
        val nextTokens = tokenizeWithOffsets(nextStr)

        val prevQuoted = buildPrevQuotedMask(prevStr)
        val nextBlocked = buildNextBlockedMask(nextStr)
        val firstNextNewline = nextStr.indexOf('\n')

        val cap = minOf(MAX_SEQ_LEN, prevTokens.size + quoteTokens.size + nextTokens.size + 4)
        val ids = ArrayList<Int>(cap)
        val types = ArrayList<Int>(cap)
        val modelSpanMask = ArrayList<Long>(cap)
        val valid = ArrayList<Boolean>(cap)
        val sources = ArrayList<Byte>(cap)
        val starts = ArrayList<Int>(cap)
        val ends = ArrayList<Int>(cap)

        fun append(id: Int, type: Int, onnxSpanBit: Long, isValidSpan: Boolean, source: Byte, cs: Int, ce: Int) {
            if (ids.size < MAX_SEQ_LEN) {
                ids.add(id)
                types.add(type)
                modelSpanMask.add(onnxSpanBit)
                valid.add(isValidSpan)
                sources.add(source)
                starts.add(cs)
                ends.add(ce)
            }
        }

        fun rangeHasMask(mask: BooleanArray, start: Int, end: Int): Boolean {
            if (start < 0 || end <= start || end > mask.size) return true
            for (i in start until end) if (mask[i]) return true
            return false
        }

        // [CLS] 允许被 Span 指针选中，代表 IMPLICIT（无显式说话人）
        append(clsId, 0, 1L, true, SOURCE_SPECIAL, -1, -1)
        for (t in prevTokens) {
            if (ids.size >= MAX_SEQ_LEN - 3) break
            val ok = !rangeHasMask(prevQuoted, t.charStart, t.charEnd)
            append(t.id, 0, 1L, ok, SOURCE_PREV, t.charStart, t.charEnd)
        }
        append(unused1Id, 1, 0L, false, SOURCE_SPECIAL, -1, -1)
        for (t in quoteTokens) {
            if (ids.size >= MAX_SEQ_LEN - 2) break
            append(t.id, 1, 0L, false, SOURCE_SPECIAL, -1, -1)
        }
        append(unused2Id, 1, 0L, false, SOURCE_SPECIAL, -1, -1)
        for (t in nextTokens) {
            if (ids.size >= MAX_SEQ_LEN - 1) break
            val beforeNewline = firstNextNewline < 0 || t.charStart < firstNextNewline
            val ok = beforeNewline && !rangeHasMask(nextBlocked, t.charStart, t.charEnd)
            append(t.id, 0, if (beforeNewline) 1L else 0L, ok, SOURCE_NEXT, t.charStart, t.charEnd)
        }
        append(sepId, 0, 0L, false, SOURCE_SPECIAL, -1, -1)

        val n = ids.size
        return EncodedInput(
            inputIds = LongArray(n) { ids[it].toLong() },
            attentionMask = LongArray(n) { 1L },
            tokenTypeIds = LongArray(n) { types[it].toLong() },
            spanMask = LongArray(n) { modelSpanMask[it] },
            validSpanMask = BooleanArray(n) { valid[it] },
            tokenSources = ByteArray(n) { sources[it] },
            tokenCharStarts = IntArray(n) { starts[it] },
            tokenCharEnds = IntArray(n) { ends[it] },
            prevText = prevStr,
            nextText = nextStr,
        )
    }

    internal fun tokenizeSegment(text: String): List<Int> =
        tokenizeWithOffsets(text).map { it.id }

    internal fun specialTokenId(token: String, fallback: Int): Int = vocab[token] ?: fallback

    internal fun tokenizeWithOffsets(text: String): List<TokenPiece> {
        if (text.isBlank()) return emptyList()
        val out = ArrayList<TokenPiece>(text.length)
        val asciiBuf = StringBuilder()
        var asciiStart = -1

        fun flushAscii(endExclusive: Int) {
            if (asciiBuf.isEmpty()) return
            val word = asciiBuf.toString().lowercase()
            val startIdx = asciiStart
            asciiBuf.setLength(0)
            asciiStart = -1
            wordPieceSplit(word, startIdx, endExclusive, out)
        }

        for (i in text.indices) {
            val ch = text[i]
            when {
                ch.isWhitespace() -> flushAscii(i)
                isCjkOrPunct(ch) -> {
                    flushAscii(i)
                    out.add(TokenPiece(vocab[ch.toString()] ?: unkId, i, i + 1))
                }
                else -> {
                    if (asciiStart < 0) asciiStart = i
                    asciiBuf.append(ch)
                }
            }
        }
        flushAscii(text.length)
        return out
    }

    private fun wordPieceSplit(word: String, wordCharStart: Int, wordCharEnd: Int, out: MutableList<TokenPiece>) {
        if (word.length > MAX_WORD_CHARS) {
            out.add(TokenPiece(unkId, wordCharStart, wordCharEnd))
            return
        }
        var start = 0
        val subTokens = ArrayList<TokenPiece>(4)
        while (start < word.length) {
            var end = word.length
            var matchedId = -1
            while (start < end) {
                val sub = if (start == 0) word.substring(start, end) else "##${word.substring(start, end)}"
                val id = vocab[sub]
                if (id != null) {
                    matchedId = id
                    break
                }
                end--
            }
            if (matchedId < 0) {
                out.add(TokenPiece(unkId, wordCharStart, wordCharEnd))
                return
            }
            subTokens.add(TokenPiece(matchedId, wordCharStart + start, wordCharStart + end))
            start = end
        }
        out.addAll(subTokens)
    }

    private fun isCjkOrPunct(ch: Char): Boolean {
        val cp = ch.code
        if (cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF || cp in 0x3000..0x303F || cp in 0xFF00..0xFFEF) {
            return true
        }
        return !ch.isLetterOrDigit()
    }
}
