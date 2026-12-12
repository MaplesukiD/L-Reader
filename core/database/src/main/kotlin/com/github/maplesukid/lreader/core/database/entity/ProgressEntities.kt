package com.github.maplesukid.lreader.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "progress")
data class ProgressEntity(
    @PrimaryKey val bookId: String,
    val chapterIndex: Int,
    /** Authoritative position: chapter-local character offset. */
    val charOffset: Int,
    /** Render cache only; never use for positioning. */
    val sentenceIndex: Int,
    val percent: Float,
    val updatedAt: Long,
)

@Entity(tableName = "chapter_read", primaryKeys = ["bookId", "idx"])
data class ChapterReadEntity(
    val bookId: String,
    val idx: Int,
    val percent: Int,
    val lastAt: Long,
)

@Entity(tableName = "audio_progress", primaryKeys = ["bookId"])
data class AudioProgressEntity(
    val bookId: String,
    val chapter: Int,
    val groupIndex: Int,
    val updatedAt: Long,
)

@Entity(
    tableName = "daily_stats",
    primaryKeys = ["date", "bookId"],
    indices = [Index("bookId")],
)
data class DailyStatsEntity(
    /** yyyy-MM-dd */
    val date: String,
    val bookId: String,
    val readSeconds: Int,
    val listenSeconds: Int,
)
