package com.github.maplesukid.lreader.hearbook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.github.maplesukid.lreader.hearbook.data.ReadingProgress
import com.github.maplesukid.lreader.hearbook.data.TxtParser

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
    fun chapterTitleRejectsProseThatStartsWithNumberWords() {
        // 「第三节课」「第一回合」是正文，不能当章节
        assertFalse(TxtParser.isChapterTitle("第三节课我们讲函数的极限。"))
        assertFalse(TxtParser.isChapterTitle("第一回合结束后，他退到墙角。"))
        assertFalse(TxtParser.isChapterTitle("第五节的内容明天再讲。"))
        // 真正的节/回标题仍然认
        assertTrue(TxtParser.isChapterTitle("第三节 极限"))
        assertTrue(TxtParser.isChapterTitle("第十回：夜谈"))
    }

    @Test
    fun chapterTitleAllowsLongTitlesWithSuffix() {
        assertTrue(TxtParser.isChapterTitle("第12章 关于某某某的说明（求月票）"))
        // 但以句读结尾的长句不是标题
        assertFalse(TxtParser.isChapterTitle("第12章 关于某某某的说明，后面还有一大段正文内容。"))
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

    @Test
    fun chapterRulesLenientAcceptsNumberedTitles() {
        val std = TxtParser.ChapterRules.STANDARD
        val lenient = TxtParser.ChapterRules.LENIENT
        // 纯数字标题：标准不认，宽松认
        assertFalse(TxtParser.isChapterTitle("12 夜谈", std))
        assertTrue(TxtParser.isChapterTitle("12 夜谈", lenient))
        assertFalse(TxtParser.isChapterTitle("3.出发", std))
        assertTrue(TxtParser.isChapterTitle("3.出发", lenient))
        // 标准标题两种都认
        assertTrue(TxtParser.isChapterTitle("第十二章 夜谈", std))
        assertTrue(TxtParser.isChapterTitle("第十二章 夜谈", lenient))
        // 正文两种都不认
        assertFalse(TxtParser.isChapterTitle("他推开门走了进去。", lenient))
        assertFalse(TxtParser.isChapterTitle("第三节课我们讲函数的极限。", lenient))
    }

    @Test
    fun chapterRulesMajorOnlyDropsHuiJie() {
        val major = TxtParser.ChapterRules.MAJOR_ONLY
        assertTrue(TxtParser.isChapterTitle("第三卷 风起", major))
        assertTrue(TxtParser.isChapterTitle("第十章 夜谈", major))
        // 回/节在该规则下不算标题（误判多的书用这个）
        assertFalse(TxtParser.isChapterTitle("第十回：夜谈", major))
        assertFalse(TxtParser.isChapterTitle("第12节 归来", major))
    }

    @Test
    fun chapterRulesNumberedOnly() {
        val numbered = TxtParser.ChapterRules.NUMBERED
        assertTrue(TxtParser.isChapterTitle("1 开端", numbered))
        assertFalse(TxtParser.isChapterTitle("第一章 开端", numbered))
        assertFalse(TxtParser.isChapterTitle("序章", numbered))
    }

    @Test
    fun spaceForFtsSplitsCjkAndLowercases() {
        // 每个中文字符独立成 token，英文小写
        assertEquals("测 试 标 题", TxtParser.spaceForFts("测试标题"))
        assertEquals("abc12", TxtParser.spaceForFts("ABC12"))
        assertEquals("第 12 章", TxtParser.spaceForFts("第12章"))
        assertEquals("chapter 1 测 试", TxtParser.spaceForFts("Chapter 1 测试"))
    }

    @Test
    fun splitRoleSegmentsSeparatesNarrationAndDialog() {
        val segs = TxtParser.splitRoleSegments("他说：“你好。”然后走了。“再见。”")
        assertEquals(
            listOf(
                TxtParser.RoleSeg("他说：", false),
                TxtParser.RoleSeg("“你好。”", true),
                TxtParser.RoleSeg("然后走了。", false),
                TxtParser.RoleSeg("“再见。”", true),
            ),
            segs,
        )
    }

    @Test
    fun splitRoleSegmentsKeepsUnclosedQuote() {
        // 引号没闭合就延续到末尾（跨句子的长对白不断）
        val segs = TxtParser.splitRoleSegments("他说：“你好。")
        assertEquals(2, segs.size)
        assertEquals(false, segs[0].dialog)
        assertEquals(true, segs[1].dialog)
    }

    @Test
    fun splitRoleSegmentsHandlesAsciiQuotes() {
        val segs = TxtParser.splitRoleSegments("He said \"hi\" and left.")
        assertEquals(
            listOf(
                TxtParser.RoleSeg("He said ", false),
                TxtParser.RoleSeg("\"hi\"", true),
                TxtParser.RoleSeg(" and left.", false),
            ),
            segs,
        )
    }

    @Test
    fun sentenceDialogFlagsCarryAcrossSentences() {
        // 长对白被切成两句，后半句开头没有引号也要认出来
        val flags = TxtParser.sentenceDialogFlags(listOf("“第一句。", "第二句。”", "他走了。"))
        assertEquals(listOf(true, true, false), flags.toList())
    }

    @Test
    fun splitRangesBySpeakerKeepsOneVoicePerGroup() {
        val sents = listOf("旁白一句。", "“对白一句。”", "“对白二句。”", "旁白二句。")
        val ranges = listOf(0..3)
        val out = TxtParser.splitRangesBySpeaker(ranges, sents)
        assertEquals(listOf(0..0, 1..2, 3..3), out)
    }

    @Test
    fun bookProgressMath() {
        val chars = listOf(1000, 2000, 3000)
        // 第 2 章偏移 500：前面 1000 + 500
        assertEquals(1500, ReadingProgress.bookCharsRead(chars, 1, 500))
        assertEquals(1500f / 6000f, ReadingProgress.bookFraction(chars, 1, 500))
        // 反查：25% 落在第 2 章偏移 500
        assertEquals(1 to 500, ReadingProgress.locateBookPosition(chars, 0.25f))
        // 边界：0% 第一章开头，100% 最后一章末尾，不越界
        assertEquals(0 to 0, ReadingProgress.locateBookPosition(chars, 0f))
        assertEquals(2 to 3000, ReadingProgress.locateBookPosition(chars, 1f))
        assertEquals(0 to 0, ReadingProgress.locateBookPosition(emptyList(), 0.5f))
    }

    @Test
    fun sentenceAtOffsetFindsSentence() {
        val sents = listOf("甲。", "乙乙。", "丙丙丙。")
        assertEquals(0, ReadingProgress.sentenceAtOffset(sents, 0))
        assertEquals(1, ReadingProgress.sentenceAtOffset(sents, 2))
        assertEquals(2, ReadingProgress.sentenceAtOffset(sents, 5))
        assertEquals(2, ReadingProgress.sentenceAtOffset(sents, 9999))
        assertEquals(0, ReadingProgress.sentenceAtOffset(emptyList(), 10))
    }

    @Test
    fun buildFtsQueryMakesPhraseQuery() {
        // 中文按字拆成单 token，各自限定 text 列再 AND：
        // 老 SQLite 对"列限定 + 短语"有 bug 会返回 0 条，AND 链新老版本都正常
        assertEquals("text:测 AND text:试", TxtParser.buildFtsQuery("测试"))
        assertEquals("text:第 AND text:12 AND text:章", TxtParser.buildFtsQuery("第12章"))
        // MATCH 特殊字符去掉，不抛异常（* 删掉后 ab 是一个 token）
        assertEquals("text:ab", TxtParser.buildFtsQuery("a*b"))
        // AND/OR/NOT/NEAR 这些词会被当成操作符，必须过滤掉
        assertEquals("text:测 AND text:试", TxtParser.buildFtsQuery("测 AND 试"))
        // 空查询返回 null，调用方直接不搜
        assertEquals(null, TxtParser.buildFtsQuery("  "))
        assertEquals(null, TxtParser.buildFtsQuery("\"*\""))
    }
}
