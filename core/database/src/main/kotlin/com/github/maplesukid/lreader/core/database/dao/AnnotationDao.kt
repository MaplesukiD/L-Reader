package com.github.maplesukid.lreader.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.github.maplesukid.lreader.core.database.entity.AnnotationEntity

@Dao
abstract class AnnotationDao {

    @Insert
    abstract suspend fun insert(annotation: AnnotationEntity): Long

    @Query("SELECT * FROM annotation WHERE bookId = :bookId ORDER BY chapterIndex, startSentence, startChar")
    abstract suspend fun all(bookId: String): List<AnnotationEntity>

    @Query("SELECT * FROM annotation WHERE bookId = :bookId AND chapterIndex = :chapter ORDER BY startSentence, startChar")
    abstract suspend fun ofChapter(bookId: String, chapter: Int): List<AnnotationEntity>

    @Query("DELETE FROM annotation WHERE id = :id")
    abstract suspend fun delete(id: Long)

    @Query("UPDATE annotation SET note = :note WHERE id = :id")
    abstract suspend fun updateNote(id: Long, note: String)

    @Query("DELETE FROM annotation WHERE bookId = :bookId")
    abstract suspend fun deleteOfBook(bookId: String)
}
