package com.github.maplesukid.lreader.core.data

import android.content.Context
import com.github.maplesukid.lreader.core.data.api.BookCommands
import com.github.maplesukid.lreader.core.data.api.BookCoverStore
import com.github.maplesukid.lreader.core.model.book.BookId
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 书籍封面落盘：私有目录 covers/{bookId}.img，数据库只存 hasCover 标记。
 * 对外只暴露字节流，路径不出模块。
 */
class FileBookCoverStore(
    context: Context,
    private val books: BookCommands,
) : BookCoverStore {

    private val dir: File = File(context.applicationContext.filesDir, "covers").apply { mkdirs() }

    private fun fileOf(bookId: BookId): File = File(dir, "${bookId.value}.img")

    override suspend fun has(bookId: BookId): Boolean = withContext(Dispatchers.IO) {
        fileOf(bookId).isFile && fileOf(bookId).length() > 0
    }

    override suspend fun read(bookId: BookId): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            val file = fileOf(bookId)
            if (!file.isFile) null else file.readBytes()
        }.getOrNull()
    }

    override suspend fun save(bookId: BookId, bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        val saved = withContext(Dispatchers.IO) {
            runCatching {
                val target = fileOf(bookId)
                val tmp = File(dir, "${bookId.value}.tmp")
                tmp.writeBytes(bytes)
                if (target.exists()) target.delete()
                tmp.renameTo(target) && target.length() > 0
            }.getOrDefault(false)
        }
        if (saved) runCatching { books.setHasCover(bookId, true) }
        return saved
    }

    override suspend fun delete(bookId: BookId) {
        withContext(Dispatchers.IO) { runCatching { fileOf(bookId).delete() } }
        runCatching { books.setHasCover(bookId, false) }
    }
}
