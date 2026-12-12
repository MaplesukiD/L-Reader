package com.github.maplesukid.lreader.core.usecase

import com.github.maplesukid.lreader.core.data.api.BookQueries
import com.github.maplesukid.lreader.core.data.api.ProgressStore
import com.github.maplesukid.lreader.core.model.book.BookId

/** Restores the reader/listening position for a book. */
class RestoreProgressUseCase(
    private val progress: ProgressStore,
    private val books: BookQueries,
) {
    suspend operator fun invoke(bookId: BookId): RestoredProgress? {
        val book = books.book(bookId) ?: return null
        return RestoredProgress(
            reading = progress.reading(bookId),
            listening = progress.listening(bookId),
            chapterCount = book.summary.chapterCount,
        )
    }
}

data class RestoredProgress(
    val reading: com.github.maplesukid.lreader.core.model.progress.ReadingPosition?,
    val listening: com.github.maplesukid.lreader.core.model.progress.ListeningPosition?,
    val chapterCount: Int,
)
