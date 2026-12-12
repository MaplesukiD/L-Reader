package com.github.maplesukid.lreader.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.github.maplesukid.lreader.core.database.entity.DailyStatsEntity

@Dao
abstract class StatsDao {

    @Query("SELECT * FROM daily_stats WHERE date = :date AND bookId = :bookId")
    abstract suspend fun stats(date: String, bookId: String): DailyStatsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsert(stats: DailyStatsEntity)

    @Transaction
    open suspend fun add(date: String, bookId: String, read: Int, listen: Int) {
        val old = stats(date, bookId)
        upsert(
            DailyStatsEntity(
                date = date,
                bookId = bookId,
                readSeconds = (old?.readSeconds ?: 0) + read,
                listenSeconds = (old?.listenSeconds ?: 0) + listen,
            )
        )
    }

    @Query("SELECT * FROM daily_stats WHERE date >= :from AND date <= :to ORDER BY date")
    abstract suspend fun range(from: String, to: String): List<DailyStatsEntity>

    @Query("SELECT COALESCE(SUM(readSeconds), 0) FROM daily_stats WHERE bookId = :bookId")
    abstract suspend fun totalReadSeconds(bookId: String): Int

    @Query("SELECT COALESCE(SUM(listenSeconds), 0) FROM daily_stats WHERE bookId = :bookId")
    abstract suspend fun totalListenSeconds(bookId: String): Int

    @Query("SELECT date FROM daily_stats WHERE bookId = :bookId AND readSeconds > 0 ORDER BY date DESC")
    abstract suspend fun readDates(bookId: String): List<String>

    @Query("DELETE FROM daily_stats WHERE bookId = :bookId")
    abstract suspend fun deleteOfBook(bookId: String)
}
