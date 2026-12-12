package com.github.maplesukid.lreader.core.database.entity

import androidx.room.Entity

@Entity(tableName = "chapter", primaryKeys = ["bookId", "idx"])
data class ChapterEntity(
    val bookId: String,
    val idx: Int,
    val title: String,
    val chars: Int,
    val content: String,
    val plannedGroups: Int = 0,
    val volume: String = "",
)
