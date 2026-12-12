package com.github.maplesukid.lreader.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioPrefetchPolicyTest {

    private val policy = AudioPrefetchPolicy()

    @Test
    fun `向后预取不包含当前章与已就绪章`() {
        val next = policy.nextChapters(
            currentChapter = 3,
            chapterCount = 10,
            ahead = 3,
            alreadyReady = setOf(5),
        )

        assertEquals(listOf(4, 6), next)
    }

    @Test
    fun `预取不越过最后一章`() {
        val next = policy.nextChapters(
            currentChapter = 8,
            chapterCount = 10,
            ahead = 5,
            alreadyReady = emptySet(),
        )

        assertEquals(listOf(9), next)
    }

    @Test
    fun `非法输入返回空`() {
        assertTrue(policy.nextChapters(-1, 10, 3, emptySet()).isEmpty())
        assertTrue(policy.nextChapters(0, 0, 3, emptySet()).isEmpty())
        assertTrue(policy.nextChapters(0, 10, 0, emptySet()).isEmpty())
    }
}
