package com.github.maplesukid.lreader.hearbook

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.github.maplesukid.database.dao.HearBookDao
import com.github.maplesukid.database.entities.hearbook.ChapterFtsEntity
import com.github.maplesukid.database.hearbook.HearBookDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.github.maplesukid.lreader.hearbook.data.TxtParser

/**
 * FTS 全文索引：中文子串能搜到、标题行能搜到、按章隔离、limit 生效。
 * 索引与查询都走 [TxtParser.spaceForFts]，同一套分词。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FtsDaoTest {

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

    private fun rows(bookId: String, idx: Int, title: String, vararg sentences: String) =
        buildList {
            add(ChapterFtsEntity(bookId, idx, -1, TxtParser.spaceForFts(title), title))
            sentences.forEachIndexed { i, s ->
                add(ChapterFtsEntity(bookId, idx, i, TxtParser.spaceForFts(s), s))
            }
        }

    @Test
    fun chineseSubstringMatchesInsideLongerToken() = runBlocking {
        dao.insertFts(
            rows("b1", 0, "第一章 夜谈", "今夜月色很好。", "他推开门走了进去。") +
                rows("b1", 1, "第二章 风起", "风把树叶吹落。")
        )
        // "月色" 是 "月色很好" 的子串：简单分词下搜不到，按字分词后必须能搜到
        val hits = dao.searchFts("b1", TxtParser.buildFtsQuery("月色")!!, 200)
        assertEquals(1, hits.size)
        assertEquals(0, hits[0].idx)
        assertEquals(0, hits[0].sent)
        // snippet 直接是原文句子，不带分词空格
        assertTrue(hits[0].snippet.contains("月色"))
    }

    @Test
    fun titleRowIsSearchable() = runBlocking {
        dao.insertFts(rows("b1", 3, "第三章 决战紫禁之巅", "正文。"))
        val hits = dao.searchFts("b1", TxtParser.buildFtsQuery("紫禁")!!, 200)
        assertEquals(1, hits.size)
        assertEquals(3, hits[0].idx)
        assertEquals(-1, hits[0].sent)
    }

    @Test
    fun bookIdIsolation() = runBlocking {
        dao.insertFts(rows("b1", 0, "第一章", "相同的句子。"))
        dao.insertFts(rows("b2", 0, "第一章", "相同的句子。"))
        val hits = dao.searchFts("b1", TxtParser.buildFtsQuery("相同")!!, 200)
        assertEquals(1, hits.size)
        assertEquals("b1", hits[0].bookId)
    }

    @Test
    fun limitIsRespected() = runBlocking {
        val all = ArrayList<ChapterFtsEntity>()
        for (i in 0 until 10) all += rows("b1", i, "第${i}章", "到处都有的词。")
        dao.insertFts(all)
        val hits = dao.searchFts("b1", TxtParser.buildFtsQuery("到处")!!, 3)
        assertEquals(3, hits.size)
    }

    @Test
    fun numericQueryDoesNotHitIndexColumns() = runBlocking {
        // idx/sent 里到处都是 0 和 1：不限定列的话搜 "1" 会把毫不相关的行也捞出来
        dao.insertFts(rows("b1", 0, "第一章", "纯中文句子。"))
        dao.insertFts(rows("b1", 1, "第二章", "另一句中文。"))
        val hits = dao.searchFts("b1", TxtParser.buildFtsQuery("不存在的词")!!, 200)
        assertEquals(0, hits.size)
        val hits2 = dao.searchFts("b1", "text:\"1\"", 200)
        // "1" 只出现在 idx/sent 数字列，不在 text 里：限定列后必须 0 条
        assertEquals(0, hits2.size)
    }
}
