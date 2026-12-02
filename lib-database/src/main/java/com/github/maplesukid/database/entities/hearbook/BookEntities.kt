package com.github.maplesukid.database.entities.hearbook

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 阅读域实体（一期）。全部物理删除，无软删字段、无外键。
 * 旧 systts/plugin/replace 实体在二期提交里删除；本文件为纯新增，不影响现有编译。
 */

@Entity(tableName = "book")
data class BookEntity(
    /** UUID，绝不复用 */
    @PrimaryKey val id: String,
    val title: String,
    val author: String,
    val coverPath: String?,
    val totalChars: Int,
    val chapterCount: Int,
    val importedAt: Long,
    val lastReadAt: Long,
    val groupSize: Int = 400,
    val firstGroupSize: Int = 120,
)

@Entity(tableName = "chapter", primaryKeys = ["bookId", "idx"])
data class ChapterEntity(
    val bookId: String,
    val idx: Int,
    val title: String,
    val chars: Int,
    val content: String,
    /** 导入时按分组规则算好的计划组数：目录页直接用，不再解析正文 */
    val plannedGroups: Int = 0,
)

/** 只查索引时的轻量投影，避免把正文读进内存 */
data class ChapterIndexRow(
    val idx: Int,
    val title: String,
    val chars: Int,
    val plannedGroups: Int,
)

@Entity(tableName = "progress")
data class ProgressEntity(
    @PrimaryKey val bookId: String,
    val chapterIndex: Int,
    /** 唯一定位依据（章内字符偏移） */
    val charOffset: Int,
    /** 仅渲染缓存，不参与定位 */
    val sentenceIndex: Int,
    val percent: Float,
    val updatedAt: Long,
)

/**
 * 收听进度：和阅读进度彻底分开。
 * 阅读位置在 progress（章 + 字符偏移），收听位置在这里（章 + 组）。
 */
@Entity(tableName = "audio_progress")
data class AudioProgressEntity(
    @PrimaryKey val bookId: String,
    val chapter: Int,
    val group: Int,
    val updatedAt: Long,
)

@Entity(tableName = "chapter_read", primaryKeys = ["bookId", "idx"])
data class ChapterReadEntity(
    val bookId: String,
    val idx: Int,
    val percent: Int,
    val lastAt: Long,
)

@Entity(tableName = "annotation", indices = [Index("bookId")])
data class AnnotationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val bookId: String,
    val chapterIndex: Int,
    val startSentence: Int,
    val startChar: Int,
    val endSentence: Int,
    val endChar: Int,
    /** 摘录文本（起点处原文），划线列表展示用 */
    val text: String = "",
    val style: Int,
    val createdAt: Long,
)

@Entity(tableName = "daily_stats")
data class DailyStatsEntity(
    /** yyyy-MM-dd */
    @PrimaryKey val date: String,
    val readSeconds: Int,
    val listenSeconds: Int,
)

@Entity(tableName = "audio_chapter", primaryKeys = ["bookId", "idx"])
data class AudioChapterEntity(
    val bookId: String,
    val idx: Int,
    val signature: String,
    val done: Boolean,
    val updatedAt: Long,
)

@Entity(tableName = "audio_group", primaryKeys = ["bookId", "idx", "g"])
data class AudioGroupEntity(
    val bookId: String,
    val idx: Int,
    val g: Int,
    val s0: Int,
    val s1: Int,
    val chars: Int,
    val durMs: Int,
    val bytes: Long,
)
