package com.github.maplesukid.lreader.core.data.api

import com.github.maplesukid.lreader.core.model.book.BookId

data class AudioGroupMeta(
    val index: Int,
    val sentenceStart: Int,
    val sentenceEnd: Int,
    val chars: Int,
    val durationMs: Int,
    val bytes: Long = 0L,
)

data class AudioChapterState(
    val signature: String,
    val done: Boolean,
    val updatedAtEpochMillis: Long,
    val groups: List<AudioGroupMeta>,
)

/** Database metadata for generated audio; file paths and bytes-on-disk live in core:audio. */
interface AudioMetadataStore {
    suspend fun chapter(bookId: BookId, chapterIndex: Int): AudioChapterState?

    /** Returns true when the signature changed and a new bucket must be generated. */
    suspend fun beginChapter(
        bookId: BookId,
        chapterIndex: Int,
        signature: String,
        nowEpochMillis: Long,
    ): Boolean

    suspend fun markReady(bookId: BookId, chapterIndex: Int, signature: String, nowEpochMillis: Long)

    suspend fun saveGroups(bookId: BookId, chapterIndex: Int, groups: List<AudioGroupMeta>)

    suspend fun bytesOfBook(bookId: BookId): Long
    suspend fun allBytes(): Long
    suspend fun touches(bookId: BookId): List<AudioChapterTouch>

    suspend fun touchChapter(bookId: BookId, chapterIndex: Int, nowEpochMillis: Long)

    suspend fun deleteChapter(bookId: BookId, chapterIndex: Int)
    suspend fun deleteBook(bookId: BookId)
}

data class AudioChapterTouch(
    val chapterIndex: Int,
    val updatedAtEpochMillis: Long,
)
