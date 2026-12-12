package com.github.maplesukid.lreader.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.github.maplesukid.lreader.core.database.entity.AudioProgressEntity
import com.github.maplesukid.lreader.core.database.entity.ChapterReadEntity
import com.github.maplesukid.lreader.core.database.entity.ProgressEntity
import com.github.maplesukid.lreader.core.database.entity.ProgressTextRow
import kotlinx.coroutines.flow.Flow

@Dao
abstract class ProgressDao {

    @Query("SELECT * FROM progress WHERE bookId = :bookId")
    abstract suspend fun progress(bookId: String): ProgressEntity?

    @Query("SELECT * FROM progress WHERE bookId = :bookId")
    abstract fun observeProgress(bookId: String): Flow<ProgressEntity?>

    @Query("SELECT bookId, chapterIndex, charOffset, sentenceIndex FROM progress")
    abstract suspend fun allTextProgress(): List<ProgressTextRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsert(progress: ProgressEntity)

    /** Text progress only; audio progress lives in its own table. */
    @Transaction
    open suspend fun mergeText(
        bookId: String,
        chapter: Int,
        charOffset: Int,
        sentenceIndex: Int,
        now: Long,
    ) {
        val old = progress(bookId) ?: ProgressEntity(bookId, 0, 0, 0, 0f, now)
        upsert(
            old.copy(
                chapterIndex = chapter,
                charOffset = charOffset,
                sentenceIndex = sentenceIndex,
                updatedAt = now,
            )
        )
    }

    @Transaction
    open suspend fun mergePercent(bookId: String, chapter: Int, percent: Float, now: Long) {
        val old = progress(bookId) ?: return
        if (old.chapterIndex != chapter) return
        upsert(old.copy(percent = percent, updatedAt = now))
    }

    @Query("DELETE FROM progress WHERE bookId = :bookId")
    abstract suspend fun delete(bookId: String)

    // chapter_read

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertChapterReads(reads: List<ChapterReadEntity>)

    @Query("SELECT * FROM chapter_read WHERE bookId = :bookId")
    abstract suspend fun chapterReads(bookId: String): List<ChapterReadEntity>

    @Query("SELECT percent FROM chapter_read WHERE bookId = :bookId AND idx = :idx")
    abstract suspend fun chapterReadPercent(bookId: String, idx: Int): Int?

    @Query("DELETE FROM chapter_read WHERE bookId = :bookId")
    abstract suspend fun deleteChapterReads(bookId: String)

    // listening progress

    @Query("SELECT * FROM audio_progress WHERE bookId = :bookId")
    abstract suspend fun listeningProgress(bookId: String): AudioProgressEntity?

    @Query("SELECT * FROM audio_progress WHERE bookId = :bookId")
    abstract fun observeListeningProgress(bookId: String): Flow<AudioProgressEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertListeningProgress(entity: AudioProgressEntity)

    @Query("DELETE FROM audio_progress WHERE bookId = :bookId")
    abstract suspend fun deleteListeningProgressOfBook(bookId: String)

    @Query("DELETE FROM audio_progress WHERE bookId = :bookId AND chapter = :chapter")
    abstract suspend fun deleteListeningProgressOfChapter(bookId: String, chapter: Int)

    @Query("DELETE FROM audio_progress")
    abstract suspend fun deleteAllListeningProgress()
}
