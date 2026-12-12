package com.github.maplesukid.lreader.core.usecase

import com.github.maplesukid.lreader.core.data.api.ReadingStatsStore
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.stats.ReadingStats

/** 阅读统计快照（今天/本周/累计/连续天数）。 */
class ObserveReadingStatsUseCase(
    private val stats: ReadingStatsStore,
) {
    suspend operator fun invoke(bookId: BookId): ReadingStats = ReadingStats(
        todayReadSeconds = stats.todayReadSeconds(bookId),
        todayListenSeconds = stats.todayListenSeconds(bookId),
        weekReadSeconds = stats.weekReadSeconds(bookId),
        weekListenSeconds = stats.weekListenSeconds(bookId),
        totalReadSeconds = stats.totalReadSeconds(bookId),
        totalListenSeconds = stats.totalListenSeconds(bookId),
        streakDays = stats.readStreakDays(bookId),
    )
}

/** 阅读计时：页面按秒上报，这里只做过滤与转发。 */
class RecordReadingSecondsUseCase(
    private val stats: ReadingStatsStore,
) {
    suspend operator fun invoke(bookId: BookId, seconds: Int) {
        if (seconds <= 0) return
        stats.addReadSeconds(bookId, seconds)
    }
}

/** 收听计时：由播放会话在切章/停止时上报。 */
class RecordListeningSecondsUseCase(
    private val stats: ReadingStatsStore,
) {
    suspend operator fun invoke(bookId: BookId, seconds: Int) {
        if (seconds <= 0) return
        stats.addListenSeconds(bookId, seconds)
    }
}
