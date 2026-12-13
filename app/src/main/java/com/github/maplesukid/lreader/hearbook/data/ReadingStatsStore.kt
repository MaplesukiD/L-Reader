package com.github.maplesukid.lreader.hearbook.data

import android.content.Context
import com.github.maplesukid.database.hearbook.HearBookDatabase
import com.github.maplesukid.database.hearbook.hdb
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 阅读 / 收听时长统计（按天 + 按书聚合在 daily_stats）。
 *
 * 从 [HearBookProgress] 拆出来：统计只是按天累加，和阅读进度没有共享状态。
 * v5 起按 (date, bookId) 存：单本维度和连续天数直接查，全部书合计就是按天求和
 * （含 v5 之前攒的老总量行，bookId 为空串）。
 */
class ReadingStatsStore(
    context: Context,
    private val db: HearBookDatabase = hdb,
) {

    private val dao get() = db.dao()

    /** 统计日期键：daily_stats 主键格式 yyyy-MM-dd（java.time 线程安全） */
    private fun dayKey(offset: Int = 0): String =
        LocalDate.now().minusDays(offset.toLong()).format(DateTimeFormatter.ISO_LOCAL_DATE)

    /** 记阅读秒数 */
    suspend fun addReadSeconds(bookId: String, sec: Int) {
        if (sec <= 0 || bookId.isBlank()) return
        dao.addDailyStats(dayKey(), bookId, read = sec, listen = 0)
    }

    /** 记收听秒数 */
    suspend fun addListenSeconds(bookId: String, sec: Int) {
        if (sec <= 0 || bookId.isBlank()) return
        dao.addDailyStats(dayKey(), bookId, read = 0, listen = sec)
    }

    /** 某天全部书的阅读秒数（含老总量行） */
    suspend fun readSeconds(offset: Int = 0): Int =
        dao.dailyStatsRange(dayKey(offset), dayKey(offset)).sumOf { it.readSeconds }

    /** 某天全部书的收听秒数 */
    suspend fun listenSeconds(offset: Int = 0): Int =
        dao.dailyStatsRange(dayKey(offset), dayKey(offset)).sumOf { it.listenSeconds }

    /** 某天某本书的阅读秒数 */
    suspend fun readSeconds(offset: Int, bookId: String): Int =
        dao.dailyStats(dayKey(offset), bookId)?.readSeconds ?: 0

    /** 某天某本书的收听秒数 */
    suspend fun listenSeconds(offset: Int, bookId: String): Int =
        dao.dailyStats(dayKey(offset), bookId)?.listenSeconds ?: 0

    suspend fun weekReadSeconds(): Int =
        dao.dailyStatsRange(dayKey(6), dayKey(0)).sumOf { it.readSeconds }

    suspend fun weekListenSeconds(): Int =
        dao.dailyStatsRange(dayKey(6), dayKey(0)).sumOf { it.listenSeconds }

    suspend fun weekReadSeconds(bookId: String): Int =
        dao.dailyStatsRange(dayKey(6), dayKey(0))
            .filter { it.bookId == bookId }.sumOf { it.readSeconds }

    suspend fun weekListenSeconds(bookId: String): Int =
        dao.dailyStatsRange(dayKey(6), dayKey(0))
            .filter { it.bookId == bookId }.sumOf { it.listenSeconds }

    /** 单本累计阅读秒数（SQL 聚合，不再全表扫描） */
    suspend fun totalReadSeconds(bookId: String): Int =
        dao.totalReadSecondsOfBook(bookId)

    /** 单本累计收听秒数（SQL 聚合，不再全表扫描） */
    suspend fun totalListenSeconds(bookId: String): Int =
        dao.totalListenSecondsOfBook(bookId)

    /**
     * 连续阅读天数：单次查询全部有阅读记录的日期再内存计数（替代 3650 次 N+1 查询）。
     */
    suspend fun readStreakDays(bookId: String): Int {
        val dates = dao.readDatesDescending(bookId).toHashSet()
        if (dates.isEmpty()) return 0
        val today = LocalDate.now()
        var cursor = if (dates.contains(today.format(DateTimeFormatter.ISO_LOCAL_DATE))) {
            today
        } else {
            today.minusDays(1)
        }
        var streak = 0
        while (streak < 3650 && dates.contains(cursor.format(DateTimeFormatter.ISO_LOCAL_DATE))) {
            streak++
            cursor = cursor.minusDays(1)
        }
        return streak
    }
}
