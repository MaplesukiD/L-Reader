package com.github.maplesukid.lreader.core.data

import com.github.maplesukid.lreader.core.data.api.ReadingStatsStore
import com.github.maplesukid.lreader.core.database.LReaderDatabase
import com.github.maplesukid.lreader.core.model.book.BookId
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 阅读/收听时长统计（daily_stats 按 (date, bookId) 累加）。
 * 日期键固定 ISO_LOCAL_DATE，跨时区/线程安全。
 */
class RoomReadingStatsStore(
    private val db: LReaderDatabase,
) : ReadingStatsStore {

    private fun dayKey(offset: Int = 0): String =
        LocalDate.now().minusDays(offset.toLong()).format(DateTimeFormatter.ISO_LOCAL_DATE)

    override suspend fun addReadSeconds(bookId: BookId, seconds: Int) {
        if (seconds <= 0 || bookId.value.isBlank()) return
        db.statsDao().add(dayKey(), bookId.value, read = seconds, listen = 0)
    }

    override suspend fun addListenSeconds(bookId: BookId, seconds: Int) {
        if (seconds <= 0 || bookId.value.isBlank()) return
        db.statsDao().add(dayKey(), bookId.value, read = 0, listen = seconds)
    }

    override suspend fun todayReadSeconds(bookId: BookId): Int =
        db.statsDao().stats(dayKey(), bookId.value)?.readSeconds ?: 0

    override suspend fun todayListenSeconds(bookId: BookId): Int =
        db.statsDao().stats(dayKey(), bookId.value)?.listenSeconds ?: 0

    override suspend fun weekReadSeconds(bookId: BookId): Int =
        db.statsDao().range(dayKey(6), dayKey()).sumOf { it.readSeconds }

    override suspend fun weekListenSeconds(bookId: BookId): Int =
        db.statsDao().range(dayKey(6), dayKey()).sumOf { it.listenSeconds }

    override suspend fun totalReadSeconds(bookId: BookId): Int =
        db.statsDao().totalReadSeconds(bookId.value)

    override suspend fun totalListenSeconds(bookId: BookId): Int =
        db.statsDao().totalListenSeconds(bookId.value)

    override suspend fun readStreakDays(bookId: BookId): Int {
        val dates = db.statsDao().readDates(bookId.value).toSet()
        if (dates.isEmpty()) return 0
        var cursor = LocalDate.now()
        if (!dates.contains(cursor.format(DateTimeFormatter.ISO_LOCAL_DATE))) {
            cursor = cursor.minusDays(1)
        }
        var streak = 0
        while (dates.contains(cursor.format(DateTimeFormatter.ISO_LOCAL_DATE))) {
            streak++
            cursor = cursor.minusDays(1)
        }
        return streak
    }

    override suspend fun deleteOfBook(bookId: BookId) {
        db.statsDao().deleteOfBook(bookId.value)
    }
}
