package com.github.maplesukid.lreader.hearbook

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.github.maplesukid.database.entities.hearbook.AudioChapterEntity
import com.github.maplesukid.database.entities.hearbook.BookEntity
import com.github.maplesukid.database.entities.hearbook.ChapterEntity
import com.github.maplesukid.database.entities.hearbook.ProgressEntity
import com.github.maplesukid.database.hearbook.HearBookDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx
import java.io.File
import com.github.maplesukid.lreader.hearbook.data.HearBookRepository

/**
 * 重新分章：整本拼回纯文本再按当前规则重切。
 * 章/索引/音频/进度全部按新章重建（组界变了，旧音频与旧偏移作废）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ResplitTest {

    private val appCtx: Context
        get() = ApplicationProvider.getApplicationContext()

    private lateinit var db: HearBookDatabase
    private lateinit var repo: HearBookRepository

    @Before
    fun setUp() {
        appCtx.injectAsAppCtx()
        // 内存库隔离：不共用 hdb 文件单例，避免 Robolectric 下
        // 跨测试类复用同一文件 + @Transaction 并发的 connection pointer 错乱
        db = Room.inMemoryDatabaseBuilder(
            appCtx,
            HearBookDatabase::class.java,
        ).allowMainThreadQueries().build()
        repo = HearBookRepository(appCtx, db)
    }

    @After
    fun tearDown() {
        runCatching { db.close() }
        runCatching { File(File(appCtx.filesDir, "hearbook"), "rs1").deleteRecursively() }
    }

    private fun seedBook() = runBlocking {
        val dao = db.dao()
        dao.upsertBook(
            BookEntity(
                id = "rs1", title = "重分测试", author = "", coverPath = null,
                totalChars = 40, chapterCount = 2, importedAt = 1L, lastReadAt = 1L,
            )
        )
        // 正文必须带标题行：resplit 只拼 content 重切，不带标题就切不回两章
        dao.upsertChapters(
            listOf(
                ChapterEntity("rs1", 0, "第一章", 20, "第一章\n第一章内容。", 1),
                ChapterEntity("rs1", 1, "第二章", 20, "第二章\n第二章内容。", 1),
            )
        )
        dao.upsertProgress(ProgressEntity("rs1", 1, 5, 0, 50f, 1L))
        dao.upsertAudioChapter(AudioChapterEntity("rs1", 0, "sig", true, 1L))
        Unit
    }

    @Test
    fun resplitReplacesChaptersAndClearsAudioAndProgress() = runBlocking {
        seedBook()
        val n = repo.resplitBook("rs1")
        assertEquals(2, n)

        // 章节按新规则重建（标题原样回来）
        val titles = db.dao().chapterIndex("rs1").map { it.title }
        assertEquals(listOf("第一章", "第二章"), titles)
        // 旧进度清空（偏移已失效）
        assertNull(db.dao().progress("rs1"))
        // 旧音频行清空
        assertNull(db.dao().audioChapter("rs1", 0))
    }

    @Test
    fun resplitGroupsByVolume() = runBlocking {
        val dao = db.dao()
        dao.upsertBook(
            BookEntity(
                id = "rs1", title = "卷测试", author = "", coverPath = null,
                totalChars = 60, chapterCount = 1, importedAt = 1L, lastReadAt = 1L,
            )
        )
        dao.upsertChapters(
            listOf(
                ChapterEntity(
                    "rs1", 0, "全文", 60,
                    "第一卷 星尘\n第一章 启程\n内容一。\n\n第二卷 月海\n第二章 归来\n内容二。",
                    2,
                )
            )
        )
        val n = repo.resplitBook("rs1")
        assertEquals(2, n)
        val vols = db.dao().chapterIndex("rs1").map { it.volume }
        assertEquals(listOf("第一卷", "第二卷"), vols)
        // FTS 跟着重建，能查到新章
        val hits = repo.searchFts("rs1", "归来", 10)
        assertEquals(1, hits.size)
        assertEquals(1, hits[0].chapter)
    }
}
