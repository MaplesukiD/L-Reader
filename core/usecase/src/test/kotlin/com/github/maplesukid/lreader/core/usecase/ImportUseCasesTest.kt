package com.github.maplesukid.lreader.core.usecase

import com.github.maplesukid.lreader.core.data.api.ImportStore
import com.github.maplesukid.lreader.core.data.api.NewBook
import com.github.maplesukid.lreader.core.data.api.NewChapter
import com.github.maplesukid.lreader.core.data.api.SearchDocument
import com.github.maplesukid.lreader.core.data.api.SearchIndexStore
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.settings.Script
import com.github.maplesukid.lreader.core.text.TocParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportUseCasesTest {

    private class FakeImportStore : ImportStore {
        var committedBook: NewBook? = null
        var committedChapters: List<NewChapter> = emptyList()
        val published = mutableListOf<BookId>()
        val cancelled = mutableListOf<BookId>()

        override suspend fun commit(book: NewBook, chapters: List<NewChapter>) {
            committedBook = book
            committedChapters = chapters
        }

        override suspend fun publish(bookId: BookId) {
            published += bookId
        }

        override suspend fun cancel(bookId: BookId) {
            cancelled += bookId
        }

        override suspend fun cleanupIncomplete(importedBefore: Long) = Unit
    }

    private class FakeSearchIndex : SearchIndexStore {
        var documents: List<SearchDocument> = emptyList()
        var replacedFor: BookId? = null

        override suspend fun replace(bookId: BookId, documents: List<SearchDocument>) {
            replacedFor = bookId
            this.documents = documents
        }
    }

    private val toc = TocParser.defaultTocGroup()

    private val sampleText = """
        第一章 开端
        这是第一段内容。
        这是第二段内容。
        第二章 继续
        第二章正文。
    """.trimIndent()

    @Test
    fun `预览只解析标题不写库`() {
        val preview = PreviewImportUseCase()(sampleText, toc)

        assertTrue(preview.chapters.isNotEmpty())
        assertTrue(preview.totalChars > 0)
    }

    @Test
    fun `提交先写章节与索引再发布`() = runBlocking {
        val store = FakeImportStore()
        val index = FakeSearchIndex()
        val useCase = CommitImportUseCase(store, index)

        val bookId = useCase(
            sampleText,
            ImportOptions(
                title = "测试书",
                author = "作者",
                script = Script.ORIGINAL,
                toc = toc,
                groupSize = 100,
                firstGroupSize = 50,
                replaceRules = emptyList(),
                importedAtEpochMillis = 1_000L,
            ),
        )

        assertEquals("测试书", store.committedBook?.title)
        assertTrue(store.committedChapters.isNotEmpty())
        assertEquals(bookId, index.replacedFor)
        assertTrue(index.documents.any { it.sentenceIndex == -1 })
        assertEquals(listOf(bookId), store.published)
    }

    @Test
    fun `取消导入转发到存储`() = runBlocking {
        val store = FakeImportStore()

        CancelImportUseCase(store)(BookId("b1"))

        assertEquals(listOf(BookId("b1")), store.cancelled)
    }
}
