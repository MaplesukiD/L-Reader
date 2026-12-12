package com.github.maplesukid.lreader.core.data

import androidx.room.withTransaction
import com.github.maplesukid.lreader.core.data.api.BookCommands
import com.github.maplesukid.lreader.core.data.api.BookQueries
import com.github.maplesukid.lreader.core.data.api.ChapterQueries
import com.github.maplesukid.lreader.core.database.LReaderDatabase
import com.github.maplesukid.lreader.core.model.book.BookDetails
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.book.BookSummary
import com.github.maplesukid.lreader.core.model.chapter.ChapterDocument
import com.github.maplesukid.lreader.core.model.chapter.ChapterSummary
import com.github.maplesukid.lreader.core.model.settings.Script
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class RoomBookStore(
    private val db: LReaderDatabase,
) : BookQueries, BookCommands, ChapterQueries {

    override fun observeShelf(): Flow<List<BookSummary>> =
        db.bookDao().observeShelf().map { rows -> rows.map { it.toSummary() } }

    override suspend fun book(id: BookId): BookDetails? =
        db.bookDao().book(id.value)?.toDetails()

    override suspend fun chapters(bookId: BookId): List<ChapterSummary> =
        db.chapterDao().index(bookId.value).map { it.toSummary() }

    override suspend fun document(bookId: BookId, index: Int): ChapterDocument? {
        val book = db.bookDao().book(bookId.value) ?: return null
        val chapter = db.chapterDao().chapter(bookId.value, index) ?: return null
        return chapter.toDocument(bookId, Script.fromWire(book.script))
    }

    override suspend fun rename(id: BookId, title: String) {
        db.bookDao().rename(id.value, title)
    }

    override suspend fun setGroup(id: BookId, group: String) {
        db.bookDao().updateGroup(id.value, group)
    }

    override suspend fun setHasCover(id: BookId, hasCover: Boolean) {
        db.bookDao().updateHasCover(id.value, hasCover)
    }

    override suspend fun setScript(id: BookId, script: Script) {
        db.bookDao().updateScript(id.value, script.wireValue)
    }

    override suspend fun touch(id: BookId, atEpochMillis: Long) {
        db.bookDao().touch(id.value, atEpochMillis)
    }

    override suspend fun delete(id: BookId) {
        val bookId = id.value
        db.withTransaction {
            db.audioDao().deleteGroupsOfBook(bookId)
            db.audioDao().deleteChaptersOfBook(bookId)
            db.progressDao().deleteListeningProgressOfBook(bookId)
            db.annotationDao().deleteOfBook(bookId)
            db.bookmarkDao().deleteOfBook(bookId)
            db.progressDao().deleteChapterReads(bookId)
            db.statsDao().deleteOfBook(bookId)
            db.progressDao().delete(bookId)
            db.searchDao().deleteOfBook(bookId)
            db.chapterDao().deleteOfBook(bookId)
            db.bookDao().deleteRow(bookId)
        }
    }
}
