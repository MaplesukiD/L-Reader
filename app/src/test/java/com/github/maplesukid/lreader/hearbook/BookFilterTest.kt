package com.github.maplesukid.lreader.hearbook

import com.github.maplesukid.database.entities.hearbook.BookEntity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.github.maplesukid.lreader.hearbook.data.isCompleteBook

class BookFilterTest {

    private fun book(chapterCount: Int) = BookEntity(
        id = "b",
        title = "测试",
        author = "",
        coverPath = null,
        totalChars = 0,
        chapterCount = chapterCount,
        importedAt = 1L,
        lastReadAt = 1L,
    )

    @Test
    fun incompleteImportIsHidden() {
        assertFalse("chapterCount == 0 是导入半成品", book(0).isCompleteBook())
    }

    @Test
    fun completedBookIsVisible() {
        assertTrue(book(1).isCompleteBook())
        assertTrue(book(300).isCompleteBook())
    }
}
