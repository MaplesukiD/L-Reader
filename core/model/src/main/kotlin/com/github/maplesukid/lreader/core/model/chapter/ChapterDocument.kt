package com.github.maplesukid.lreader.core.model.chapter

import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.settings.Script

/**
 * One chapter body as returned by the reader data query.
 *
 * Text splitting, paragraph ranges and sentence offsets belong to `core:text`;
 * this model only carries the immutable document payload.
 */
data class ChapterDocument(
    val bookId: BookId,
    val index: Int,
    val title: String,
    val content: String,
    val script: Script = Script.ORIGINAL,
)
