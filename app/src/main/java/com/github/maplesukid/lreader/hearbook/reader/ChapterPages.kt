package com.github.maplesukid.lreader.hearbook.reader

import java.util.concurrent.ConcurrentHashMap
import com.github.maplesukid.lreader.hearbook.data.ChapterMeta

/**
 * 章页数表：流式扩充的「已读 / 全书页数」。
 *
 * 做法（对齐 Legado / 番茄一类阅读 App 的流式页码，首次打开无等待）：
 *  - 每翻开一章，该章页数入表（分页本来就要算，顺手累计）；
 *  - 打开书籍时后台静默分页最前几章填表，不显示任何"计算中"；
 *  - 总页数 = 表中精确值 + 未入表章按「已入表章的平均每页字数」估算；
 *  - 用户往回翻也会补表 → 越读越准；排版参数变化清表重来。
 */
object ChapterPages {
    private val tables = ConcurrentHashMap<String, ConcurrentHashMap<Int, Int>>()

    fun pagesOf(bookId: String): Map<Int, Int> = tables[bookId] ?: emptyMap()

    fun has(bookId: String, chapter: Int): Boolean = tables[bookId]?.containsKey(chapter) == true

    fun put(bookId: String, chapter: Int, pages: Int) {
        if (pages <= 0) return
        tables.computeIfAbsent(bookId) { ConcurrentHashMap() }[chapter] = pages
    }

    fun clear(bookId: String) {
        tables.remove(bookId)
    }

    /**
     * 章区间 [from, to] 的页数：入表的章用精确值，未入表的按平均每页字数估算。
     * 一本书都还没读过时退化为"每章 1 页"的粗估，读几章后自动变准。
     */
    fun pagesBetween(bookId: String, chapters: List<ChapterMeta>, from: Int, to: Int): Int {
        if (from > to || chapters.isEmpty()) return 0
        val table = tables[bookId]
        var exactPages = 0
        var exactChars = 0L
        if (table != null) {
            for ((ch, p) in table) {
                val meta = chapters.getOrNull(ch) ?: continue
                exactPages += p
                exactChars += meta.chars
            }
        }
        val avgCharsPerPage =
            if (exactPages > 0) (exactChars.toDouble() / exactPages).coerceAtLeast(1.0) else 0.0
        var sum = 0
        for (i in from..to) {
            val meta = chapters.getOrNull(i) ?: continue
            val exact = table?.get(i)
            sum += when {
                exact != null -> exact
                avgCharsPerPage > 0 -> Math.ceil(meta.chars / avgCharsPerPage).toInt().coerceAtLeast(1)
                else -> 1
            }
        }
        return sum
    }
}
