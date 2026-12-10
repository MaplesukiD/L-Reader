package com.github.maplesukid.lreader.hearbook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.github.maplesukid.lreader.hearbook.data.BatchQueue

class BatchQueueTest {

    @Test
    fun enqueueAndDrainInOrder() {
        val q = BatchQueue()
        q.enqueue(listOf("u1" to "a.txt", "u2" to "b.txt"))
        assertEquals("u1", q.nextPending()!!.key)
        q.nextPending()!!.status = BatchQueue.Status.GENERATING
        // GENERATING 中的不算待处理：下一个是 u2
        assertEquals("u2", q.nextPending()!!.key)
        q.items[1].status = BatchQueue.Status.DONE
        q.items[0].status = BatchQueue.Status.DONE
        assertNull(q.nextPending())
        assertEquals(2, q.doneCount)
        assertEquals(0, q.failedCount)
    }

    @Test
    fun cancelSkipsRemaining() {
        val q = BatchQueue()
        q.enqueue(listOf("u1" to "a.txt", "u2" to "b.txt", "u3" to "c.txt"))
        q.nextPending()!!.status = BatchQueue.Status.GENERATING
        q.cancelRest()
        assertNull("取消后不再给新任务", q.nextPending())
        assertEquals(BatchQueue.Status.SKIPPED, q.items[1].status)
        assertEquals(BatchQueue.Status.SKIPPED, q.items[2].status)
        assertEquals(BatchQueue.Status.GENERATING, q.items[0].status)
    }

    @Test
    fun clearResets() {
        val q = BatchQueue()
        q.enqueue(listOf("u1" to "a.txt"))
        q.cancelRest()
        q.clear()
        assertTrue(q.items.isEmpty())
        assertEquals(0, q.doneCount)
    }
}
