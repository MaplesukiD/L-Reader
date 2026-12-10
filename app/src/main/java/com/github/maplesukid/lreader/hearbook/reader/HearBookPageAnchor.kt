package com.github.maplesukid.lreader.hearbook.reader

/**
 * 恢复分页锚点：找到包含该句的页；找不到（排版变了/句号越界）回第一页。
 * 单独抽出来是为了不依赖 Compose 就能测。
 */
internal fun pageIndexForSentence(pageRanges: List<List<IntRange>>, sentence: Int): Int {
    val idx = pageRanges.indexOfFirst { segs -> segs.any { sentence in it } }
    return if (idx < 0) 0 else idx
}
