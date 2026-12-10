package com.github.maplesukid.lreader.hearbook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.github.maplesukid.lreader.hearbook.audio.GenerateAllWorker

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
        assertTrue(GenerateAllWorker.isHotChapter(5, 5, 2))
        assertTrue(GenerateAllWorker.isHotChapter(7, 5, 2))
        assertFalse(GenerateAllWorker.isHotChapter(8, 5, 2))
        assertFalse(GenerateAllWorker.isHotChapter(4, 5, 2))
        // 没开书（curCh = -1）时全都不热，worker 全量跑
        assertFalse(GenerateAllWorker.isHotChapter(0, -1, 2))
    }

    @Test
    fun hotChaptersFollowPrefetchWindow() {
        // 前台预取按设置走（默认 5）：worker 让出整个窗口 + 1 章余量
        val ahead = 5 + 1
        assertTrue(GenerateAllWorker.isHotChapter(5, 5, ahead))
        assertTrue(GenerateAllWorker.isHotChapter(11, 5, ahead))
        assertFalse(GenerateAllWorker.isHotChapter(12, 5, ahead))
        assertFalse(GenerateAllWorker.isHotChapter(4, 5, ahead))
    }
}
