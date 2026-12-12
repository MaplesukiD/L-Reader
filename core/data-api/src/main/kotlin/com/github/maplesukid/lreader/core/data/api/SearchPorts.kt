package com.github.maplesukid.lreader.core.data.api

import com.github.maplesukid.lreader.core.model.book.BookId

data class SearchHit(
    val chapterIndex: Int,
    val sentenceIndex: Int,
    val snippet: String,
)

interface SearchStore {
    /**
     * [match] is already prepared by the search usecase: index-scope replacement,
     * script variants and FTS escaping happen there, using `core:text`.
     * The data layer only executes the MATCH query and maps rows.
     */
    suspend fun search(bookId: BookId, match: String, limit: Int = 200): List<SearchHit>
}
