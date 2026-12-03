package com.github.maplesukid.lreader.hearbook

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
)

object ChapterLoader {

    /** 唯一的"分句 + 分组"入口 */
    fun parse(
        title: String = "",
        content: String,
        firstMax: Int,
        restMax: Int,
    ): ChapterContent {
        val (sents, paras) = TxtParser.splitByParagraph(content)
        val ranges = TxtParser.groupSentencesAdaptive(sents, firstMax, restMax)
        val offs = ranges.map { g ->
            val n = g.last - g.first + 1
            IntArray(n + 1).also { arr ->
                for (k in 0 until n) {
                    arr[k + 1] = arr[k] + (sents.getOrNull(g.first + k)?.length ?: 0)
                }
            }
        }
        return ChapterContent(title, sents, paras, ranges, offs)
    }
}
