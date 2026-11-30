package com.github.jing332.tts_server_android.hearbook

import kotlinx.serialization.Serializable

/**
 * 一条划线：**段 + 段内字符** 定位，字符级精度。
 *
 * 为什么不存「第几句」：句子是分句解析器的产物，规则一改索引全部失效；
 * 段是排版单位、字符偏移是本质位置，两者都稳定。
 *
 * 重叠规则（保存时）：
 *  - 新划线**完全包含**旧划线 → 旧的删掉（只保留新的）
 *  - 只是**交叉** → 两条都留，渲染时交叉处按覆盖层数换色
 */
@Serializable
data class HearAnnotation(
    val chapter: Int,
    val startParagraph: Int,
    val startChar: Int,
    val endParagraph: Int,
    val endChar: Int,
    /** 摘录文本（起点处原文） */
    val text: String,
    val time: Long = 0L,
) {
    val start: TextPos get() = TextPos(startParagraph, startChar)
    val end: TextPos get() = TextPos(endParagraph, endChar)

    /** 本划线是否完全包含 [other]（同章且起点不晚于它、终点不早于它） */
    fun contains(other: HearAnnotation): Boolean =
        chapter == other.chapter && start <= other.start && end >= other.end
}
