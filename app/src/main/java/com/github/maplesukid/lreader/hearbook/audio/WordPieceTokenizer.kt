package com.github.maplesukid.lreader.hearbook.audio

import java.io.File

/**
 * 纯 Kotlin WordPiece 分词器与文本清洗基元（严格对齐 Hugging Face `BertTokenizer`）。
 *
 * 作为端侧三大 ONNX 管线共享的底层分词设施：
 * - [SpeakerV5WindowEncoder]（多句联合说话人 Span + Coref，512 token 动态窗口）；
 * - [NerChunkTokenizer]（5 类角色/称谓 BIO NER，224 token 分块）；
 * - [GenderScorer]（3 类 marker 条件性别分类，224 token 窗口）。
 */
internal class WordPieceTokenizer(
    private val vocab: Map<String, Int>,
) {
    internal data class TokenPiece(
        val id: Int,
        val charStart: Int,
        val charEnd: Int,
    )

    companion object {
        const val MAX_WORD_CHARS = 100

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

    private val unkId: Int = vocab["[UNK]"] ?: 100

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
