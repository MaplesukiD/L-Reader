package com.github.maplesukid.lreader.core.model.imports

/** One editable row in the import preview. The plan is immutable except for these UI-facing fields. */
data class ImportPlanChapter(
    var title: String,
    var drop: Boolean = false,
    var splitKeyword: String? = null,
)
