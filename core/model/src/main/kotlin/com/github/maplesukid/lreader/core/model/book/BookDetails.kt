package com.github.maplesukid.lreader.core.model.book

/** Detail-screen projection; chapter list is queried separately. */
data class BookDetails(
    val summary: BookSummary,
    val importedAtEpochMillis: Long = 0L,
)
