package com.github.maplesukid.lreader.core.data.api

import com.github.maplesukid.lreader.core.model.book.BookId

/**
 * 书籍封面：以字节流暴露，不返回文件路径/File，实现由 core:data 负责落盘。
 */
interface BookCoverStore {
    suspend fun has(bookId: BookId): Boolean

    suspend fun read(bookId: BookId): ByteArray?

    suspend fun save(bookId: BookId, bytes: ByteArray): Boolean

    suspend fun delete(bookId: BookId)
}
