package com.github.maplesukid.lreader.hearbook.data

import com.github.maplesukid.lreader.hearbook.reader.sentenceIndexAt

/**
 * 一章解析结果：不可变，正文显示、音频合成、导入计划组共用同一份。
 *
 * 之前分句/分组散在 4 处（阅读开章、后台合成、导入计划、划线跳转预读），
 * 任何一处改正则/换行处理都会让"合成组界"和"显示组界"错位。
 * 现在唯一的入口是 [ChapterLoader.parse]。
 */
data class ChapterContent(
    val title: String,
    val sentences: List<String>,
    val paragraphs: List<IntRange>,
    val ranges: List<IntRange>,
    /** 每组内每句的字数前缀和：offs[0]=0，句级定位用 */
    val charOffsets: List<IntArray>,
    /** 每句在原文里的起始字符偏移：进度落盘/恢复的唯一依据 */
    val sentenceStarts: IntArray,
)

object ChapterLoader {

    /** 字符偏移 -> 句下标：二分找最后一个起点 <= offset，越界夹到首/末句 */
    fun sentenceIndexAt(starts: IntArray, offset: Int): Int {
        if (starts.isEmpty()) return 0
        var lo = 0
        var hi = starts.size - 1
        var ans = 0
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (starts[mid] <= offset) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return ans
    }

    /**
     * 唯一的"分句 + 分组"入口。
     * 分组后再按旁白/对白切细：同一组内音色一致，合成时不用中途换音色，
     * 各角色的文本各归各的音色文件。
     */
    fun parse(
        title: String = "",
        content: String,
        firstMax: Int,
        restMax: Int,
        /** 文本替换规则（显示口径）：分句/分组之前先执行，显示/朗读/合成同源 */
        rules: List<ReplaceRule> = emptyList(),
    ): ChapterContent {
        val rt = ReplaceRules.apply(title, ReplaceRules.SCOPE_DISPLAY, rules)
        val rc = ReplaceRules.apply(content, ReplaceRules.SCOPE_DISPLAY, rules)
        val (sents, paras) = TxtParser.splitByParagraph(rc)
        val ranges = TxtParser.splitRangesBySpeaker(
            TxtParser.groupSentencesAdaptive(sents, firstMax, restMax), sents
        )
        // 句首偏移：逐句在规则后的正文里向后找，找不到就停在上一句末尾（与旧 charOffsetOf 同算法）
        val starts = IntArray(sents.size)
        var pos = 0
        for (i in sents.indices) {
            val at = rc.indexOf(sents[i], pos)
            if (at < 0) {
                starts[i] = pos.coerceIn(0, rc.length)
            } else {
                starts[i] = at
                pos = at + sents[i].length
            }
        }
        val offs = ranges.map { g ->
            val n = g.last - g.first + 1
            IntArray(n + 1).also { arr ->
                for (k in 0 until n) {
                    arr[k + 1] = arr[k] + (sents.getOrNull(g.first + k)?.length ?: 0)
                }
            }
        }
        return ChapterContent(rt, sents, paras, ranges, offs, starts)
    }
}
