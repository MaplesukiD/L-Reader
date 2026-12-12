package com.github.maplesukid.lreader.core.database

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.github.maplesukid.lreader.core.database.entity.ChapterFtsEntity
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
class SearchDaoTest {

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

    private fun row(bookId: String, chapter: Int, sentence: Int, text: String, raw: String) =
        ChapterFtsEntity(
            bookId = bookId,
            idx = chapter,
            sent = sentence,
            text = text,
            raw = raw,
        )

    @Test
    fun `全文搜索命中且按章句稳定排序`() = runBlocking {
        val dao = db.searchDao()
        dao.insert(
            listOf(
                row("b1", 2, 0, "第 二 章 测 试", "第二章 测试"),
                row("b1", 1, 1, "这 是 测 试 句", "这是测试句"),
                row("b1", 1, -1, "第 一 章", "第一章"),
                row("b2", 0, 0, "别 的 书 测 试", "别的书测试"),
            ),
        )

        // 列限定短语查询（text:"..."）依赖真机 SQLite；Robolectric 仅用于验证排序与过滤，
        // 生产查询语法由 TocParser.buildFtsQuery 统一生成。
        val hits = dao.search("b1", "测 试", 10)

        assertEquals(listOf(1 to 1, 2 to 0), hits.map { it.idx to it.sent })
        assertTrue(hits.all { it.bookId == "b1" })
    }

    @Test
    fun `删除某书索引不影响其他书`() = runBlocking {
        val dao = db.searchDao()
        dao.insert(
            listOf(
                row("b1", 0, -1, "甲", "甲"),
                row("b2", 0, -1, "乙", "乙"),
            ),
        )

        dao.deleteOfBook("b1")

        assertEquals(1, dao.rowCount("b2"))
        assertEquals(0, dao.rowCount("b1"))
    }

    @Test
    fun `按书全量读取索引行保持顺序`() = runBlocking {
        val dao = db.searchDao()
        dao.insert(listOf(row("b1", 1, 0, "乙", "乙"), row("b1", 0, -1, "甲", "甲")))

        assertEquals(listOf("甲", "乙"), dao.all("b1").map { it.snippet })
    }
}
