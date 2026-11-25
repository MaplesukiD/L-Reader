package com.github.jing332.tts_server_android.hearbook

import kotlinx.serialization.Serializable

/** 一条书签：第几章第几句 + 原句摘录 */
@Serializable
data class HearBookmark(
    val chapter: Int,
    val sentence: Int,
    val text: String,
    val time: Long = 0L,
)
