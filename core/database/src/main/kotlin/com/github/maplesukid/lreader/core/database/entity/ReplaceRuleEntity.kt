package com.github.maplesukid.lreader.core.database.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "replace_rule")
data class ReplaceRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val pattern: String,
    val replacement: String,
    /** all/display/index wire value. */
    val scope: String = "all",
    val enabled: Boolean = true,
    val sort: Int = 0,
)
