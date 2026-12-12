package com.github.maplesukid.lreader.core.model.stats

/** 单本书的阅读统计快照（秒）。 */
data class ReadingStats(
    val todayReadSeconds: Int = 0,
    val todayListenSeconds: Int = 0,
    val weekReadSeconds: Int = 0,
    val weekListenSeconds: Int = 0,
    val totalReadSeconds: Int = 0,
    val totalListenSeconds: Int = 0,
    val streakDays: Int = 0,
) {
    val todaySeconds: Int get() = todayReadSeconds + todayListenSeconds
    val weekSeconds: Int get() = weekReadSeconds + weekListenSeconds
    val totalSeconds: Int get() = totalReadSeconds + totalListenSeconds
}
