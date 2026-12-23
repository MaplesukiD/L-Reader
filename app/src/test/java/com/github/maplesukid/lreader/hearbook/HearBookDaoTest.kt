package com.github.maplesukid.lreader.hearbook

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.github.maplesukid.database.dao.HearBookDao
import com.github.maplesukid.database.entities.hearbook.AudioChapterEntity
import com.github.maplesukid.database.entities.hearbook.AudioProgressEntity
import com.github.maplesukid.database.entities.hearbook.BookEntity
import com.github.maplesukid.database.entities.hearbook.ChapterEntity
import com.github.maplesukid.database.entities.hearbook.ProgressEntity
import com.github.maplesukid.database.hearbook.HearBookDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HearBookDaoTest {

    private lateinit var db: HearBookDatabase
    private lateinit var dao: HearBookDao

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            HearBookDatabase::class.java,
        ).allowMainThreadQueries().build()
        dao = db.dao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun book(id: String, chapterCount: Int = 3) = BookEntity(
        id = id,
        title = "书-$id",
        author = "",
        coverPath = null,
        totalChars = 3000,
        chapterCount = chapterCount,
        importedAt = 1L,
        lastReadAt = 1L,
    )

    private fun chapter(id: String, idx: Int) = ChapterEntity(
        bookId = id, idx = idx, title = "第${idx + 1}章", chars = 1000, content = "正文$idx",
    )

    @Test
    fun textProgressMergeOnlyTouchesTextColumns() = runBlocking {
        dao.upsertBook(book("b1"))
        dao.upsertProgress(ProgressEntity("b1", 1, 10, 1, 5f, 1L))
        dao.upsertAudioProgress(AudioProgressEntity("b1", chapter = 3, group = 7, updatedAt = 1L))

        dao.mergeTextProgress("b1", chapter = 2, charOffset = 99, sentenceIndex = 4, now = 2L)

        val p = dao.progress("b1")!!
        assertEquals(2, p.chapterIndex)
        assertEquals(99, p.charOffset)
        assertEquals(4, p.sentenceIndex)

        // 收听进度独立表，不能被文字进度覆盖
        val a = dao.audioProgress("b1")!!
        assertEquals(3, a.chapter)
        assertEquals(7, a.group)
    }

    @Test
    fun percentMergeOnlyAppliesToSameChapter() = runBlocking {
        dao.upsertBook(book("b1"))
        dao.upsertProgress(ProgressEntity("b1", 1, 10, 1, 5f, 1L))

        dao.mergePercent("b1", chapter = 1, percent = 50f, now = 2L)
        assertEquals(50f, dao.progress("b1")!!.percent)

        // 已切到别的章：旧章的百分比回调不能把当前记录改回去
        dao.mergePercent("b1", chapter = 2, percent = 90f, now = 3L)
        assertEquals(1, dao.progress("b1")!!.chapterIndex)
        assertEquals(50f, dao.progress("b1")!!.percent)
    }

    @Test
    fun audioProgressSurvivesUntilBookDeleted() = runBlocking {
        dao.upsertBook(book("b1"))
        dao.upsertAudioProgress(AudioProgressEntity("b1", 2, 5, 1L))
        assertNotNull(dao.audioProgress("b1"))

        dao.deleteAudioProgressOfChapter("b1", 2)
        assertNull(dao.audioProgress("b1"))

        dao.upsertAudioProgress(AudioProgressEntity("b1", 2, 5, 1L))
        dao.deleteBookCascade("b1")
        assertNull(dao.audioProgress("b1"))
    }

    @Test
    fun cleanupRemovesIncompleteImportsAndTheirChildren() = runBlocking {
        dao.upsertBook(book("half", chapterCount = 0))
        dao.upsertChapters(listOf(chapter("half", 0)))
        dao.upsertAudioChapter(AudioChapterEntity("half", 0, "", "sig", false, 0L))
        dao.upsertAudioProgress(AudioProgressEntity("half", 0, 0, 1L))

        dao.upsertBook(book("full", chapterCount = 1))
        dao.upsertChapters(listOf(chapter("full", 0)))

        dao.cleanupIncompleteImports()

        assertNull("半成品书应被删除", dao.book("half"))
        assertEquals(0, dao.chapterCount("half"))
        assertNull(dao.audioChapter("half", 0))
        assertNull(dao.audioProgress("half"))

        assertNotNull("完整书必须保留", dao.book("full"))
        assertEquals(1, dao.chapterCount("full"))
    }

    @Test
    fun allTextProgressMatchesPerBookLoop() = runBlocking {
        dao.upsertBook(book("b1"))
        dao.upsertBook(book("b2"))
        dao.upsertBook(book("b3"))
        dao.upsertProgress(ProgressEntity("b1", 1, 10, 2, 5f, 1L))
        dao.upsertProgress(ProgressEntity("b3", 0, 0, 0, 0f, 1L))
        // b2 没有进度行：两边都是 null

        val all = dao.allTextProgress()
        assertEquals(setOf("b1", "b3"), all.map { it.bookId }.toSet())
        val m = all.associate { it.bookId to (it.chapterIndex to it.sentenceIndex) }
        assertEquals(1 to 2, m["b1"])
        assertEquals(0 to 0, m["b3"])

        for (b in listOf("b1", "b2", "b3")) {
            val one = dao.progress(b)?.let { it.chapterIndex to it.sentenceIndex }
            assertEquals("书 $b 两边必须一致", one, m[b])
        }
    }

    @Test
    fun dailyStatsArePerBook() = runBlocking {
        dao.upsertBook(book("b1"))
        dao.upsertBook(book("b2"))
        dao.addDailyStats("2026-01-01", "b1", read = 60, listen = 10)
        dao.addDailyStats("2026-01-01", "b2", read = 30, listen = 0)
        dao.addDailyStats("2026-01-02", "b1", read = 20, listen = 0)

        // 同天同书累加
        dao.addDailyStats("2026-01-01", "b1", read = 5, listen = 5)
        assertEquals(65, dao.dailyStats("2026-01-01", "b1")!!.readSeconds)
        assertEquals(15, dao.dailyStats("2026-01-01", "b1")!!.listenSeconds)
        // 另一本书不受影响
        assertEquals(30, dao.dailyStats("2026-01-01", "b2")!!.readSeconds)
        // 按天汇总含两本书
        val day = dao.dailyStatsRange("2026-01-01", "2026-01-01")
        assertEquals(95, day.sumOf { it.readSeconds })
        assertEquals(15, day.sumOf { it.listenSeconds })
    }

    @Test
    fun deleteBookCascadeClearsEveryTable() = runBlocking {
        dao.upsertBook(book("b1"))
        dao.upsertChapters(listOf(chapter("b1", 0), chapter("b1", 1)))
        dao.upsertProgress(ProgressEntity("b1", 0, 0, 0, 0f, 1L))
        dao.upsertAudioProgress(AudioProgressEntity("b1", 0, 0, 1L))
        dao.upsertAudioChapter(AudioChapterEntity("b1", 0, "", "sig", false, 1L))

        dao.deleteBookCascade("b1")

        assertNull(dao.book("b1"))
        assertEquals(0, dao.chapterCount("b1"))
        assertNull(dao.progress("b1"))
        assertNull(dao.audioProgress("b1"))
        assertNull(dao.audioChapter("b1", 0))
    }

    @Test
    fun chapterContentsBatchQueriesMatchPerChapterRead() = runBlocking {
        dao.upsertBook(book("b1", chapterCount = 5))
        dao.upsertBook(book("b2", chapterCount = 2))
        dao.upsertChapters((0 until 5).map { chapter("b1", it) })
        dao.upsertChapters((0 until 2).map { chapter("b2", it) })

        val rangeRows = dao.chapterContentsRange("b1", 1, 4)
        assertEquals(listOf(1, 2, 3), rangeRows.map { it.idx })
        assertEquals(listOf("正文1", "正文2", "正文3"), rangeRows.map { it.content })

        val sparseRows = dao.chapterContentsByIndices("b1", listOf(4, 0, 2, 99))
        assertEquals(listOf(0, 2, 4), sparseRows.map { it.idx })
        assertEquals(listOf("正文0", "正文2", "正文4"), sparseRows.map { it.content })
    }
}
