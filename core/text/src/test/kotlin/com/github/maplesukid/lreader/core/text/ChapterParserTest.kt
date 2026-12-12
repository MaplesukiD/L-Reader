package com.github.maplesukid.lreader.core.text

import org.junit.Assert.assertEquals
import org.junit.Test

class ChapterParserTest {

    @Test
    fun `sentence starts include separators`() {
        val parsed = ChapterParser.parse(
            title = "第一章",
            content = "第一段。\n第二段。",
            firstMax = 50,
            restMax = 100,
        )

        assertEquals(listOf("第一段。", "第二段。"), parsed.sentences)
        assertEquals(0, parsed.sentenceStarts[0])
        assertEquals(5, parsed.sentenceStarts[1])
    }
}
