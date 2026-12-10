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
}
