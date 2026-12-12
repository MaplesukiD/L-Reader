package com.github.maplesukid.lreader.core.model.chapter

/** Catalog projection: no chapter body. */
data class ChapterSummary(
    val index: Int,
    val title: String,
    val chars: Int,
    val plannedGroups: Int = 0,
    val volume: String = "",
)
