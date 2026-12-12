package com.github.maplesukid.lreader.core.text

/**
 * 阅读分页：把段落序列按目标字数切成页。
 *
 * 纯函数，不依赖 Compose/Android；真实渲染尺寸由调用方换算成 [targetChars]，
 * 这样后台预分页与前台显示可以共用同一套规则。
 */
object Pagination {

    /** 字号/行高与目标字数的经验换算：以 18sp/31sp 对应 800 字为基准。 */
    fun targetCharsFor(fontSizeSp: Int, lineHeightSp: Int): Int {
        val size = fontSizeSp.coerceIn(10, 48)
        val line = lineHeightSp.coerceIn(12, 72)
        val scale = (size / 18f) * (line / 31f)
        return (800 / scale.coerceAtLeast(0.4f)).toInt().coerceIn(200, 3000)
    }

    /** 按段落切页，返回每页包含的段落下标。空正文返回单页空列表。 */
    fun pages(paragraphs: List<String>, targetChars: Int = 800): List<List<Int>> {
        if (paragraphs.isEmpty()) return listOf(emptyList())
        val limit = targetChars.coerceAtLeast(1)
        val pages = ArrayList<List<Int>>()
        var current = ArrayList<Int>()
        var chars = 0
        paragraphs.forEachIndexed { index, paragraph ->
            if (current.isNotEmpty() && chars + paragraph.length > limit) {
                pages += current
                current = ArrayList()
                chars = 0
            }
            current += index
            chars += paragraph.length
        }
        if (current.isNotEmpty()) pages += current
        return pages.ifEmpty { listOf(emptyList()) }
    }

    /** 段落序列渲染成页文本。 */
    fun pageTexts(paragraphs: List<String>, targetChars: Int = 800): List<String> =
        pages(paragraphs, targetChars).map { indexes ->
            indexes.joinToString("\n\n") { paragraphs[it] }
        }
}
