package com.github.maplesukid.lreader.core.usecase

import com.github.maplesukid.lreader.core.data.api.BookQueries
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.book.BookSummary
import kotlinx.coroutines.flow.Flow

class ObserveShelfUseCase(
    private val books: BookQueries,
) {
    operator fun invoke(): Flow<List<BookSummary>> = books.observeShelf()
}
