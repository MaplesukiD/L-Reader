package com.github.maplesukid.lreader.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.github.maplesukid.lreader.core.database.entity.BookmarkEntity

@Dao
abstract class BookmarkDao {

    @Insert
    abstract suspend fun insert(bookmark: BookmarkEntity): Long

    @Query("SELECT * FROM bookmark WHERE bookId = :bookId ORDER BY chapter, charOffset")
    abstract suspend fun all(bookId: String): List<BookmarkEntity>

    @Query("DELETE FROM bookmark WHERE id = :id")
    abstract suspend fun delete(id: Long)

    @Query("DELETE FROM bookmark WHERE bookId = :bookId")
    abstract suspend fun deleteOfBook(bookId: String)
}
