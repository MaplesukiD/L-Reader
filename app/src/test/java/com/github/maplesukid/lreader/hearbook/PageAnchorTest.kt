package com.github.maplesukid.lreader.hearbook

import org.junit.Assert.assertEquals
import org.junit.Test
import com.github.maplesukid.lreader.hearbook.reader.pageIndexForSentence

class PageAnchorTest {

    private val pages = listOf(listOf(0..9), listOf(10..14, 15..19), listOf(20..29))

    @Test
    fun findsPageContainingSentence() {
        assertEquals(0, pageIndexForSentence(pages, 0))
        assertEquals(1, pageIndexForSentence(pages, 10))
        assertEquals(2, pageIndexForSentence(pages, 29))
        assertEquals(1, pageIndexForSentence(pages, 15))
    }

    @Test
    fun missingSentenceFallsBackToFirstPage() {
        assertEquals(0, pageIndexForSentence(pages, -1))
        assertEquals(0, pageIndexForSentence(pages, 99))
    }

    @Test
    fun emptyPagesFallBackToZero() {
        assertEquals(0, pageIndexForSentence(emptyList(), 5))
    }
}
