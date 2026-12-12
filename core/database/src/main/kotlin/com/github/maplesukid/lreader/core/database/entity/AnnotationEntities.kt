package com.github.maplesukid.lreader.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "annotation",
    indices = [Index("bookId"), Index(value = ["bookId", "chapterIndex"])],
)
data class AnnotationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val bookId: String,
    val chapterIndex: Int,
    val startSentence: Int,
    val startChar: Int,
    val endSentence: Int,
    val endChar: Int,
    val text: String = "",
    val style: Int,
    val createdAt: Long,
    val note: String = "",
)

@Entity(
    tableName = "bookmark",
    indices = [Index("bookId"), Index(value = ["bookId", "chapter"])],
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val bookId: String,
    val chapter: Int,
    val charOffset: Int,
    val snippet: String = "",
    val createdAt: Long,
)
