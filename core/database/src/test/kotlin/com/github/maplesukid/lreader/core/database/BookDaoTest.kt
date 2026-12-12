package com.github.maplesukid.lreader.core.database

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.github.maplesukid.lreader.core.database.entity.BookEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class BookDaoTest {

    private lateinit var db: LReaderDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            LReaderDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun book(
        id: String,
        lastReadAt: Long,
        published: Boolean = true,
    ) = BookEntity(
        id = id,
        title = "书-$id",
        author = "",
        totalChars = 10,
        chapterCount = 1,
        importedAt = lastReadAt,
        lastReadAt = lastReadAt,
        published = published,
    )

    @Test
    fun `书架只返回已发布书籍并按最近阅读排序`() = runBlocking {
        val dao = db.bookDao()
        dao.upsert(book("old", lastReadAt = 1))
        dao.upsert(book("new", lastReadAt = 5))
        dao.upsert(book("draft", lastReadAt = 9, published = false))

        val shelf = dao.observeShelf().first()

        assertEquals(listOf("new", "old"), shelf.map { it.id })
    }

    @Test
    fun `发布后草稿进入书架`() = runBlocking {
        val dao = db.bookDao()
        dao.upsert(book("draft", lastReadAt = 1, published = false))
        assertTrue(dao.observeShelf().first().isEmpty())

        dao.publish("draft")

        assertEquals(listOf("draft"), dao.observeShelf().first().map { it.id })
        assertEquals(0, dao.isUnpublished("draft"))
    }

    @Test
    fun `未发布草稿可按导入时间清理`() = runBlocking {
        val dao = db.bookDao()
        dao.upsert(book("draft", lastReadAt = 1, published = false))

        assertEquals(listOf("draft"), dao.unpublishedIds(cutoff = 10))

        dao.deleteUnpublished("draft")
        assertTrue(dao.observeShelf().first().isEmpty())
    }

    @Test
    fun `改名与最近阅读时间写入生效`() = runBlocking {
        val dao = db.bookDao()
        dao.upsert(book("b1", lastReadAt = 1))

        dao.rename("b1", "新名字")
        dao.touch("b1", 42)

        val stored = dao.book("b1")!!
        assertEquals("新名字", stored.title)
        assertEquals(42, stored.lastReadAt)
    }
}
