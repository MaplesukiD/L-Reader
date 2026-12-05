package com.github.maplesukid.lreader.hearbook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 整本生成 worker 的纯决策逻辑：不碰 WorkManager/Android，用普通 JUnit 覆盖。
 * （真正的逐章调度走 GenerationScheduler，已有单测与集成覆盖。）
 */
class GenerateAllWorkerTest {

    @Test
    fun nextChaptersSkipsReadyAndHot() {
        val got = GenerateAllWorker.nextChaptersToGenerate(
            total = 10,
            ready = setOf(0, 1, 2, 5),
            hot = setOf(3, 4),
        )
        assertEquals(listOf(6, 7, 8, 9), got)
    }

    @Test
    fun nextChaptersEmptyWhenAllReady() {
        assertTrue(
            GenerateAllWorker.nextChaptersToGenerate(
                total = 3,
                ready = setOf(0, 1, 2),
                hot = emptySet(),
            ).isEmpty(),
        )
    }

    @Test
    fun hotChaptersCoverCurrentAndNextTwo() {
        assertTrue(GenerateAllWorker.isHotChapter(5, 5))
        assertTrue(GenerateAllWorker.isHotChapter(7, 5))
        assertFalse(GenerateAllWorker.isHotChapter(8, 5))
        assertFalse(GenerateAllWorker.isHotChapter(4, 5))
        // 没开书（curCh = -1）时全都不热，worker 全量跑
        assertFalse(GenerateAllWorker.isHotChapter(0, -1))
    }
}
