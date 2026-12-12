package com.github.maplesukid.lreader.core.data.api

import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.progress.ListeningPosition
import com.github.maplesukid.lreader.core.model.progress.ProgressSnapshot
import com.github.maplesukid.lreader.core.model.progress.ReadingPosition
import kotlinx.coroutines.flow.Flow

interface ProgressStore {
    fun observe(bookId: BookId): Flow<ProgressSnapshot?>

    suspend fun reading(bookId: BookId): ReadingPosition?
    suspend fun listening(bookId: BookId): ListeningPosition?

    suspend fun saveReading(
        position: ReadingPosition,
        sentenceIndex: Int,
        chapterPercent: Float,
        nowEpochMillis: Long,
    )

    suspend fun saveListening(position: ListeningPosition, nowEpochMillis: Long)

    suspend fun chapterReadPercents(bookId: BookId, chapterCount: Int): IntArray
    suspend fun saveChapterReadPercent(
        bookId: BookId,
        chapterIndex: Int,
        percent: Int,
        nowEpochMillis: Long,
    )

    suspend fun allReadingPositions(): Map<BookId, ReadingPosition>
}
