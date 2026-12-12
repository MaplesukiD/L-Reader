package com.github.maplesukid.lreader.core.data

import com.github.maplesukid.lreader.core.data.api.ProgressStore
import com.github.maplesukid.lreader.core.database.LReaderDatabase
import com.github.maplesukid.lreader.core.database.entity.ChapterReadEntity
import com.github.maplesukid.lreader.core.database.entity.ProgressEntity
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.progress.ListeningPosition
import com.github.maplesukid.lreader.core.model.progress.ProgressSnapshot
import com.github.maplesukid.lreader.core.model.progress.ReadingPosition
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlin.math.roundToInt

class RoomProgressStore(
    private val db: LReaderDatabase,
) : ProgressStore {

    override fun observe(bookId: BookId): Flow<ProgressSnapshot?> = combine(
        db.progressDao().observeProgress(bookId.value),
        db.progressDao().observeListeningProgress(bookId.value),
    ) { text, audio ->
        if (text == null && audio == null) {
            null
        } else {
            ProgressSnapshot(
                bookId = bookId,
                reading = text?.toReadingPosition(),
                listening = audio?.toListeningPosition(),
                // percent 以 0f..1f 存库，快照对外是 0..100
                chapterPercent = text?.percent?.let { (it * 100).roundToInt().coerceIn(0, 100) } ?: 0,
            )
        }
    }

    override suspend fun reading(bookId: BookId): ReadingPosition? =
        db.progressDao().progress(bookId.value)?.toReadingPosition()

    override suspend fun listening(bookId: BookId): ListeningPosition? =
        db.progressDao().listeningProgress(bookId.value)?.toListeningPosition()

    override suspend fun saveReading(
        position: ReadingPosition,
        sentenceIndex: Int,
        chapterPercent: Float,
        nowEpochMillis: Long,
    ) {
        db.progressDao().mergeText(
            bookId = position.bookId.value,
            chapter = position.chapterIndex,
            charOffset = position.charOffset,
            sentenceIndex = sentenceIndex,
            now = nowEpochMillis,
        )
        if (chapterPercent >= 0f) {
            db.progressDao().mergePercent(
                bookId = position.bookId.value,
                chapter = position.chapterIndex,
                percent = chapterPercent.coerceIn(0f, 1f),
                now = nowEpochMillis,
            )
        }
    }

    override suspend fun saveListening(position: ListeningPosition, nowEpochMillis: Long) {
        db.progressDao().upsertListeningProgress(
            com.github.maplesukid.lreader.core.database.entity.AudioProgressEntity(
                bookId = position.bookId.value,
                chapter = position.chapterIndex,
                groupIndex = position.groupIndex,
                updatedAt = nowEpochMillis,
            )
        )
    }

    override suspend fun chapterReadPercents(bookId: BookId, chapterCount: Int): IntArray {
        val out = IntArray(chapterCount.coerceAtLeast(0))
        db.progressDao().chapterReads(bookId.value).forEach { row ->
            if (row.idx in out.indices) out[row.idx] = row.percent
        }
        return out
    }

    override suspend fun saveChapterReadPercent(
        bookId: BookId,
        chapterIndex: Int,
        percent: Int,
        nowEpochMillis: Long,
    ) {
        db.progressDao().upsertChapterReads(
            listOf(
                ChapterReadEntity(
                    bookId = bookId.value,
                    idx = chapterIndex,
                    percent = percent.coerceIn(0, 100),
                    lastAt = nowEpochMillis,
                )
            )
        )
    }

    override suspend fun allReadingPositions(): Map<BookId, ReadingPosition> =
        db.progressDao().allTextProgress().associate { row ->
            BookId(row.bookId) to ReadingPosition(
                bookId = BookId(row.bookId),
                chapterIndex = row.chapterIndex,
                charOffset = row.charOffset,
            )
        }
}
