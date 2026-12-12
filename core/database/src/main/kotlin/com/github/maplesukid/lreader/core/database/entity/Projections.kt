package com.github.maplesukid.lreader.core.database.entity

/** Projection for chapter indexes; avoids reading chapter bodies. */
data class ChapterIndexRow(
    val idx: Int,
    val title: String,
    val chars: Int,
    val plannedGroups: Int,
    val volume: String,
)

/** Shelf aggregation: all reading positions in one query. */
data class ProgressTextRow(
    val bookId: String,
    val chapterIndex: Int,
    val charOffset: Int,
    val sentenceIndex: Int,
)

data class ChapterTouchRow(
    val idx: Int,
    val updatedAt: Long,
)

data class FtsHitRow(
    val bookId: String,
    val idx: Int,
    val sent: Int,
    val snippet: String,
)

data class AudioProgressRow(
    val bookId: String,
    val chapter: Int,
    val groupIndex: Int,
)
