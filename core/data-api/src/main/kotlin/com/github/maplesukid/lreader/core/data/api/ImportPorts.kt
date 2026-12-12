package com.github.maplesukid.lreader.core.data.api

import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.settings.Script

/** Fully parsed import payload; the parser/usecase owns detection and chapter splitting. */
data class NewBook(
    val id: BookId,
    val title: String,
    val author: String,
    val script: Script,
    val groupSize: Int,
    val firstGroupSize: Int,
    val ftsRulesVersion: String,
    val importedAtEpochMillis: Long,
)

data class NewChapter(
    val index: Int,
    val title: String,
    val content: String,
    val plannedGroups: Int,
    val volume: String,
)

interface ImportStore {
    /** Book row + all chapters in one transaction; never leave a half-imported book. */
    suspend fun commit(book: NewBook, chapters: List<NewChapter>)

    /** Called only after every chapter and search document is committed. */
    suspend fun publish(bookId: BookId)

    /** Deletes an unpublished import and its child rows; safe to retry. */
    suspend fun cancel(bookId: BookId)

    /** Startup recovery for imports interrupted before publish. */
    suspend fun cleanupIncomplete(importedBefore: Long)
}

/** One FTS row; matchText is character-spaced, rawText is original display text. */
data class SearchDocument(
    val chapterIndex: Int,
    val sentenceIndex: Int,
    val matchText: String,
    val rawText: String,
)

interface SearchIndexStore {
    suspend fun replace(bookId: BookId, documents: List<SearchDocument>)
}
