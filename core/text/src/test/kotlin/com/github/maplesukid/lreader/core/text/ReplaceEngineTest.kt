package com.github.maplesukid.lreader.core.text

import com.github.maplesukid.lreader.core.model.settings.ReplaceRule
import com.github.maplesukid.lreader.core.model.settings.ReplaceScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ReplaceEngineTest {

    @Test
    fun `applies only matching scope`() {
        val rules = listOf(
            ReplaceRule(name = "display", pattern = "广告", replacement = "", scope = ReplaceScope.DISPLAY),
            ReplaceRule(name = "index", pattern = "索引", replacement = "", scope = ReplaceScope.INDEX),
        )

        assertEquals("正文", ReplaceEngine.apply("广告正文", ReplaceScope.DISPLAY, rules))
        assertEquals("广告正文", ReplaceEngine.apply("广告正文", ReplaceScope.INDEX, rules))
    }

    @Test
    fun `version is stable and empty rules are zero`() {
        assertEquals("0", ReplaceEngine.version(emptyList()))
        val rules = ReplaceEngine.defaults()
        assertEquals(ReplaceEngine.version(rules), ReplaceEngine.version(rules))
        assertNotEquals("0", ReplaceEngine.version(rules))
    }
}
