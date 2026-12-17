package com.github.maplesukid.lreader.hearbook.audio

import java.io.File

/**
 * 极简纯 Kotlin WordPiece 分词器，严格对齐 Hugging Face `BertTokenizer`（hfl/minirbt-h256-ext / rbt3）。
 *
 * 输入格式：`[CLS] prevCtx(<=120) [SEP] quote(<=120) [SEP] nextCtx(<=80) [SEP]`，最大总长 384。
 */
internal class WordPieceTokenizer(
    private val vocab: Map<String, Int>,
) {
    data class EncodedInput(
        val inputIds: LongArray,
        val attentionMask: LongArray,
        val tokenTypeIds: LongArray,
    )

    companion object {
        const val MAX_SEQ_LEN = 384
        const val MAX_PREV_CHARS = 120
        const val MAX_QUOTE_CHARS = 120
        const val MAX_NEXT_CHARS = 80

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

    fun encode(prevCtx: String, quote: String, nextCtx: String): EncodedInput {
        val prevTokens = tokenizeSegment(prevCtx.takeLast(MAX_PREV_CHARS))
        val quoteTokens = tokenizeSegment(quote.take(MAX_QUOTE_CHARS))
        val nextTokens = tokenizeSegment(nextCtx.take(MAX_NEXT_CHARS))

        val ids = ArrayList<Int>(minOf(MAX_SEQ_LEN, prevTokens.size + quoteTokens.size + nextTokens.size + 4))
        val types = ArrayList<Int>(ids.size)

        fun append(id: Int, type: Int) {
            if (ids.size < MAX_SEQ_LEN) {
                ids.add(id)
                types.add(type)
            }
        }

        append(clsId, 0)
        for (t in prevTokens) {
            if (ids.size >= MAX_SEQ_LEN - 3) break
            append(t, 0)
        }
        append(sepId, 0)
        for (t in quoteTokens) {
            if (ids.size >= MAX_SEQ_LEN - 2) break
            append(t, 1)
        }
        append(sepId, 1)
        for (t in nextTokens) {
            if (ids.size >= MAX_SEQ_LEN - 1) break
            append(t, 1)
        }
        append(sepId, 1)

        val n = ids.size
        return EncodedInput(
            inputIds = LongArray(n) { ids[it].toLong() },
            attentionMask = LongArray(n) { 1L },
            tokenTypeIds = LongArray(n) { types[it].toLong() },
        )
    }

    internal fun tokenizeSegment(text: String): List<Int> {
        if (text.isBlank()) return emptyList()
        val out = ArrayList<Int>(text.length)
        val asciiBuf = StringBuilder()

        fun flushAscii() {
            if (asciiBuf.isEmpty()) return
            val word = asciiBuf.toString().lowercase()
            asciiBuf.setLength(0)
            wordPieceSplit(word, out)
        }

        for (ch in text) {
            when {
                ch.isWhitespace() -> flushAscii()
                isCjkOrPunct(ch) -> {
                    flushAscii()
                    out.add(vocab[ch.toString()] ?: unkId)
                }
                else -> asciiBuf.append(ch)
            }
        }
        flushAscii()
        return out
    }

    private fun wordPieceSplit(word: String, out: MutableList<Int>) {
        if (word.length > 64) {
            out.add(unkId)
            return
        }
        var start = 0
        val subTokens = ArrayList<Int>(4)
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
                out.add(unkId)
                return
            }
            subTokens.add(matchedId)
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
