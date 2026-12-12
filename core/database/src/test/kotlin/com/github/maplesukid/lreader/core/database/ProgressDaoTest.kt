package com.github.maplesukid.lreader.core.database

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.github.maplesukid.lreader.core.database.entity.AudioProgressEntity
import com.github.maplesukid.lreader.core.database.entity.ProgressEntity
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
@Config(sdk = [33])
class ProgressDaoTest {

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

    @Test
    fun `文本进度首次合并会创建行`() = runBlocking {
        val dao = db.progressDao()

        dao.mergeText("b1", chapter = 3, charOffset = 120, sentenceIndex = 7, now = 10)

        val row = dao.progress("b1")!!
        assertEquals(3, row.chapterIndex)
        assertEquals(120, row.charOffset)
        assertEquals(7, row.sentenceIndex)
    }

    @Test
    fun `百分比只在同一章内更新`() = runBlocking {
        val dao = db.progressDao()
        dao.upsert(ProgressEntity("b1", chapterIndex = 1, charOffset = 10, sentenceIndex = 2, percent = 0f, updatedAt = 1))

        dao.mergePercent("b1", chapter = 1, percent = 0.5f, now = 2)
        assertEquals(0.5f, dao.progress("b1")!!.percent, 0.0001f)

        dao.mergePercent("b1", chapter = 2, percent = 0.9f, now = 3)
        assertEquals(0.5f, dao.progress("b1")!!.percent, 0.0001f)
    }

    @Test
    fun `文本进度与收听进度互不覆盖`() = runBlocking {
        val dao = db.progressDao()
        dao.mergeText("b1", chapter = 4, charOffset = 50, sentenceIndex = 1, now = 1)
        dao.upsertListeningProgress(AudioProgressEntity(bookId = "b1", chapter = 2, groupIndex = 6, updatedAt = 2))

        assertEquals(4, dao.progress("b1")!!.chapterIndex)
        assertEquals(6, dao.listeningProgress("b1")!!.groupIndex)
    }

    @Test
    fun `删除书进度后查询为空`() = runBlocking {
        val dao = db.progressDao()
        dao.mergeText("b1", 0, 0, 0, 1)
        assertNotNull(dao.progress("b1"))

        dao.delete("b1")
        dao.deleteListeningProgressOfBook("b1")

        assertNull(dao.progress("b1"))
        assertNull(dao.listeningProgress("b1"))
    }
}
