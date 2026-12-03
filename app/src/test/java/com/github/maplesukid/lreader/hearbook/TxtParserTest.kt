package com.github.maplesukid.lreader.hearbook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TxtParserTest {

    @Test
    fun chapterTitleDetectsCommonFormats() {
        assertTrue(TxtParser.isChapterTitle("第一章 起点"))
        assertTrue(TxtParser.isChapterTitle("第12节 归来"))
        assertTrue(TxtParser.isChapterTitle("第十二回 夜谈"))
        assertTrue(TxtParser.isChapterTitle("Chapter 3 The Road"))
        assertTrue(TxtParser.isChapterTitle("序章"))
        assertTrue(TxtParser.isChapterTitle("番外 一"))
    }

    @Test
    fun chapterTitleRejectsBodyText() {
        assertFalse(TxtParser.isChapterTitle(""))
        assertFalse(TxtParser.isChapterTitle("他推开门走了进去。"))
        assertFalse(TxtParser.isChapterTitle("第一章" + "很长的标题".repeat(20)))
    }

    @Test
    fun splitChaptersGroupsLinesUnderTitles() {
        val text = """
            第一章 开端
            第一段内容。
            第二段内容。

            第二章 转折
            转折内容。
        """.trimIndent()
        val chapters = TxtParser.splitChapters(text)
        assertEquals(2, chapters.size)
        assertEquals("第一章 开端", chapters[0].title)
        assertEquals("第二章 转折", chapters[1].title)
        assertTrue(chapters[0].content.contains("第一段内容"))
        assertTrue(chapters[1].content.contains("转折内容"))
        assertEquals(0, chapters[0].index)
        assertEquals(1, chapters[1].index)
    }

    @Test
    fun splitChaptersKeepsPreambleAsUnnamedChapter() {
        val chapters = TxtParser.splitChapters("开头没有标题的一段。\n第一章 正文\n内容。")
        assertEquals(2, chapters.size)
        assertEquals("未命名", chapters[0].title)
    }

    @Test
    fun splitByParagraphMapsSentenceRanges() {
        val content = "第一句。第二句。\n第三句。"
        val (sentences, paras) = TxtParser.splitByParagraph(content)
        assertEquals(3, sentences.size)
        assertEquals(2, paras.size)
        assertEquals(0..1, paras[0])
        assertEquals(2..2, paras[1])
        assertEquals(0, TxtParser.paragraphIndexOf(paras, 0))
        assertEquals(1, TxtParser.paragraphIndexOf(paras, 2))
        assertEquals(-1, TxtParser.paragraphIndexOf(paras, 99))
    }

    @Test
    fun splitByParagraphBreaksLongSingleParagraph() {
        val content = (1..20).joinToString("") { "第${it}句。" }
        val (sentences, paras) = TxtParser.splitByParagraph(content)
        assertEquals(20, sentences.size)
        assertTrue("长单段应被兜底切段", paras.size > 1)
    }

    @Test
    fun splitSentencesKeepsPunctuation() {
        val sents = TxtParser.splitSentences("他说：“走吧。”她点头。")
        assertEquals(listOf("他说：“走吧。”", "她点头。"), sents)
    }

    @Test
    fun groupSentencesCoversAllWithoutOverlap() {
        val sents = listOf("a".repeat(50), "b".repeat(50), "c".repeat(50), "d".repeat(50))
        val groups = TxtParser.groupSentences(sents, maxChars = 120)
        assertEquals(0, groups.first().first)
        assertEquals(sents.lastIndex, groups.last().last)
        for (i in 1 until groups.size) {
            assertEquals(groups[i - 1].last + 1, groups[i].first)
        }
    }

    @Test
    fun adaptiveGroupingStartsSmallThenGrows() {
        val sents = (1..40).map { "字".repeat(30) }
        val groups = TxtParser.groupSentencesAdaptive(sents, firstMax = 60, restMax = 300)
        assertEquals(2, groups.first().count())
        assertTrue(groups.drop(1).all { it.count() <= 10 })
        assertEquals(sents.lastIndex, groups.last().last)
    }

    @Test
    fun groupIndexOf() {
        val groups = listOf(0..2, 3..5)
        assertEquals(0, TxtParser.groupIndexOf(groups, 1))
        assertEquals(1, TxtParser.groupIndexOf(groups, 4))
        assertEquals(1, TxtParser.groupIndexOf(groups, 99))
    }

    @Test
    fun stripBracketsRemovesAnnotations() {
        assertEquals("他笑了。", TxtParser.stripBrackets("他笑了（轻轻）。"))
        assertEquals("好", TxtParser.stripBrackets("好【注释】"))
        assertEquals("", TxtParser.stripBrackets("（全是注释）"))
    }

    @Test
    fun dialogDetection() {
        assertTrue(TxtParser.isDialog("“你来了。”"))
        assertTrue(TxtParser.isDialog("  「嗯」"))
        assertFalse(TxtParser.isDialog("他说道：“你来了。”"))
        assertFalse(TxtParser.isDialog(""))
    }
}
