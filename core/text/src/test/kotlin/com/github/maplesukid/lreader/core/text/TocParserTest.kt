package com.github.maplesukid.lreader.core.text

import org.junit.Assert.assertEquals
import org.junit.Test

class TocParserTest {

    @Test
    fun `splits standard chapter titles`() {
        val chapters = TocParser.splitChapters(
            "第一章 开始\n正文一。\n第二章 继续\n正文二。",
            TocParser.defaultTocGroup(),
        )

        assertEquals(2, chapters.size)
        assertEquals("第一章 开始", chapters[0].title)
        assertEquals("正文一。", chapters[0].content)
        assertEquals("第二章 继续", chapters[1].title)
        assertEquals("正文二。", chapters[1].content)
    }
}
