package com.github.maplesukid.lreader.hearbook

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.github.maplesukid.lreader.hearbook.audio.AudioTaskManager

class AudioTaskManagerTest {

    @Test
    fun priorityOrderWinsOverRequestOrder() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val ran = mutableListOf<Int>()
        val manager = AudioTaskManager(this, { true }, { ch, _ ->
            if (ch == 9) gate.await()
            ran += ch
        })

        // 先用一个被卡住的任务占住 worker，再按反优先级入队
        manager.request(9, AudioTaskManager.Prio.HIGH)
        delay(50)
        manager.request(2, AudioTaskManager.Prio.LOW)
        manager.request(3, AudioTaskManager.Prio.NORMAL)

        gate.complete(Unit)
        withTimeout(2_000) { while (ran.size < 3) delay(10) }
        assertEquals(listOf(9, 3, 2), ran)
    }

    @Test
    fun samePriorityRunsSmallerChapterFirst() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val ran = mutableListOf<Int>()
        val manager = AudioTaskManager(this, { true }, { ch, _ ->
            if (ch == 9) gate.await()
            ran += ch
        })

        manager.request(9, AudioTaskManager.Prio.NORMAL)
        delay(50)
        manager.request(5, AudioTaskManager.Prio.NORMAL)
        manager.request(4, AudioTaskManager.Prio.NORMAL)

        gate.complete(Unit)
        withTimeout(2_000) { while (ran.size < 3) delay(10) }
        assertEquals(listOf(9, 4, 5), ran)
    }

    @Test
    fun invalidateDropsQueuedAndBumpsGeneration() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val manager = AudioTaskManager(this, { true }, { _, _ ->
            started.complete(Unit)
            gate.await()
        })

        manager.request(1, AudioTaskManager.Prio.HIGH)
        withTimeout(2_000) { started.await() }

        manager.request(2, AudioTaskManager.Prio.HIGH)
        assertTrue(manager.contains(2))

        manager.invalidate()
        gate.complete(Unit)
        delay(100)

        assertFalse(manager.contains(2))
        assertEquals(1, manager.generation())
    }

    @Test
    fun shouldAbortAfterInvalidate() {
        val manager = AudioTaskManager(
            kotlinx.coroutines.GlobalScope,
            { false },
            { _, _ -> },
        )
        val gen = manager.generation()
        manager.invalidate()
        assertTrue("会话已重置，旧代次必须退出", manager.shouldAbort(gen, 0, 0))
        assertFalse("新代次不应退出", manager.shouldAbort(manager.generation(), 0, 0))
    }
}
