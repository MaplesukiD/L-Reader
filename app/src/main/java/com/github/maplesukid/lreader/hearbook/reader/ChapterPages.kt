package com.github.maplesukid.lreader.hearbook.reader

import java.util.concurrent.ConcurrentHashMap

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
}
