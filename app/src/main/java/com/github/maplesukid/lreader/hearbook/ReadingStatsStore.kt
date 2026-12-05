package com.github.maplesukid.lreader.hearbook

import android.content.Context
import com.github.maplesukid.database.hearbook.HearBookDatabase
import com.github.maplesukid.database.hearbook.hdb
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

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

    /** 统计日期键：daily_stats 主键格式 yyyy-MM-dd */
    private fun dayKey(offset: Int = 0): String {
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, -offset)
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
    }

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

    /** 单本累计阅读秒数（全部历史） */
    suspend fun totalReadSeconds(bookId: String): Int =
        dao.dailyStatsRange("0000-00-00", "9999-99-99")
            .filter { it.bookId == bookId }.sumOf { it.readSeconds }

    /** 单本累计收听秒数（全部历史） */
    suspend fun totalListenSeconds(bookId: String): Int =
        dao.dailyStatsRange("0000-00-00", "9999-99-99")
            .filter { it.bookId == bookId }.sumOf { it.listenSeconds }

    /**
     * 连续阅读天数：今天没读就从昨天开始数，有阅读秒数即算一天。
     * 上限 3650 天防极端循环。
     */
    suspend fun readStreakDays(bookId: String): Int {
        var off = if (readSeconds(0, bookId) > 0) 0 else 1
        var streak = 0
        while (off <= 3650) {
            if (readSeconds(off, bookId) > 0) {
                streak++
                off++
            } else break
        }
        return streak
    }
}
