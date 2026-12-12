package com.github.maplesukid.lreader.core.data

import com.github.maplesukid.lreader.core.data.api.AudioChapterState
import com.github.maplesukid.lreader.core.data.api.AudioChapterTouch
import com.github.maplesukid.lreader.core.data.api.AudioGroupMeta
import com.github.maplesukid.lreader.core.data.api.AudioMetadataStore
import com.github.maplesukid.lreader.core.database.LReaderDatabase
import com.github.maplesukid.lreader.core.database.entity.AudioChapterEntity
import com.github.maplesukid.lreader.core.database.entity.AudioGroupEntity
import com.github.maplesukid.lreader.core.model.book.BookId

class RoomAudioMetadataStore(
    private val db: LReaderDatabase,
) : AudioMetadataStore {

    override suspend fun chapter(bookId: BookId, chapterIndex: Int): AudioChapterState? {
        val row = db.audioDao().chapter(bookId.value, chapterIndex) ?: return null
        return AudioChapterState(
            signature = row.signature,
            done = row.done,
            updatedAtEpochMillis = row.updatedAt,
            groups = groups(bookId, chapterIndex),
        )
    }

    override suspend fun beginChapter(
        bookId: BookId,
        chapterIndex: Int,
        signature: String,
        nowEpochMillis: Long,
    ): Boolean {
        val current = db.audioDao().chapterSignature(bookId.value, chapterIndex)
        if (current == signature) return false
        db.audioDao().deleteGroupsOfChapter(bookId.value, chapterIndex)
        db.audioDao().upsertChapter(
            AudioChapterEntity(
                bookId = bookId.value,
                idx = chapterIndex,
                signature = signature,
                done = false,
                updatedAt = nowEpochMillis,
            )
        )
        return true
    }

    override suspend fun markReady(
        bookId: BookId,
        chapterIndex: Int,
        signature: String,
        nowEpochMillis: Long,
    ) {
        db.audioDao().upsertChapter(
            AudioChapterEntity(
                bookId = bookId.value,
                idx = chapterIndex,
                signature = signature,
                done = true,
                updatedAt = nowEpochMillis,
            )
        )
    }

    override suspend fun saveGroups(bookId: BookId, chapterIndex: Int, groups: List<AudioGroupMeta>) {
        if (groups.isEmpty()) return
        db.audioDao().upsertGroups(
            groups.map {
                AudioGroupEntity(
                    bookId = bookId.value,
                    idx = chapterIndex,
                    g = it.index,
                    s0 = it.sentenceStart,
                    s1 = it.sentenceEnd,
                    chars = it.chars,
                    durMs = it.durationMs,
                    bytes = it.bytes,
                )
            }
        )
    }

    override suspend fun bytesOfBook(bookId: BookId): Long =
        db.audioDao().bytesOfBook(bookId.value)

    override suspend fun allBytes(): Long = db.audioDao().allBytes()

    override suspend fun touches(bookId: BookId): List<AudioChapterTouch> =
        db.audioDao().touches(bookId.value).map {
            AudioChapterTouch(it.idx, it.updatedAt)
        }

    override suspend fun touchChapter(bookId: BookId, chapterIndex: Int, nowEpochMillis: Long) {
        db.audioDao().touchChapter(bookId.value, chapterIndex, nowEpochMillis)
    }

    override suspend fun deleteChapter(bookId: BookId, chapterIndex: Int) {
        db.audioDao().deleteGroupsOfChapter(bookId.value, chapterIndex)
        db.audioDao().deleteChapter(bookId.value, chapterIndex)
    }

    override suspend fun deleteBook(bookId: BookId) {
        db.audioDao().deleteGroupsOfBook(bookId.value)
        db.audioDao().deleteChaptersOfBook(bookId.value)
    }

    private suspend fun groups(bookId: BookId, chapterIndex: Int): List<AudioGroupMeta> =
        db.audioDao().groups(bookId.value, chapterIndex).map {
            AudioGroupMeta(
                index = it.g,
                sentenceStart = it.s0,
                sentenceEnd = it.s1,
                chars = it.chars,
                durationMs = it.durMs,
                bytes = it.bytes,
            )
        }
}
