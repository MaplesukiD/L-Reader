package com.github.maplesukid.lreader.feature.reader.paging

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import com.github.maplesukid.lreader.core.text.Pagination

/**
 * 基于 Compose TextMeasurer 的精确分页与内存 LRU 缓存：
 * 按真实视口宽高、字号、行高、字体和段间距逐段测量高度并装箱，
 * 避免按平均字数估算在极端排版下溢出或留白过大。
 */
internal object ExactPagination {
    private const val MAX_CACHE_ENTRIES = 32
    private val cache = object : LinkedHashMap<String, List<List<Int>>>(MAX_CACHE_ENTRIES + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<List<Int>>>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    fun paginate(
        cacheKey: String,
        paragraphTexts: List<String>,
        measurer: TextMeasurer,
        style: TextStyle,
        widthPx: Int,
        heightPx: Int,
        blockGapPx: Float,
        fallbackTargetChars: Int,
    ): List<List<Int>> {
        if (paragraphTexts.isEmpty()) return listOf(emptyList())
        if (widthPx <= 0 || heightPx <= 0) {
            return Pagination.pages(paragraphTexts, fallbackTargetChars)
        }
        synchronized(cache) {
            cache[cacheKey]?.let { return it }
        }

        val constraints = Constraints(maxWidth = widthPx)
        val pages = ArrayList<List<Int>>()
        var current = ArrayList<Int>()
        var usedH = 0f

        for (i in paragraphTexts.indices) {
            val text = paragraphTexts[i]
            val h = if (text.isEmpty()) {
                style.lineHeight.value
            } else {
                measurer.measure(
                    text = AnnotatedString(text),
                    style = style,
                    constraints = constraints,
                ).size.height.toFloat()
            }
            val need = if (current.isEmpty()) h else usedH + blockGapPx + h
            if (current.isNotEmpty() && need > heightPx) {
                pages.add(current)
                current = ArrayList()
                usedH = 0f
            }
            current.add(i)
            usedH = if (current.size == 1) h else usedH + blockGapPx + h
        }
        if (current.isNotEmpty()) pages.add(current)
        val result = if (pages.isEmpty()) listOf(emptyList()) else pages
        synchronized(cache) {
            cache[cacheKey] = result
        }
        return result
    }
}
