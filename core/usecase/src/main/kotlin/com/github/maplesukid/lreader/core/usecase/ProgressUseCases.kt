package com.github.maplesukid.lreader.core.usecase

import com.github.maplesukid.lreader.core.data.api.ProgressStore
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.progress.ListeningPosition
import com.github.maplesukid.lreader.core.model.progress.ReadingPosition

class SaveReadingProgressUseCase(
    private val progress: ProgressStore,
) {
    suspend operator fun invoke(
        position: ReadingPosition,
        sentenceIndex: Int,
        chapterPercent: Float,
        nowEpochMillis: Long,
    ) = progress.saveReading(position, sentenceIndex, chapterPercent, nowEpochMillis)
}

class SaveListeningProgressUseCase(
    private val progress: ProgressStore,
) {
    suspend operator fun invoke(position: ListeningPosition, nowEpochMillis: Long) =
        progress.saveListening(position, nowEpochMillis)

    suspend fun observe(bookId: BookId) = progress.observe(bookId)
}
