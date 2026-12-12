package com.github.maplesukid.lreader.core.usecase

import com.github.maplesukid.lreader.core.data.api.BookCoverStore
import com.github.maplesukid.lreader.core.model.book.BookId

/** 读取书籍封面字节；没有封面返回 null（UI 回退到纯色书脊）。 */
class LoadBookCoverUseCase(
    private val covers: BookCoverStore,
) {
    suspend operator fun invoke(bookId: BookId): ByteArray? = covers.read(bookId)
}

/** 保存封面：限制体积，避免把超大原图直接塞进私有目录。 */
class SaveBookCoverUseCase(
    private val covers: BookCoverStore,
    private val maxBytes: Int = 8 * 1024 * 1024,
) {
    suspend operator fun invoke(bookId: BookId, bytes: ByteArray): Boolean {
        if (bytes.isEmpty() || bytes.size > maxBytes) return false
        return covers.save(bookId, bytes)
    }
}

class DeleteBookCoverUseCase(
    private val covers: BookCoverStore,
) {
    suspend operator fun invoke(bookId: BookId) = covers.delete(bookId)
}
