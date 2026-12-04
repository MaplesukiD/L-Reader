package com.github.maplesukid.lreader.hearbook

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.github.maplesukid.database.hearbook.HearBookDatabase
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * 真迁移测试：按 schemas/{version}.json 的 DDL 建出旧库（带旧数据），
 * 再用 Room 新版本 + MIGRATION_x_y 打开。
 *
 * - json 是构建时导出的真实 DDL，不是手写的；
 * - Room 打开时会自动校验身份哈希 + 迁移后 schema，不匹配直接抛异常；
 * - 迁移后旧数据必须还在，新表/新列必须可用。
 *
 * 3.json/4.json 只用于开发期对照（schemas 目录里看得见）+ DDL 锁死测试；
 * 真迁移的正确性由 Room 启动校验保证。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MigrationTest {

    private val dbFiles = mutableListOf<File>()

    @After
    fun tearDown() {
        dbFiles.forEach { runCatching { File(it.path + "-journal").delete() } }
        dbFiles.forEach { runCatching { it.delete() } }
        dbFiles.clear()
    }

    private fun newDbFile(): File {
        val dir = ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir
        val f = File(dir, "migrate-2-3-${System.nanoTime()}.db")
        dbFiles.add(f)
        return f
    }

    /** 用 schemas/{version}.json 的建表语句建旧库，并塞一条旧数据（书 + 章） */
    private fun createFromSchema(jsonName: String, version: Int, path: String) {
        val stream = javaClass.classLoader!!
            .getResourceAsStream("migration/$jsonName")
            ?: error("test resources 里找不到 migration/$jsonName")
        val schema = JSONObject(stream.bufferedReader().readText())
        val db = SQLiteDatabase.openOrCreateDatabase(path, null)
        db.beginTransaction()
        try {
            val entities = schema.getJSONObject("database").getJSONArray("entities")
            for (i in 0 until entities.length()) {
                var sql = entities.getJSONObject(i).getString("createSql")
                sql = sql.replace("\${TABLE_NAME}", entities.getJSONObject(i).getString("tableName"))
                db.execSQL(sql)
            }
            for (q in schema.getJSONObject("database").optJSONArray("setupQueries")?.let { arr ->
                (0 until arr.length()).map { arr.getString(it) }
            }.orEmpty()) {
                if (q.isNotBlank()) db.execSQL(q)
            }
            // 旧数据：书 + 章 + 进度
            val book = ContentValues().apply {
                put("id", "old-book")
                put("title", "旧书")
                put("author", "")
                putNull("coverPath")
                put("totalChars", 100)
                put("chapterCount", 1)
                put("importedAt", 1L)
                put("lastReadAt", 1L)
                put("groupSize", 400)
                put("firstGroupSize", 120)
            }
            db.insertOrThrow("book", null, book)
            val chapter = ContentValues().apply {
                put("bookId", "old-book")
                put("idx", 0)
                put("title", "第一章")
                put("chars", 100)
                put("content", "旧书正文内容。")
                put("plannedGroups", 1)
            }
            db.insertOrThrow("chapter", null, chapter)
            // 顺手塞一条旧划线：验证迁移后还在。
            // 注意不带 note 列插（v2/v3 的 annotation 表都没有 note），
            // v3→v4 迁移后它应该自动变成空字符串。
            val annotation = ContentValues().apply {
                put("bookId", "old-book")
                put("chapterIndex", 0)
                put("startSentence", 0)
                put("startChar", 0)
                put("endSentence", 0)
                put("endChar", 5)
                put("text", "旧书正")
                put("style", 0)
                put("createdAt", 1L)
            }
            db.insertOrThrow("annotation", null, annotation)
            db.version = version
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
            db.close()
        }
    }

    @Test
    fun migrate2To3KeepsDataAndEnablesFts() = runBlocking {
        val file = newDbFile()
        createFromSchema("2.json", 2, file.absolutePath)

        // 数据库版本已升到 4：v2 库要走 2→3→4 整条链（Room 自动串联）
        val db = Room.databaseBuilder(
            ApplicationProvider.getApplicationContext(),
            HearBookDatabase::class.java,
            file.absolutePath,
        ).addMigrations(
            HearBookDatabase.MIGRATION_2_3,
            HearBookDatabase.MIGRATION_3_4,
        ).allowMainThreadQueries()
            .build()
        try {
            val dao = db.dao()
            // 旧数据还在
            assertEquals("旧书", dao.book("old-book")?.title)
            assertEquals("旧书正文内容。", dao.chapterContent("old-book", 0))
            // FTS 表可用：写一行，MATCH 能查到
            val raw = "旧书正文内容。"
            dao.insertFts(
                listOf(
                    com.github.maplesukid.database.entities.hearbook.ChapterFtsEntity(
                        "old-book", 0, 0, TxtParser.spaceForFts(raw), raw
                    )
                )
            )
            val hits = dao.searchFts("old-book", TxtParser.buildFtsQuery("正文")!!, 10)
            assertEquals(1, hits.size)
            assertEquals(0, hits[0].idx)
            assertEquals(0, hits[0].sent)
        } finally {
            db.close()
        }
    }

    @Test
    fun migrationDdlMatchesGeneratedSchema() {
        // MIGRATION_2_3 里手写的 CREATE 必须和 Room 生成的 3.json 完全一致，
        // 否则就是"我以为的表结构"和"Room 以为的表结构"两张皮。
        // Room 启动校验只管最终状态对不对，不管迁移 SQL 是不是多余/缺失，
        // 所以这里单独锁死迁移语句本身。
        val stream = javaClass.classLoader!!
            .getResourceAsStream("migration/3.json")
            ?: error("test resources 里找不到 migration/3.json")
        val schema = JSONObject(stream.bufferedReader().readText())
        val entities = schema.getJSONObject("database").getJSONArray("entities")
        var expected: String? = null
        for (i in 0 until entities.length()) {
            val e = entities.getJSONObject(i)
            if (e.getString("tableName") == "chapter_fts") {
                expected = e.getString("createSql").replace("\${TABLE_NAME}", "chapter_fts")
            }
        }
        requireNotNull(expected) { "3.json 里没有 chapter_fts" }
        val norm = { s: String -> s.replace("\\s+".toRegex(), " ").trim() }
        assertEquals(norm(expected!!), norm(HearBookDatabase.CREATE_CHAPTER_FTS))
    }

    @Test
    fun migrate3To4KeepsDataAndAddsBookmark() = runBlocking {
        val file = newDbFile()
        createFromSchema("3.json", 3, file.absolutePath)

        val db = Room.databaseBuilder(
            ApplicationProvider.getApplicationContext(),
            HearBookDatabase::class.java,
            file.absolutePath,
        ).addMigrations(
            HearBookDatabase.MIGRATION_2_3,
            HearBookDatabase.MIGRATION_3_4,
        ).allowMainThreadQueries()
            .build()
        try {
            val dao = db.dao()
            // 旧数据还在：书、章、划线（带 note 列，默认空）
            assertEquals("旧书", dao.book("old-book")?.title)
            assertEquals("旧书正文内容。", dao.chapterContent("old-book", 0))
            val anns = dao.annotations("old-book")
            assertEquals(1, anns.size)
            assertEquals("", anns[0].note)
            // 书签表可用：增删查
            val id = dao.insertBookmark(
                com.github.maplesukid.database.entities.hearbook.BookmarkEntity(
                    bookId = "old-book", chapter = 0, charOffset = 42,
                    snippet = "旧书正文", createdAt = 1L,
                )
            )
            assertTrue(id > 0)
            assertEquals(1, dao.bookmarks("old-book").size)
            dao.deleteBookmark(id)
            assertEquals(0, dao.bookmarks("old-book").size)
            // 备注可写
            dao.updateAnnotationNote("old-book", 0, 0, 0, 0, 5, "好看")
            assertEquals("好看", dao.annotations("old-book").first().note)
            // 简繁设置默认原文，可切换
            assertEquals("orig", dao.book("old-book")?.script)
            dao.updateBookScript("old-book", "hant")
            assertEquals("hant", dao.book("old-book")?.script)
        } finally {
            db.close()
        }
    }

    @Test
    fun migration34DdlMatchesGeneratedSchema() {
        // MIGRATION_3_4 的建表语句必须和 Room 生成的 4.json 完全一致；
        // ALTER 只加列不改列，这里只锁 CREATE 部分 + 新列存在。
        val stream = javaClass.classLoader!!
            .getResourceAsStream("migration/4.json")
            ?: error("test resources 里找不到 migration/4.json")
        val schema = JSONObject(stream.bufferedReader().readText())
        val entities = schema.getJSONObject("database").getJSONArray("entities")
        var bookmarkSql: String? = null
        var annotationSql: String? = null
        var bookSql: String? = null
        for (i in 0 until entities.length()) {
            val e = entities.getJSONObject(i)
            when (e.getString("tableName")) {
                "bookmark" -> bookmarkSql =
                    e.getString("createSql").replace("\${TABLE_NAME}", "bookmark")
                "annotation" -> annotationSql =
                    e.getString("createSql").replace("\${TABLE_NAME}", "annotation")
                "book" -> bookSql =
                    e.getString("createSql").replace("\${TABLE_NAME}", "book")
            }
        }
        requireNotNull(bookmarkSql) { "4.json 里没有 bookmark" }
        val norm = { s: String -> s.replace("\\s+".toRegex(), " ").trim() }
        assertEquals(norm(bookmarkSql!!), norm(HearBookDatabase.CREATE_BOOKMARK))
        require(annotationSql!!.contains("`note` TEXT NOT NULL")) { "4.json 的 annotation 缺 note 列" }
        require(bookSql!!.contains("`script` TEXT NOT NULL")) { "4.json 的 book 缺 script 列" }
    }
}
