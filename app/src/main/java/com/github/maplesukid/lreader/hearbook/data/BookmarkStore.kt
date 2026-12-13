package com.github.maplesukid.lreader.hearbook.data

import android.content.Context
import com.github.maplesukid.database.entities.hearbook.BookmarkEntity
import com.github.maplesukid.database.hearbook.hdb
import kotlinx.serialization.Serializable

/** 一条书签：章 + 章内字符偏移（和阅读进度同一套坐标），跳转时换算成句号 */
@Serializable
data class HearBookmark(
    val chapter: Int,
    val charOffset: Int,
    /** 所在句原文（最多一句），列表展示用 */
    val snippet: String = "",
    val createdAt: Long = 0L,
)

/**
 * 书签读写。和 AnnotationStore 同构（按书查/增/删），单独成类，
 * 和"划线 + 备注"是两套东西，别混在一起。
 */
class BookmarkStore(context: Context) {

    private val dao get() = hdb.dao()

    suspend fun list(bookId: String): List<HearBookmark> =
        dao.bookmarks(bookId).map { it.toModel() }

    suspend fun add(bookId: String, b: HearBookmark) {
        dao.insertBookmark(b.toEntity(bookId))
    }

    suspend fun remove(bookId: String, b: HearBookmark) {
        for (e in dao.bookmarks(bookId)) {
            if (e.chapter == b.chapter && e.charOffset == b.charOffset) {
                dao.deleteBookmark(e.id)
            }
        }
    }

    private fun BookmarkEntity.toModel(): HearBookmark = HearBookmark(
        chapter = chapter,
        charOffset = charOffset,
        snippet = snippet,
        createdAt = createdAt,
    )

    private fun HearBookmark.toEntity(bookId: String): BookmarkEntity = BookmarkEntity(
        bookId = bookId,
        chapter = chapter,
        charOffset = charOffset,
        snippet = snippet,
        createdAt = if (createdAt > 0L) createdAt else System.currentTimeMillis(),
    )
}
