package com.github.maplesukid.lreader.hearbook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.github.maplesukid.lreader.hearbook.data.ReplaceRule
import com.github.maplesukid.lreader.hearbook.data.ReplaceRules

class ReplaceRulesTest {

    private fun rule(
        pattern: String,
        replacement: String = "",
        scope: String = ReplaceRules.SCOPE_ALL,
        enabled: Boolean = true,
        sort: Int = 0,
        id: Long = 0L,
    ) = ReplaceRule(id = id, name = "t", pattern = pattern, replacement = replacement, scope = scope, enabled = enabled, sort = sort)

    @Test
    fun emptyRulesReturnInputUnchanged() {
        assertEquals("正文。", ReplaceRules.apply("正文。", ReplaceRules.SCOPE_DISPLAY, emptyList()))
    }

    @Test
    fun disabledRulesAreSkipped() {
        val out = ReplaceRules.apply("aaa", ReplaceRules.SCOPE_ALL, listOf(rule("a", "b", enabled = false)))
        assertEquals("aaa", out)
    }

    @Test
    fun scopeFiltering() {
        val rules = listOf(
            rule("显", "X", scope = ReplaceRules.SCOPE_DISPLAY),
            rule("索", "Y", scope = ReplaceRules.SCOPE_INDEX),
            rule("全", "Z", scope = ReplaceRules.SCOPE_ALL),
        )
        // display 口径：display + all 生效，index 的不生效
        assertEquals("X文Z文", ReplaceRules.apply("显文全文", ReplaceRules.SCOPE_DISPLAY, rules))
        // index 口径：index + all 生效（全→Z 是 SCOPE_ALL，index 口径下也会生效）
        assertEquals("文YZ文", ReplaceRules.apply("文索全文", ReplaceRules.SCOPE_INDEX, rules))
    }

    @Test
    fun sortOrderMatters() {
        val rules = listOf(
            rule("ab", "X", sort = 20),
            rule("a", "Y", sort = 10),
        )
        // sort 小的先执行：a→Y 后，ab 已不存在
        assertEquals("Yb", ReplaceRules.apply("ab", ReplaceRules.SCOPE_ALL, rules))
    }

    @Test
    fun invalidPatternValidation() {
        assertTrue(ReplaceRules.isValidPattern("a+"))
        assertFalse(ReplaceRules.isValidPattern("(unclosed"))
        assertTrue(ReplaceRules.isValidPattern(""))
    }

    @Test
    fun versionIgnoresDisabledAndEmpty() {
        assertEquals("0", ReplaceRules.version(emptyList()))
        assertEquals("0", ReplaceRules.version(listOf(rule("a", "b", enabled = false))))
        val v1 = ReplaceRules.version(listOf(rule("a", "b", id = 1), rule("c", "d", id = 2)))
        val v2 = ReplaceRules.version(listOf(rule("c", "d", id = 2), rule("a", "b", id = 1)))
        assertEquals("顺序不影响版本（按 sort/id 归一）", v1, v2)
        val v3 = ReplaceRules.version(listOf(rule("a", "B", id = 1), rule("c", "d", id = 2)))
        assertTrue("内容变了版本必须变", v1 != v3)
    }

    @Test
    fun defaultsAreSafe() {
        for (r in ReplaceRules.defaults()) {
            assertTrue("默认规则必须能编译：${r.name}", ReplaceRules.isValidPattern(r.pattern))
        }
        // 默认规则不吃正常正文
        val text = "第一章 启程\n\n他在山路上走着，心想明天会更好。\n\n“你好。”她说。\n"
        assertEquals(text, ReplaceRules.apply(text, ReplaceRules.SCOPE_DISPLAY, ReplaceRules.defaults()))
        // 广告行被删，空行被压缩
        val dirty = "正文第一行。\n本书首发于xx小说网，请支持正版。\n\n\n正文第二行。\n访问 https://x.y/z 看更多\n"
        val clean = ReplaceRules.apply(dirty, ReplaceRules.SCOPE_DISPLAY, ReplaceRules.defaults())
        assertFalse(clean.contains("首发"))
        assertFalse(clean.contains("https"))
        assertTrue(clean.contains("正文第一行"))
        assertTrue(clean.contains("正文第二行"))
    }
}
