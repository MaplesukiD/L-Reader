package com.github.jing332.tts_server_android.hearbook

import kotlinx.serialization.Serializable

/**
 * 一条划线：字符级精度，和主流阅读器一致（手柄能停在句子中间）。
 *
 * 只有划线一种标注——书签（记录一页）和笔记都已移除：
 * 书签的价值被「继续阅读」覆盖，笔记使用率低还拖累交互。
 */
@Serializable
data class HearAnnotation(
    val chapter: Int,
    /** 起始句 + 句内字符 */
    val startSentence: Int,
    val startChar: Int,
    /** 结束句 + 句内字符 */
    val endSentence: Int,
    val endChar: Int,
    /** 摘录文本（起始句原文） */
    val text: String,
    val time: Long = 0L,
) {
    val start: TextPos get() = TextPos(startSentence, startChar)
    val end: TextPos get() = TextPos(endSentence, endChar)
}
