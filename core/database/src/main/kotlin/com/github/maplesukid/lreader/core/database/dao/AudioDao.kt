package com.github.maplesukid.lreader.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.github.maplesukid.lreader.core.database.entity.AudioChapterEntity
import com.github.maplesukid.lreader.core.database.entity.AudioGroupEntity
import com.github.maplesukid.lreader.core.database.entity.ChapterTouchRow

@Dao
abstract class AudioDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertChapter(chapter: AudioChapterEntity)

    @Query("SELECT * FROM audio_chapter WHERE bookId = :bookId AND idx = :idx")
    abstract suspend fun chapter(bookId: String, idx: Int): AudioChapterEntity?

    @Query("SELECT signature FROM audio_chapter WHERE bookId = :bookId AND idx = :idx")
    abstract suspend fun chapterSignature(bookId: String, idx: Int): String?

    @Query("DELETE FROM audio_chapter WHERE bookId = :bookId AND idx = :idx")
    abstract suspend fun deleteChapter(bookId: String, idx: Int)

    @Query("DELETE FROM audio_chapter WHERE bookId = :bookId")
    abstract suspend fun deleteChaptersOfBook(bookId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertGroups(groups: List<AudioGroupEntity>)

    @Query("SELECT * FROM audio_group WHERE bookId = :bookId AND idx = :idx ORDER BY g")
    abstract suspend fun groups(bookId: String, idx: Int): List<AudioGroupEntity>

    @Query("DELETE FROM audio_group WHERE bookId = :bookId AND idx = :idx")
    abstract suspend fun deleteGroupsOfChapter(bookId: String, idx: Int)

    @Query("DELETE FROM audio_group WHERE bookId = :bookId")
    abstract suspend fun deleteGroupsOfBook(bookId: String)

    @Query("SELECT COALESCE(SUM(bytes), 0) FROM audio_group WHERE bookId = :bookId")
    abstract suspend fun bytesOfBook(bookId: String): Long

    @Query("SELECT COALESCE(SUM(bytes), 0) FROM audio_group")
    abstract suspend fun allBytes(): Long

    @Query("SELECT idx, updatedAt FROM audio_chapter WHERE bookId = :bookId")
    abstract suspend fun touches(bookId: String): List<ChapterTouchRow>

    @Query("UPDATE audio_chapter SET updatedAt = :now WHERE bookId = :bookId AND idx = :chapter")
    abstract suspend fun touchChapter(bookId: String, chapter: Int, now: Long)
}
