package com.github.maplesukid.lreader.core.model.progress

import com.github.maplesukid.lreader.core.model.book.BookId

/** Reading position uses a chapter-local character offset. Sentence indexes are caches, not truth. */
data class ReadingPosition(
    val bookId: BookId,
    val chapterIndex: Int,
    val charOffset: Int,
) {
    init {
        require(chapterIndex >= 0) { "chapterIndex must be >= 0" }
        require(charOffset >= 0) { "charOffset must be >= 0" }
    }
}

/** Listening position is chapter + generated group. */
data class ListeningPosition(
    val bookId: BookId,
    val chapterIndex: Int,
    val groupIndex: Int,
) {
    init {
        require(chapterIndex >= 0) { "chapterIndex must be >= 0" }
        require(groupIndex >= 0) { "groupIndex must be >= 0" }
    }
}
