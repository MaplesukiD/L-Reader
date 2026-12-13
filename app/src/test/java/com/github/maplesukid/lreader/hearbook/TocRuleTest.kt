package com.github.maplesukid.lreader.hearbook

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.github.maplesukid.lreader.hearbook.data.TxtParser

/**
 * 分章规则库：30 个真实样本。断言新默认组（web）全对，
 * 并且新增强的体裁老"标准"组认不出（这就是"高于现版本"的证据）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TocRuleTest {

    private val web = TxtParser.defaultTocGroup()
    private val standard = TxtParser.groupFor(TxtParser.ChapterRules.STANDARD)

    // 20 个真标题：新默认组必须全认
    private val titles = listOf(
        "第一章 启程",
        "第十二回 夜谈",
        "第十回：夜谈",
        "第12章 关于某某的说明（求月票）",
        "Chapter 3 The Road",
        "序章",
        "楔子",
        "番外 一",
        "终章·告别",
        "后记",
        // 老"标准"认不出的新体裁（下面单独断言老组不认）
        "【第一章】风起青萍",
        "【第十二章】大战",
        "《序章》世界线",
        "Chapter 12: The Return",
        "Prologue",
        "EPILOGUE",
        "No.12 夜袭",
        "12、风起",
        "三、转折",
        "序言",
    )

    // 10 段正文：一个都不能误判
    private val prose = listOf(
        "他在山路上走着，心想明天会更好。",
        "第三节课我们讲函数的极限。",
        "第一回合结束后，他退到墙角。",
        "第五节的内容明天再讲。",
        "第12章 关于某某的说明，后面还有一大段正文内容。",
        "他推开门走了进去。",
        "“你好。”她说。",
        "第一章" + "很长的标题".repeat(20),
        "Chapter这个词出现在正文开头但没有数字。",
        "No. 这只是一个缩写开头。",
    )

    @Test
    fun webGroupMatchesAllRealTitles() {
        for (t in titles) {
            assertTrue("应认出标题：$t", TxtParser.isChapterTitle(t, web))
        }
    }

    @Test
    fun webGroupRejectsAllProse() {
        for (p in prose) {
            assertFalse("误伤正文：$p", TxtParser.isChapterTitle(p, web))
        }
    }

    @Test
    fun improvementsOverStandard() {
        // 老"标准"认不出的，新默认组认得出（Chapter 12 两边都认，不算）
        val onlyWeb = listOf(
            "【第一章】风起青萍",
            "【第十二章】大战",
            "《序章》世界线",
            "Prologue",
            "EPILOGUE",
            "No.12 夜袭",
            "12、风起",
            "三、转折",
            "序言",
        )
        for (t in onlyWeb) {
            assertFalse("老标准本就不该认：$t", TxtParser.isChapterTitle(t, standard))
            assertTrue("新默认组应认：$t", TxtParser.isChapterTitle(t, web))
        }
        // 老标准能认的，新组一个不少
        val both = titles - onlyWeb.toSet()
        for (t in both) {
            assertTrue("老标准认：$t", TxtParser.isChapterTitle(t, standard))
            assertTrue("新组也认：$t", TxtParser.isChapterTitle(t, web))
        }
    }

    @Test
    fun assetLibraryMatchesBuiltin() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val json = ctx.assets.open("toc_rules.json").use { it.readBytes().toString(Charsets.UTF_8) }
        val parsed = TxtParser.parseTocGroups(json)
        assertEquals(TxtParser.builtinTocGroups.map { it.id }, parsed.map { it.id })
        // 逐组逐正则比对：json 与内置同源，改了一边必须改另一边
        for (b in TxtParser.builtinTocGroups) {
            val p = parsed.first { it.id == b.id }
            assertEquals(b.name, p.name)
            assertEquals(b.patterns, p.patterns)
        }
        // 坏输入不炸，返回空
        assertTrue(TxtParser.parseTocGroups("not json").isEmpty())
        assertTrue(TxtParser.parseTocGroups("{\"groups\": []}").isEmpty())
    }

    @Test
    fun splitChaptersRespectsGroup() {
        val text = "1. 开场\n内容一\n\n2. 转折\n内容二\n"
        // 数字组按数字切
        val numbered = TxtParser.splitChapters(text, TxtParser.groupFor(TxtParser.ChapterRules.NUMBERED))
        assertEquals(2, numbered.size)
        // 纯标准组不认数字体：整坨成一章
        val std = TxtParser.splitChapters(text, TxtParser.groupFor(TxtParser.ChapterRules.STANDARD))
        assertEquals(1, std.size)
        // 新默认组认数字体
        assertEquals(2, TxtParser.splitChapters(text, web).size)
    }

    @Test
    fun rejectsQuotedProseAndEmbeddedNumberLists() {
        assertFalse(TxtParser.isChapterTitle("1. 孤独的美食家。「十足。」", web))
        assertFalse(TxtParser.isChapterTitle("2. 因为这家伙电脑啊电器啊全都坏了，人生变得很艰难。俗称「格雷姆林。」", web))
        assertFalse(TxtParser.isChapterTitle("5. 「教程精灵。」", web))
        assertTrue(TxtParser.isChapterTitle("77.晋升者（I）", web))
        assertTrue(TxtParser.isChapterTitle("79.提问者（I）", web))

        // 即使正文里的编号项不带句末标点，在 79 -> [1, 2, 5] -> 80 序列中也要被序列去噪拦掉
        val text = """
            77.晋升者（I）
            正文一。
            78.晋升者（II）
            正文二。
            79.提问者（I）
            1. 孤独的美食家
            2. 格雷姆林
            5. 教程精灵
            正文三。
            80.提问者（II）
            正文四。
        """.trimIndent()
        val chapters = TxtParser.splitChapters(text, web)
        assertEquals(
            listOf("77.晋升者（I）", "78.晋升者（II）", "79.提问者（I）", "80.提问者（II）"),
            chapters.map { it.title },
        )

        // 主导格式为显式第X章时，自动屏蔽正文里的裸数字/中文编号及「第一部分」等伪章
        assertFalse(TxtParser.isChapterTitle("第一部分说明", web))
        assertFalse(TxtParser.isChapterTitle("第一集合体", web))
        val explicitBook = buildString {
            for (i in 1..6) {
                append("第${i}章 章节${i}\n")
                append("1. 无标点条目甲\n2. 无标点条目乙\n一、小节说明\n")
                append("正文内容展开。\n")
            }
        }
        val explicitChapters = TxtParser.splitChapters(explicitBook, web)
        assertEquals(6, explicitChapters.size)
        assertTrue(explicitChapters.first().content.contains("1. 无标点条目甲"))
    }

    @Test
    fun scanReportsPreambleBeforeFirstTitle() {
        // 首个标题之前有正文 → 会多出一章「前言」，预览计划必须跟着补第 0 行
        val withPreamble = "作者：某某\n简介：这是开头的说明文字。\n第一章 启程\n正文一。\n"
        val s1 = TxtParser.scanChapters(withPreamble.lineSequence(), web)
        assertTrue(s1.hasPreamble)
        assertEquals(listOf("第一章 启程"), s1.titles)
        // 纯函数口径：splitChapters 确实把这段收成「前言」章
        assertEquals(listOf("前言", "第一章 启程"), TxtParser.splitChapters(withPreamble, web).map { it.title })

        // 第一行就是标题 → 没有前言
        val noPreamble = "第一章 启程\n正文一。\n第二章 深入\n正文二。\n"
        val s2 = TxtParser.scanChapters(noPreamble.lineSequence(), web)
        assertFalse(s2.hasPreamble)
        assertEquals(listOf("第一章 启程", "第二章 深入"), s2.titles)

        // 开头的空白行不算前言
        assertFalse(TxtParser.scanChapters("\n\n第一章 启程\n正文。\n".lineSequence(), web).hasPreamble)

        // 整本没有标题：整本都是前言（splitChapters 收成单独一章）
        val noTitles = "只有正文，没有任何章节标题。\n还有一行。\n"
        assertTrue(TxtParser.scanChapters(noTitles.lineSequence(), web).hasPreamble)
        assertEquals(listOf("前言"), TxtParser.splitChapters(noTitles, web).map { it.title })

        // 首行是被序号去噪丢掉的候选（裸数字列表）：它照样落进正文，仍会多出一章前言
        val droppedFirst = buildString {
            append("1. 无标点条目甲\n")
            for (i in 1..6) append("第${i}章 章节${i}\n正文${i}。\n")
        }
        val s3 = TxtParser.scanChapters(droppedFirst.lineSequence(), web)
        assertTrue(s3.hasPreamble)
        assertEquals(6, s3.titles.size)
        assertEquals("前言", TxtParser.splitChapters(droppedFirst, web).first().title)
    }
}
