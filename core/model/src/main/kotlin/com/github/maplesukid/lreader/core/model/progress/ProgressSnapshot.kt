package com.github.maplesukid.lreader.core.model.progress

import com.github.maplesukid.lreader.core.model.book.BookId

/** Aggregated, read-only progress projection used by the shelf and reader header. */
data class ProgressSnapshot(
    val bookId: BookId,
    val reading: ReadingPosition? = null,
    val listening: ListeningPosition? = null,
    /** 0f..1f, computed by data/usecase, never by UI reading individual rows. */
    val bookFraction: Float = 0f,
    /** 0..100 for the catalog row of the current chapter. */
    val chapterPercent: Int = 0,
)
