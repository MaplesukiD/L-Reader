package com.github.maplesukid.lreader.core.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.github.maplesukid.lreader.core.database.LReaderDatabase
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.progress.ListeningPosition
import com.github.maplesukid.lreader.core.model.progress.ReadingPosition
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class RoomProgressStoreTest {

    private lateinit var db: LReaderDatabase
    private lateinit var store: RoomProgressStore

    private val bookId = BookId("b1")

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            LReaderDatabase::class.java,
        ).allowMainThreadQueries().build()
        store = RoomProgressStore(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `保存阅读进度同时写入章号偏移句号与百分比`() = runBlocking {
        store.saveReading(
            position = ReadingPosition(bookId, chapterIndex = 2, charOffset = 300),
            sentenceIndex = 12,
            chapterPercent = 0.25f,
            nowEpochMillis = 100,
        )

        val snapshot = store.observe(bookId).first()!!
        assertEquals(2, snapshot.reading?.chapterIndex)
        assertEquals(300, snapshot.reading?.charOffset)
        assertEquals(25, snapshot.chapterPercent)
    }

    @Test
    fun `百分比随同章新位置更新而不是清零`() = runBlocking {
        store.saveReading(ReadingPosition(bookId, 1, 100), sentenceIndex = 1, chapterPercent = 0.1f, nowEpochMillis = 1)
        store.saveReading(ReadingPosition(bookId, 1, 900), sentenceIndex = 9, chapterPercent = 0.9f, nowEpochMillis = 2)

        assertEquals(90, store.observe(bookId).first()!!.chapterPercent)
    }

    @Test
    fun `收听进度与阅读进度分开保存`() = runBlocking {
        store.saveReading(ReadingPosition(bookId, 1, 10), sentenceIndex = 0, chapterPercent = 0.1f, nowEpochMillis = 1)
        store.saveListening(ListeningPosition(bookId, chapterIndex = 3, groupIndex = 7), nowEpochMillis = 2)

        val snapshot = store.observe(bookId).first()!!
        assertEquals(1, snapshot.reading?.chapterIndex)
        assertEquals(3, snapshot.listening?.chapterIndex)
        assertEquals(7, snapshot.listening?.groupIndex)
    }
}
