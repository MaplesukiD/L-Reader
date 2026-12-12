package com.github.maplesukid.lreader.core.database.entity

import androidx.room.Entity
import androidx.room.Index

@Entity(
    tableName = "audio_chapter",
    primaryKeys = ["bookId", "idx"],
    indices = [Index("updatedAt")],
)
data class AudioChapterEntity(
    val bookId: String,
    val idx: Int,
    val signature: String,
    val done: Boolean,
    val updatedAt: Long,
)

@Entity(
    tableName = "audio_group",
    primaryKeys = ["bookId", "idx", "g"],
)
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
