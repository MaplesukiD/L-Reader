package com.github.maplesukid.lreader.hearbook

import android.content.Context
import com.github.maplesukid.database.hearbook.hdb
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * 阅读 / 收听时长统计（按天聚合在 daily_stats）。
 *
 * 从 [HearBookProgress] 拆出来：统计只是按天累加，和阅读进度没有共享状态。
 */
class ReadingStatsStore(context: Context) {

    @Suppress("unused")
    private val ctx = context.applicationContext

    private val dao get() = hdb.dao()

    /** 统计日期键：daily_stats 主键格式 yyyy-MM-dd */
    private fun dayKey(offset: Int = 0): String {
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, -offset)
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
    }

    /** 记阅读秒数：daily_stats 只有按天维度，bookId 参数只为调用方兼容保留 */
    suspend fun addReadSeconds(bookId: String, sec: Int) {
        if (sec <= 0 || bookId.isBlank()) return
        dao.addDailyStats(dayKey(), read = sec, listen = 0)
    }

    /** 记收听秒数 */
    suspend fun addListenSeconds(bookId: String, sec: Int) {
        if (sec <= 0 || bookId.isBlank()) return
        dao.addDailyStats(dayKey(), read = 0, listen = sec)
    }

    /** 某天全部书的阅读秒数 */
    suspend fun readSeconds(offset: Int = 0): Int =
        dao.dailyStats(dayKey(offset))?.readSeconds ?: 0

    /** 某天全部书的收听秒数 */
    suspend fun listenSeconds(offset: Int = 0): Int =
        dao.dailyStats(dayKey(offset))?.listenSeconds ?: 0

    suspend fun weekReadSeconds(): Int =
        dao.dailyStatsRange(dayKey(6), dayKey(0)).sumOf { it.readSeconds }

    suspend fun weekListenSeconds(): Int =
        dao.dailyStatsRange(dayKey(6), dayKey(0)).sumOf { it.listenSeconds }
}
