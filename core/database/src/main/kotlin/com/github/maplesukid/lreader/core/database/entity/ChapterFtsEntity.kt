package com.github.maplesukid.lreader.core.database.entity

import androidx.room.Entity
import androidx.room.Fts4

/** One sentence per row; title rows use sent = -1. */
@Fts4
@Entity(tableName = "chapter_fts")
data class ChapterFtsEntity(
    val bookId: String,
    val idx: Int,
    /** sentence index; -1 = chapter title */
    val sent: Int,
    /** character-spaced text, used only for MATCH */
    val text: String,
    /** original text, used only for display */
    val raw: String,
)
