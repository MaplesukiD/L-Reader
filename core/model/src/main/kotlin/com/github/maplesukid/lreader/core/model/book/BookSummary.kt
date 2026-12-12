package com.github.maplesukid.lreader.core.model.book

import com.github.maplesukid.lreader.core.model.settings.Script

/**
 * Shelf-facing book projection. It must not expose database rows or file paths.
 *
 * [hasCover] is a display capability flag; the actual cover artifact is resolved by
 * the presentation/data boundary, not by this model.
 */
data class BookSummary(
    val id: BookId,
    val title: String,
    val author: String = "",
    val chapterCount: Int = 0,
    val totalChars: Int = 0,
    val lastReadAtEpochMillis: Long = 0L,
    val group: String = "",
    val script: Script = Script.ORIGINAL,
    val hasCover: Boolean = false,
    val groupSize: Int = 100,
    val firstGroupSize: Int = 50,
)
