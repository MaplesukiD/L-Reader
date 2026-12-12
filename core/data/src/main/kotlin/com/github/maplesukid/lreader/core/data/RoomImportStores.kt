package com.github.maplesukid.lreader.core.data

import androidx.room.withTransaction
import com.github.maplesukid.lreader.core.data.api.ImportStore
import com.github.maplesukid.lreader.core.data.api.NewBook
import com.github.maplesukid.lreader.core.data.api.NewChapter
import com.github.maplesukid.lreader.core.data.api.SearchDocument
import com.github.maplesukid.lreader.core.data.api.SearchIndexStore
import com.github.maplesukid.lreader.core.database.LReaderDatabase
import com.github.maplesukid.lreader.core.database.entity.BookEntity
import com.github.maplesukid.lreader.core.database.entity.ChapterEntity
import com.github.maplesukid.lreader.core.database.entity.ChapterFtsEntity
import com.github.maplesukid.lreader.core.model.book.BookId

class RoomImportStore(
    private val db: LReaderDatabase,
) : ImportStore {

    override suspend fun commit(book: NewBook, chapters: List<NewChapter>) {
        val totalChars = chapters.sumOf { it.content.length }
        db.withTransaction {
            db.bookDao().upsert(
                BookEntity(
                    id = book.id.value,
                    title = book.title,
                    author = book.author,
                    totalChars = totalChars,
                    chapterCount = chapters.size,
                    importedAt = book.importedAtEpochMillis,
                    lastReadAt = book.importedAtEpochMillis,
                    groupSize = book.groupSize,
                    firstGroupSize = book.firstGroupSize,
                    script = book.script.wireValue,
                    ftsRulesV = book.ftsRulesVersion,
                    hasCover = false,
                    published = false,
                )
            )
            db.chapterDao().upsertAll(
                chapters.map {
                    ChapterEntity(
                        bookId = book.id.value,
                        idx = it.index,
                        title = it.title,
                        chars = it.content.length,
                        content = it.content,
                        plannedGroups = it.plannedGroups,
                        volume = it.volume,
                    )
                }
            )
        }
    }

    override suspend fun publish(bookId: BookId) {
        db.bookDao().publish(bookId.value)
    }

    override suspend fun cancel(bookId: BookId) {
        db.withTransaction {
            if (db.bookDao().isUnpublished(bookId.value) == 0) return@withTransaction
            db.chapterDao().deleteOfBook(bookId.value)
            db.searchDao().deleteOfBook(bookId.value)
            db.audioDao().deleteChaptersOfBook(bookId.value)
            db.audioDao().deleteGroupsOfBook(bookId.value)
            db.bookDao().deleteUnpublished(bookId.value)
        }
    }

    override suspend fun cleanupIncomplete(importedBefore: Long) {
        db.bookDao().unpublishedIds(importedBefore).forEach { id ->
            cancel(BookId(id))
        }
    }
}

class RoomSearchIndexStore(
    private val db: LReaderDatabase,
) : SearchIndexStore {

    override suspend fun replace(bookId: BookId, documents: List<SearchDocument>) {
        db.withTransaction {
            db.searchDao().deleteOfBook(bookId.value)
            if (documents.isNotEmpty()) {
                db.searchDao().insert(
                    documents.map {
                        ChapterFtsEntity(
                            bookId = bookId.value,
                            idx = it.chapterIndex,
                            sent = it.sentenceIndex,
                            text = it.matchText,
                            raw = it.rawText,
                        )
                    }
                )
            }
        }
    }
}
