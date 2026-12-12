package com.github.maplesukid.lreader.core.usecase

import com.github.maplesukid.lreader.core.data.api.AnnotationStore
import com.github.maplesukid.lreader.core.model.annotation.Annotation
import com.github.maplesukid.lreader.core.model.book.BookId

class ObserveAnnotationsUseCase(
    private val store: AnnotationStore,
) {
    suspend operator fun invoke(bookId: BookId, chapter: Int): List<Annotation> =
        store.ofChapter(bookId, chapter)
}

class AddAnnotationUseCase(
    private val store: AnnotationStore,
) {
    suspend operator fun invoke(bookId: BookId, annotation: Annotation): Long =
        store.add(bookId, annotation)
}

class DeleteAnnotationUseCase(
    private val store: AnnotationStore,
) {
    suspend operator fun invoke(id: Long) = store.delete(id)
}
