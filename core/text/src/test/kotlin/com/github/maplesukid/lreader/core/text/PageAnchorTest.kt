package com.github.maplesukid.lreader.core.text

import org.junit.Assert.assertEquals
import org.junit.Test

class PageAnchorTest {

    @Test
    fun `命中所在页`() {
        val pages = listOf(listOf(0..2), listOf(3..5), listOf(6..8))
        assertEquals(1, pageIndexForSentence(pages, 4))
    }

    @Test
    fun `句号越界回退首页`() {
        val pages = listOf(listOf(0..2), listOf(3..5))
        assertEquals(0, pageIndexForSentence(pages, 99))
        assertEquals(0, pageIndexForSentence(emptyList(), 1))
    }
}
