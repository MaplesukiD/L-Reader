package com.github.maplesukid.lreader.core.usecase

import com.github.maplesukid.lreader.core.data.api.BookQueries
import com.github.maplesukid.lreader.core.data.api.ChapterQueries
import com.github.maplesukid.lreader.core.model.book.BookDetails
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.chapter.ChapterSummary

data class OpenBookResult(
    val book: BookDetails,
    val chapters: List<ChapterSummary>,
)

class OpenBookUseCase(
    private val books: BookQueries,
    private val chapters: ChapterQueries,
) {
    suspend operator fun invoke(id: BookId): OpenBookResult? {
        val book = books.book(id) ?: return null
        return OpenBookResult(book = book, chapters = chapters.chapters(id))
    }
}
