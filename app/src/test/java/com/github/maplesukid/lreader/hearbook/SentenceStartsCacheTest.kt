package com.github.maplesukid.lreader.hearbook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.math.PI
import kotlin.math.sin
import com.github.maplesukid.lreader.hearbook.audio.SentenceStartsCache
import com.github.maplesukid.lreader.hearbook.audio.WavUtils

/**
 * 句起点缓存：纯文件/内存逻辑，不需要 Robolectric。
 * - computeForChapter 从组 wav 算出每组起点；
 * - 命中直接返回，不再碰盘；失效/淘汰按预期工作。
 */
class SentenceStartsCacheTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val sr = 16_000

    private fun burst(vararg parts: Pair<Double, Boolean>): ByteArray {
        val out = mutableListOf<Byte>()
        for ((sec, voiced) in parts) {
            val n = (sr * sec).toInt()
            for (i in 0 until n) {
                val v = if (voiced) (10_000 * sin(2 * PI * 440 * i / sr)).toInt() else 0
                out.add((v and 0xFF).toByte())
                out.add(((v shr 8) and 0xFF).toByte())
            }
        }
        return out.toByteArray()
    }

    private fun groupFile(pcm: ByteArray): File {
        val f = File.createTempFile("grp", ".wav", tmp.root)
        WavUtils.writeWav(f, pcm, sr)
        return f
    }

    /** 两组、每组两句：0.3s 话 + 0.4s 停顿 */
    private fun twoGroups(): Pair<List<File>, List<IntRange>> {
        val one = burst(0.3 to true, 0.4 to false, 0.3 to true)
        val files = listOf(groupFile(one), groupFile(one))
        return files to listOf(0..1, 2..3)
    }

    @Test
    fun computeFindsStartsPerGroup() {
        val (files, ranges) = twoGroups()
        val got = SentenceStartsCache.computeForChapter({ files.getOrNull(it) }, ranges)
        assertEquals(setOf(0, 1), got.keys)
        for (g in 0..1) {
            val starts = got[g]!!
            assertEquals(2, starts.size)
            assertTrue("g$g s0=${starts[0]}", starts[0] in -40..40)
            assertTrue("g$g s1=${starts[1]}", starts[1] in 660..740)
        }
    }

    @Test
    fun missingGroupFileIsSkipped() {
        val (files, ranges) = twoGroups()
        files[1].delete()
        val got = SentenceStartsCache.computeForChapter({ files.getOrNull(it) }, ranges)
        assertEquals(setOf(0), got.keys)
    }

    @Test
    fun cacheHitDoesNotTouchDisk() {
        val cache = SentenceStartsCache()
        val (files, ranges) = twoGroups()
        val computed = SentenceStartsCache.computeForChapter({ files.getOrNull(it) }, ranges)
        assertTrue(computed.isNotEmpty())
        cache.put("b1", 3, "sigA", computed)

        // 删掉源文件：命中缓存就不该再读盘，照样返回上次的结果
        files.forEach { it.delete() }
        val hit = cache.get("b1", 3, "sigA")
        assertNotNull(hit)
        assertEquals(computed.keys, hit!!.keys)
        assertTrue(hit[0]!!.contentEquals(computed[0]!!))
    }

    @Test
    fun differentSigIsMiss() {
        val cache = SentenceStartsCache()
        cache.put("b1", 3, "sigA", mapOf(0 to intArrayOf(0, 700)))
        assertNull(cache.get("b1", 3, "sigB"))
        assertNotNull(cache.get("b1", 3, "sigA"))
    }

    @Test
    fun invalidateDropsOnlyThatChapter() {
        val cache = SentenceStartsCache()
        cache.put("b1", 3, "sigA", mapOf(0 to intArrayOf(0)))
        cache.put("b1", 4, "sigA", mapOf(0 to intArrayOf(0)))
        cache.put("b2", 3, "sigA", mapOf(0 to intArrayOf(0)))
        cache.invalidate("b1", 3)
        assertNull(cache.get("b1", 3, "sigA"))
        assertNotNull(cache.get("b1", 4, "sigA"))
        assertNotNull(cache.get("b2", 3, "sigA"))
    }

    @Test
    fun lruEvictsOldest() {
        val cache = SentenceStartsCache(maxChapters = 2)
        cache.put("b1", 1, "s", mapOf(0 to intArrayOf(0)))
        cache.put("b1", 2, "s", mapOf(0 to intArrayOf(0)))
        cache.put("b1", 3, "s", mapOf(0 to intArrayOf(0)))
        assertNull(cache.get("b1", 1, "s"))
        assertNotNull(cache.get("b1", 2, "s"))
        assertNotNull(cache.get("b1", 3, "s"))
    }
}
