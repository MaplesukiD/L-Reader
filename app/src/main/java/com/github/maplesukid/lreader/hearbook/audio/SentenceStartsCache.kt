package com.github.maplesukid.lreader.hearbook.audio

import java.io.File

/**
 * 句起点采样缓存：key = bookId|chapter|sig。
 *
 * 开章时的采样原来每开一次就全章重读 wav（几十 MB 的 IO + 能量扫描），
 * 现在第一次算完进 LRU（默认 8 章，value 只是每组几个 int，内存可忽略），
 * 同一章二次打开直接命中，不再碰盘。签名进 key：换音色/改规则后自动 miss 重算。
 * 线程安全：开章（IO）和预取预热（IO）可能并发命中同一章。
 */
class SentenceStartsCache(maxChapters: Int = 8) {

    private val max = maxChapters.coerceAtLeast(1)
    private val map = object : LinkedHashMap<String, Map<Int, IntArray>>(max, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Map<Int, IntArray>>): Boolean {
            return size > max
        }
    }

    @Synchronized
    fun get(bookId: String, chapter: Int, sig: String): Map<Int, IntArray>? =
        map[keyOf(bookId, chapter, sig)]

    @Synchronized
    fun put(bookId: String, chapter: Int, sig: String, value: Map<Int, IntArray>) {
        map[keyOf(bookId, chapter, sig)] = value
    }

    /** 某章的组被重写（损坏重合成/换规则）：缓存的采样已过期，删掉等下次打开重算 */
    @Synchronized
    fun invalidate(bookId: String, chapter: Int) {
        val prefix = "$bookId|$chapter|"
        val dead = map.keys.filter { it.startsWith(prefix) }
        for (k in dead) map.remove(k)
    }

    @Synchronized
    fun clear() = map.clear()

    companion object {
        fun keyOf(bookId: String, chapter: Int, sig: String) = "$bookId|$chapter|$sig"

        /**
         * 算一章的采样表：纯文件逻辑，不碰数据库/Audio。
         * groupFileAt 返回组文件（不存在返回 null 即跳过该组）；
         * ranges 是各组句区间；对不上的组不记入（调用方回退线性插值）。
         * persistedStartsAt 读合成时落盘的采样（M4A 没法从音频头扫出来，优先用它）。
         */
        fun computeForChapter(
            groupFileAt: (Int) -> File?,
            ranges: List<IntRange>,
            persistedStartsAt: (Int) -> IntArray? = { null },
        ): Map<Int, IntArray> {
            val out = HashMap<Int, IntArray>()
            for (g in ranges.indices) {
                val n = ranges[g].last - ranges[g].first + 1
                if (n <= 0) continue
                val f = groupFileAt(g) ?: continue
                if (!f.isFile) continue
                val saved = persistedStartsAt(g)
                if (saved != null && saved.size == n) {
                    out[g] = saved
                    continue
                }
                WavUtils.scanSentenceStarts(f, n)?.let { out[g] = it }
            }
            return out
        }
    }
}
