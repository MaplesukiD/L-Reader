package com.github.maplesukid.lreader.core.data.api

import com.github.maplesukid.lreader.core.model.book.BookId

/**
 * 阅读/收听时长统计。按天累加，查询侧只返回聚合值，不暴露 Room 行。
 */
interface ReadingStatsStore {
    suspend fun addReadSeconds(bookId: BookId, seconds: Int)

    suspend fun addListenSeconds(bookId: BookId, seconds: Int)

    suspend fun todayReadSeconds(bookId: BookId): Int

    suspend fun todayListenSeconds(bookId: BookId): Int

    suspend fun weekReadSeconds(bookId: BookId): Int

    suspend fun weekListenSeconds(bookId: BookId): Int

    suspend fun totalReadSeconds(bookId: BookId): Int

    suspend fun totalListenSeconds(bookId: BookId): Int

    /** 连续有阅读记录的天数（含今天，若今天还没读则从昨天往前数）。 */
    suspend fun readStreakDays(bookId: BookId): Int

    suspend fun deleteOfBook(bookId: BookId)
}
