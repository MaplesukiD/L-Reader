package com.github.maplesukid.lreader.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.github.maplesukid.lreader.core.database.entity.ChapterFtsEntity
import com.github.maplesukid.lreader.core.database.entity.FtsHitRow

@Dao
abstract class SearchDao {

    @Insert
    abstract suspend fun insert(rows: List<ChapterFtsEntity>)

    @Query("DELETE FROM chapter_fts WHERE bookId = :bookId")
    abstract suspend fun deleteOfBook(bookId: String)

    @Query("SELECT COUNT(*) FROM chapter_fts WHERE bookId = :bookId")
    abstract suspend fun rowCount(bookId: String): Int

    @Query(
        "SELECT bookId, idx, sent, raw AS snippet FROM chapter_fts " +
            "WHERE bookId = :bookId AND chapter_fts MATCH :match " +
            "ORDER BY idx, sent LIMIT :limit"
    )
    abstract suspend fun search(bookId: String, match: String, limit: Int): List<FtsHitRow>

    @Query("SELECT bookId, idx, sent, raw AS snippet FROM chapter_fts WHERE bookId = :bookId ORDER BY idx, sent")
    abstract suspend fun all(bookId: String): List<FtsHitRow>
}
