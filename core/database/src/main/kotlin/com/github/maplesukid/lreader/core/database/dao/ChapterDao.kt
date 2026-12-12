package com.github.maplesukid.lreader.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.github.maplesukid.lreader.core.database.entity.ChapterEntity
import com.github.maplesukid.lreader.core.database.entity.ChapterIndexRow

@Dao
abstract class ChapterDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertAll(chapters: List<ChapterEntity>)

    @Query("SELECT idx, title, chars, plannedGroups, volume FROM chapter WHERE bookId = :bookId ORDER BY idx")
    abstract suspend fun index(bookId: String): List<ChapterIndexRow>

    @Query("SELECT * FROM chapter WHERE bookId = :bookId AND idx = :idx")
    abstract suspend fun chapter(bookId: String, idx: Int): ChapterEntity?

    @Query("SELECT content FROM chapter WHERE bookId = :bookId AND idx = :idx")
    abstract suspend fun content(bookId: String, idx: Int): String?

    @Query("SELECT title FROM chapter WHERE bookId = :bookId AND idx = :idx")
    abstract suspend fun title(bookId: String, idx: Int): String?

    @Query("SELECT COUNT(*) FROM chapter WHERE bookId = :bookId")
    abstract suspend fun count(bookId: String): Int

    @Query("DELETE FROM chapter WHERE bookId = :bookId")
    abstract suspend fun deleteOfBook(bookId: String)
}
