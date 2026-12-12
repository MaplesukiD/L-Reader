package com.github.maplesukid.lreader.core.text

import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingMathTest {

    @Test
    fun `locates book position`() {
        assertEquals(15, ReadingProgress.bookCharsRead(listOf(10, 10, 10), 1, 5))
        assertEquals(1 to 5, ReadingProgress.locateBookPosition(listOf(10, 10, 10), 0.5f))
        assertEquals(0 to 0, ReadingProgress.locateBookPosition(emptyList(), 0f))
    }
}
