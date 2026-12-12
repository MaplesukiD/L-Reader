package com.github.maplesukid.lreader.core.text

import com.github.maplesukid.lreader.core.model.annotation.TextRange

/**
 * 选区与标注的坐标换算：段落内字符偏移 ↔ 句子坐标。
 *
 * 正文按“段落 = 若干句拼接”渲染，选区以（段落, 段内字符偏移）表示；
 * 标注以（句号, 句内偏移）持久化。所有换算都是纯函数，便于单测。
 */
object RangeMath {

    /** 段内位置：段落下标 + 段内字符偏移。 */
    data class Pos(val paragraph: Int, val char: Int) : Comparable<Pos> {
        override fun compareTo(other: Pos): Int =
            if (paragraph != other.paragraph) paragraph - other.paragraph else char - other.char
    }

    /** 一段（若干句）的字符总长。 */
    fun paragraphLength(paragraph: IntRange, sentences: List<String>): Int =
        paragraph.sumOf { sentences.getOrNull(it)?.length ?: 0 }

    /** 一句话在某段里的段内起始偏移。 */
    fun sentenceOffsets(paragraph: IntRange, sentences: List<String>): Map<Int, Int> {
        var acc = 0
        val out = LinkedHashMap<Int, Int>()
        for (si in paragraph) {
            out[si] = acc
            acc += sentences.getOrNull(si)?.length ?: 0
        }
        return out
    }

    /** 句号 → （段落下标, 段内偏移）。 */
    fun sentenceToParagraphPos(paras: List<IntRange>, sentences: List<String>): Map<Int, Pair<Int, Int>> {
        val out = HashMap<Int, Pair<Int, Int>>()
        paras.forEachIndexed { pi, range ->
            sentenceOffsets(range, sentences).forEach { (si, off) -> out[si] = pi to off }
        }
        return out
    }

    /** 段内（段落, 偏移）→ 全局句号；偏移落在段尾时归到最后一句。 */
    fun sentenceIndexAt(
        paraIdx: Int,
        absChar: Int,
        paras: List<IntRange>,
        sentences: List<String>,
    ): Int {
        val range = paras.getOrNull(paraIdx) ?: return 0
        var acc = 0
        for (si in range) {
            val len = sentences.getOrNull(si)?.length ?: 0
            if (absChar < acc + len) return si
            acc += len
        }
        return range.last
    }

    /**
     * 长按位置 → 默认选区：整句（首尾不同，避免起止角标重叠成 0 字选区）。
     */
    fun sentenceSelectionAt(
        paraIdx: Int,
        absChar: Int,
        paras: List<IntRange>,
        sentences: List<String>,
    ): Pair<Pos, Pos> {
        val range = paras.getOrNull(paraIdx)
            ?: return Pos(paraIdx, absChar) to Pos(paraIdx, absChar + 1)
        var acc = 0
        for (si in range) {
            val len = sentences.getOrNull(si)?.length ?: 0
            if (absChar < acc + len || si == range.last) {
                val from = acc
                val to = acc + len
                if (to <= from) break
                return Pos(paraIdx, from) to Pos(paraIdx, to)
            }
            acc += len
        }
        val length = paragraphLength(range, sentences)
        val from = absChar.coerceIn(0, (length - 1).coerceAtLeast(0))
        val to = (from + 1).coerceAtMost(length)
        return Pos(paraIdx, from) to Pos(paraIdx, to)
    }

    /**
     * 选区 `[start, end)` 覆盖的（段落下标, 段内字符半开区间）列表。
     * 选区高亮与划线渲染共用这一份结果。
     */
    fun posRangesInParas(
        start: Pos,
        end: Pos,
        paras: List<IntRange>,
        sentences: List<String>,
    ): List<Pair<Int, IntRange>> {
        val (lo, hi) = if (start <= end) start to end else end to start
        val ps = lo.paragraph
        val pe = hi.paragraph
        if (ps !in paras.indices || pe !in paras.indices) return emptyList()
        if (ps == pe) {
            val length = paragraphLength(paras[ps], sentences)
            val from = minOf(lo.char, hi.char).coerceAtLeast(0)
            val to = maxOf(lo.char, hi.char).coerceAtMost(length)
            return if (to > from) listOf(ps to (from until to)) else emptyList()
        }
        val out = mutableListOf<Pair<Int, IntRange>>()
        val startLength = paragraphLength(paras[ps], sentences)
        val startFrom = lo.char.coerceIn(0, startLength)
        if (startLength > startFrom) out += ps to (startFrom until startLength)
        for (pi in (ps + 1) until pe) {
            val length = paragraphLength(paras[pi], sentences)
            if (length > 0) out += pi to (0 until length)
        }
        val endLength = paragraphLength(paras[pe], sentences)
        val endTo = hi.char.coerceIn(0, endLength)
        if (endTo > 0) out += pe to (0 until endTo)
        return out
    }

    /** 选区 → 持久化用的句子区间。 */
    fun toSentenceRange(
        chapterIndex: Int,
        start: Pos,
        end: Pos,
        paras: List<IntRange>,
        sentences: List<String>,
    ): TextRange {
        val (lo, hi) = if (start <= end) start to end else end to start
        val startSentence = sentenceIndexAt(lo.paragraph, lo.char, paras, sentences)
        val endSentence = sentenceIndexAt(hi.paragraph, hi.char, paras, sentences)
        val startOffset = sentenceOffsets(paras.getOrElse(lo.paragraph) { IntRange.EMPTY }, sentences)[startSentence] ?: 0
        val endOffset = sentenceOffsets(paras.getOrElse(hi.paragraph) { IntRange.EMPTY }, sentences)[endSentence] ?: 0
        return TextRange(
            chapterIndex = chapterIndex,
            startSentence = startSentence,
            startChar = (lo.char - startOffset).coerceAtLeast(0),
            endSentence = endSentence,
            endChar = (hi.char - endOffset).coerceAtLeast(0),
        )
    }

    /** 持久化的句子区间 → 段内字符区间（供划线渲染）。 */
    fun annotationToParagraphRanges(
        range: TextRange,
        paras: List<IntRange>,
        sentences: List<String>,
    ): List<Pair<Int, IntRange>> {
        val positions = sentenceToParagraphPos(paras, sentences)
        val startPos = positions[range.startSentence] ?: return emptyList()
        val endPos = positions[range.endSentence] ?: return emptyList()
        return posRangesInParas(
            start = Pos(startPos.first, startPos.second + range.startChar),
            end = Pos(endPos.first, endPos.second + range.endChar),
            paras = paras,
            sentences = sentences,
        )
    }
}
