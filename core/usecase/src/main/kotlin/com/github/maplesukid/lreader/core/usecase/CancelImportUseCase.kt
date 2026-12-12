package com.github.maplesukid.lreader.core.usecase

import com.github.maplesukid.lreader.core.data.api.ImportStore
import com.github.maplesukid.lreader.core.model.book.BookId

/** Cancels an import that has not been published yet. Safe to call twice. */
class CancelImportUseCase(
    private val imports: ImportStore,
) {
    suspend operator fun invoke(bookId: BookId) = imports.cancel(bookId)
}
