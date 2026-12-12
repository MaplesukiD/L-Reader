package com.github.maplesukid.lreader.core.data.api

import com.github.maplesukid.lreader.core.model.annotation.Annotation
import com.github.maplesukid.lreader.core.model.annotation.Bookmark
import com.github.maplesukid.lreader.core.model.book.BookId

interface AnnotationStore {
    suspend fun all(bookId: BookId): List<Annotation>
    suspend fun ofChapter(bookId: BookId, chapterIndex: Int): List<Annotation>
    suspend fun add(bookId: BookId, annotation: Annotation): Long
    suspend fun updateNote(id: Long, note: String)
    suspend fun delete(id: Long)
}

interface BookmarkStore {
    suspend fun all(bookId: BookId): List<Bookmark>
    suspend fun add(bookId: BookId, bookmark: Bookmark): Long
    suspend fun delete(id: Long)
}
