package com.github.maplesukid.lreader.hearbook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingSessionTest {

    @Test
    fun beginOpenInvalidatesOlderGeneration() {
        val session = ReadingSession()
        val first = session.beginOpen()
        val second = session.beginOpen()

        assertFalse("旧代次应失效", session.isCurrentOpen(first))
        assertTrue("新代次有效", session.isCurrentOpen(second))
    }

    @Test
    fun anchorIsBoundToBook() {
        val session = ReadingSession()
        session.setAnchor("book-a", chapter = 3, sentence = 120)

        assertEquals(120, session.anchorFor("book-a", 3))
        assertNull("换书后不能读到上一本的锚点", session.anchorFor("book-b", 3))
        assertNull("换章后不匹配", session.anchorFor("book-a", 4))
    }

    @Test
    fun clearAnchorForgetsPosition() {
        val session = ReadingSession()
        session.setAnchor("book-a", 1, 9)
        session.clearAnchor()
        assertNull(session.anchorFor("book-a", 1))
    }

    @Test
    fun resetChapterClearsChapterState() {
        val session = ReadingSession()
        session.curCh = 7
        session.curSentences = listOf("a", "b")
        session.curRanges = listOf(0..1)
        session.resetChapter()

        assertEquals(-1, session.curCh)
        assertTrue(session.curSentences.isEmpty())
        assertTrue(session.curRanges.isEmpty())
    }
}
