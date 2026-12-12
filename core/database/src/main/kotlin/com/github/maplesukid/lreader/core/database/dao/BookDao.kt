package com.github.maplesukid.lreader.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Upsert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.github.maplesukid.lreader.core.database.entity.BookEntity
import kotlinx.coroutines.flow.Flow

@Dao
abstract class BookDao {

    @Query("SELECT id, title, author, totalChars, chapterCount, importedAt, lastReadAt, groupSize, firstGroupSize, script, `group`, ftsRulesV, hasCover, published FROM book WHERE published = 1 ORDER BY lastReadAt DESC")
    abstract fun observeShelf(): Flow<List<BookEntity>>

    @Query("SELECT id, title, author, totalChars, chapterCount, importedAt, lastReadAt, groupSize, firstGroupSize, script, `group`, ftsRulesV, hasCover, published FROM book WHERE id = :id AND published = 1")
    abstract suspend fun book(id: String): BookEntity?

    @Upsert
    abstract suspend fun upsert(book: BookEntity)

    @Query("UPDATE book SET lastReadAt = :at WHERE id = :id")
    abstract suspend fun touch(id: String, at: Long)

    @Query("UPDATE book SET totalChars = :chars, chapterCount = :count WHERE id = :id")
    abstract suspend fun updateStats(id: String, chars: Int, count: Int)

    @Query("UPDATE book SET title = :title WHERE id = :id")
    abstract suspend fun rename(id: String, title: String)

    @Query("UPDATE book SET script = :script WHERE id = :id")
    abstract suspend fun updateScript(id: String, script: String)

    @Query("UPDATE book SET `group` = :group WHERE id = :id")
    abstract suspend fun updateGroup(id: String, group: String)

    @Query("UPDATE book SET ftsRulesV = :version WHERE id = :id")
    abstract suspend fun updateFtsRulesVersion(id: String, version: String)

    @Query("UPDATE book SET hasCover = :hasCover WHERE id = :id")
    abstract suspend fun updateHasCover(id: String, hasCover: Boolean)

    @Query("SELECT id FROM book WHERE chapterCount = 0 AND importedAt < :cutoffMs")
    abstract suspend fun incompleteBookIds(cutoffMs: Long = Long.MAX_VALUE): List<String>

    @Query("UPDATE book SET published = 1 WHERE id = :id")
    abstract suspend fun publish(id: String)

    @Query("SELECT id FROM book WHERE published = 0 AND importedAt < :cutoff")
    abstract suspend fun unpublishedIds(cutoff: Long): List<String>

    @Query("SELECT COUNT(*) FROM book WHERE id = :id AND published = 0")
    abstract suspend fun isUnpublished(id: String): Int

    @Query("DELETE FROM book WHERE id = :bookId AND published = 0")
    abstract suspend fun deleteUnpublished(bookId: String)

    @Query("DELETE FROM book WHERE id = :bookId")
    abstract suspend fun deleteRow(bookId: String)
}
