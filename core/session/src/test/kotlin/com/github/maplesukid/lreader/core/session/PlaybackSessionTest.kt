package com.github.maplesukid.lreader.core.session

import com.github.maplesukid.lreader.core.model.book.BookId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSessionTest {

    @Test
    fun `bind 记录书与章并重置播放态`() {
        val session = PlaybackSession()

        session.bind(BookId("b1"), chapter = 2, signature = "sig", chapterCount = 9)

        assertEquals("b1", session.bookId)
        assertEquals(2, session.chapter)
        assertEquals(9, session.chapterCount)
        assertEquals("sig", session.signature)
        assertFalse(session.play.value.playing)
    }

    @Test
    fun `setChapterContent 保存排版所需输入`() {
        val session = PlaybackSession()

        session.setChapterContent(
            sentences = listOf("一", "二"),
            ranges = listOf(0..1),
            groupSize = 100,
            firstGroupSize = 50,
            prefetchAhead = 4,
            poolChapters = 8,
        )

        assertEquals(listOf("一", "二"), session.currentSentences)
        assertEquals(listOf(0..1), session.currentRanges)
        assertEquals(4, session.prefetchAhead)
        assertEquals(8, session.poolChapters)
    }

    @Test
    fun `没有装配协调器时控制命令安全退化为无操作`() {
        val session = PlaybackSession()

        session.togglePlayPause()
        session.nextChapter()
        session.previousChapter()
        session.setSpeed(1.5f)
        session.stopAll()

        assertFalse(session.play.value.playing)
        assertTrue(session.readyChapters.value.isEmpty())
        assertEquals(0, session.positionMs.value)
    }

    @Test
    fun `isChapterReady 依据已完成集合`() {
        val session = PlaybackSession()
        assertFalse(session.isChapterReady(0))
    }
}
