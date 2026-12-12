package com.github.maplesukid.lreader.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "book",
    indices = [Index("lastReadAt")],
)
data class BookEntity(
    @PrimaryKey val id: String,
    val title: String,
    val author: String,
    val totalChars: Int,
    val chapterCount: Int,
    val importedAt: Long,
    val lastReadAt: Long,
    val groupSize: Int = 100,
    val firstGroupSize: Int = 50,
    /** orig/hans/hant; stored as wire value, mapped to core.model.settings.Script. */
    val script: String = "orig",
    @ColumnInfo(name = "group")
    val group: String = "",
    /** Version of replace rules used to build the FTS index. */
    val ftsRulesV: String = "",
    val hasCover: Boolean = false,
    /** Imported books stay invisible until the FTS index is complete. */
    val published: Boolean = true,
)
