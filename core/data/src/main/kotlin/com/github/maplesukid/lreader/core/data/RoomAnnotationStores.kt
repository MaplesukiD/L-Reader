package com.github.maplesukid.lreader.core.data

import com.github.maplesukid.lreader.core.data.api.AnnotationStore
import com.github.maplesukid.lreader.core.data.api.BookmarkStore
import com.github.maplesukid.lreader.core.database.LReaderDatabase
import com.github.maplesukid.lreader.core.model.annotation.Annotation
import com.github.maplesukid.lreader.core.model.annotation.Bookmark
import com.github.maplesukid.lreader.core.model.book.BookId

class RoomAnnotationStore(
    private val db: LReaderDatabase,
) : AnnotationStore {

    override suspend fun all(bookId: BookId): List<Annotation> =
        db.annotationDao().all(bookId.value).map { it.toModel() }

    override suspend fun ofChapter(bookId: BookId, chapterIndex: Int): List<Annotation> =
        db.annotationDao().ofChapter(bookId.value, chapterIndex).map { it.toModel() }

    override suspend fun add(bookId: BookId, annotation: Annotation): Long =
        db.annotationDao().insert(annotation.toEntity(bookId))

    override suspend fun updateNote(id: Long, note: String) {
        db.annotationDao().updateNote(id, note)
    }

    override suspend fun delete(id: Long) {
        db.annotationDao().delete(id)
    }
}

class RoomBookmarkStore(
    private val db: LReaderDatabase,
) : BookmarkStore {

    override suspend fun all(bookId: BookId): List<Bookmark> =
        db.bookmarkDao().all(bookId.value).map { it.toModel() }

    override suspend fun add(bookId: BookId, bookmark: Bookmark): Long =
        db.bookmarkDao().insert(bookmark.toEntity(bookId))

    override suspend fun delete(id: Long) {
        db.bookmarkDao().delete(id)
    }
}
