package com.github.maplesukid.lreader.core.text

import com.github.maplesukid.lreader.core.model.annotation.TextRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RangeMathTest {

    // 两句一段 + 一句一段
    private val sentences = listOf("第一句。", "第二句。", "第三句。")
    private val paras = listOf(0..1, 2..2)

    @Test
    fun `段内位置换算句号`() {
        assertEquals(0, RangeMath.sentenceIndexAt(0, 0, paras, sentences))
        assertEquals(1, RangeMath.sentenceIndexAt(0, 4, paras, sentences))
        assertEquals(2, RangeMath.sentenceIndexAt(1, 0, paras, sentences))
    }

    @Test
    fun `长按位置默认选中整句`() {
        val inFirst = RangeMath.sentenceSelectionAt(0, 1, paras, sentences)
        assertEquals(RangeMath.Pos(0, 0), inFirst.first)
        assertEquals(RangeMath.Pos(0, 4), inFirst.second)

        val inSecond = RangeMath.sentenceSelectionAt(0, 5, paras, sentences)
        assertEquals(RangeMath.Pos(0, 4), inSecond.first)
        assertEquals(RangeMath.Pos(0, 8), inSecond.second)
    }

    @Test
    fun `跨段选区切出每段覆盖区间`() {
        val ranges = RangeMath.posRangesInParas(
            start = RangeMath.Pos(0, 3),
            end = RangeMath.Pos(1, 2),
            paras = paras,
            sentences = sentences,
        )
        assertEquals(listOf(0 to (3 until 8), 1 to (0 until 2)), ranges)
    }

    @Test
    fun `反向拖动手柄也能得到同样选区`() {
        val forward = RangeMath.posRangesInParas(RangeMath.Pos(0, 3), RangeMath.Pos(1, 2), paras, sentences)
        val backward = RangeMath.posRangesInParas(RangeMath.Pos(1, 2), RangeMath.Pos(0, 3), paras, sentences)
        assertEquals(forward, backward)
    }

    @Test
    fun `选区转句子区间并可反算回段内区间`() {
        val range = RangeMath.toSentenceRange(
            chapterIndex = 2,
            start = RangeMath.Pos(0, 0),
            end = RangeMath.Pos(0, 8),
            paras = paras,
            sentences = sentences,
        )
        assertEquals(TextRange(2, 0, 0, 1, 4), range)

        val back = RangeMath.annotationToParagraphRanges(range, paras, sentences)
        assertEquals(listOf(0 to (0 until 8)), back)
    }

    @Test
    fun `未命中句子的标注返回空`() {
        assertTrue(
            RangeMath.annotationToParagraphRanges(TextRange(0, 9, 0, 9, 1), paras, sentences).isEmpty(),
        )
    }
}
