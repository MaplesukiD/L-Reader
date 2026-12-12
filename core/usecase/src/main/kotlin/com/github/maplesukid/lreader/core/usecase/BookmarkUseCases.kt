package com.github.maplesukid.lreader.core.usecase

import com.github.maplesukid.lreader.core.data.api.BookmarkStore
import com.github.maplesukid.lreader.core.model.annotation.Bookmark
import com.github.maplesukid.lreader.core.model.book.BookId

class ObserveBookmarksUseCase(
    private val store: BookmarkStore,
) {
    suspend operator fun invoke(bookId: BookId): List<Bookmark> = store.all(bookId)
}

class AddBookmarkUseCase(
    private val store: BookmarkStore,
) {
    suspend operator fun invoke(bookId: BookId, bookmark: Bookmark): Long =
        store.add(bookId, bookmark)
}

class DeleteBookmarkUseCase(
    private val store: BookmarkStore,
) {
    suspend operator fun invoke(id: Long) = store.delete(id)
}
