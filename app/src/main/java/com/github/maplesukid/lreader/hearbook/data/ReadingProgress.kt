package com.github.maplesukid.lreader.hearbook.data

/**
 * 阅读进度换算（纯函数，可单测）：
 * 全书百分比按**字符**算，不按章节序号——长短章差几十倍，按章算会跳变。
 */
object ReadingProgress {

    /** 已读字符数：之前章节字数和 + 本章内偏移 */
    fun bookCharsRead(chapterChars: List<Int>, chapter: Int, chapterOffset: Int): Int {
        var total = 0
        for (i in 0 until chapter.coerceIn(0, chapterChars.size)) {
            total += chapterChars.getOrNull(i) ?: 0
        }
        return total + chapterOffset.coerceAtLeast(0)
    }

    /** 全书进度 0..1；总字数未知时返回 0 */
    fun bookFraction(chapterChars: List<Int>, chapter: Int, chapterOffset: Int): Float {
        val total = chapterChars.sum()
        if (total <= 0) return 0f
        return (bookCharsRead(chapterChars, chapter, chapterOffset).toFloat() / total).coerceIn(0f, 1f)
    }

    /**
     * 偏移换算成句号：逐句累加字数，第一个累计超 offset 的就是。
     * 跨章跳转后落点用（和落盘用的 sentenceStarts 是两套算法，
     * 差一两句正常，用户拨一下就行；要精确就点搜索跳）。
     */
    fun sentenceAtOffset(sentences: List<String>, offset: Int): Int {
        if (sentences.isEmpty()) return 0
        val target = offset.coerceAtLeast(0)
        var acc = 0
        for (i in sentences.indices) {
            acc += sentences[i].length
            if (acc > target) return i
        }
        return sentences.lastIndex
    }

    /**
     * 全书位置反查：fraction -> (chapter, charOffset)。
     * 拖动全书进度条松手时用：落在某章就跳过去。
     */
    fun locateBookPosition(chapterChars: List<Int>, fraction: Float): Pair<Int, Int> {
        if (chapterChars.isEmpty()) return 0 to 0
        val total = chapterChars.sum()
        if (total <= 0) return 0 to 0
        var target = (fraction.coerceIn(0f, 1f) * total).toInt()
        for (i in chapterChars.indices) {
            val c = chapterChars[i].coerceAtLeast(0)
            if (target < c || i == chapterChars.lastIndex) {
                return i to target.coerceIn(0, c)
            }
            target -= c
        }
        return chapterChars.lastIndex to chapterChars.last()
    }
}
