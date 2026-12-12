package com.github.maplesukid.lreader.core.data.api

import com.github.maplesukid.lreader.core.model.book.BookDetails
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.book.BookSummary
import com.github.maplesukid.lreader.core.model.chapter.ChapterDocument
import com.github.maplesukid.lreader.core.model.chapter.ChapterSummary
import com.github.maplesukid.lreader.core.model.settings.Script
import kotlinx.coroutines.flow.Flow

/** Shelf and book-detail reads. No write methods; writes are explicit usecases. */
interface BookQueries {
    fun observeShelf(): Flow<List<BookSummary>>
    suspend fun book(id: BookId): BookDetails?
}

interface BookCommands {
    suspend fun rename(id: BookId, title: String)
    suspend fun setGroup(id: BookId, group: String)
    suspend fun setScript(id: BookId, script: Script)
    suspend fun touch(id: BookId, atEpochMillis: Long)
    suspend fun setHasCover(id: BookId, hasCover: Boolean)
    suspend fun delete(id: BookId)
}

interface ChapterQueries {
    suspend fun chapters(bookId: BookId): List<ChapterSummary>
    suspend fun document(bookId: BookId, index: Int): ChapterDocument?
}
