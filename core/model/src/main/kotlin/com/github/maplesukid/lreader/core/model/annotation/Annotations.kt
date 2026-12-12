package com.github.maplesukid.lreader.core.model.annotation

/** Range inside one chapter; sentence indexes are the selection coordinates. */
data class TextRange(
    val chapterIndex: Int,
    val startSentence: Int,
    val startChar: Int,
    val endSentence: Int,
    val endChar: Int,
) {
    init {
        require(chapterIndex >= 0)
        require(startSentence >= 0 && endSentence >= 0)
        require(startChar >= 0 && endChar >= 0)
    }
}

data class Annotation(
    val id: Long = 0L,
    val range: TextRange,
    val text: String,
    val style: Int = 0,
    val note: String = "",
    val createdAtEpochMillis: Long = 0L,
)

data class Bookmark(
    val id: Long = 0L,
    val chapterIndex: Int,
    val charOffset: Int,
    val snippet: String = "",
    val createdAtEpochMillis: Long = 0L,
)
