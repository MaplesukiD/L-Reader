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
import com.github.maplesukid.lreader.core.data.TxtParser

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
            // 旧数据：书 + 章 + 进度；只填本版本存在的列（v4 起 book 有 script 等非空列）
            val bookCols = db.rawQuery("PRAGMA table_info(book)", null).use { c ->
                buildSet {
                    while (c.moveToNext()) add(c.getString(1))
                }
            }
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
                if ("script" in bookCols) put("script", "orig")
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
            // v2/v3 的 annotation 表没有 note 列，v3→v4 迁移后它自动变成空字符串；
            // v4 建出来的表自带 note 非空列，不带就插不进去，有该列时直接置空串。
            val annotationCols = db.rawQuery("PRAGMA table_info(annotation)", null).use { c ->
                buildSet {
                    while (c.moveToNext()) add(c.getString(1))
                }
            }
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
                if ("note" in annotationCols) put("note", "")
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

        // 数据库版本已升到 5：v2 库要走 2→3→4→5 整条链（Room 自动串联）
        val db = Room.databaseBuilder(
            ApplicationProvider.getApplicationContext(),
            HearBookDatabase::class.java,
            file.absolutePath,
        ).addMigrations(
            HearBookDatabase.MIGRATION_2_3,
            HearBookDatabase.MIGRATION_3_4,
            HearBookDatabase.MIGRATION_4_5,
            HearBookDatabase.MIGRATION_5_6,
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
            HearBookDatabase.MIGRATION_4_5,
            HearBookDatabase.MIGRATION_5_6,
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

    @Test
    fun migrate4To5KeepsDataAndAddsTables() = runBlocking {
        val file = newDbFile()
        createFromSchema("4.json", 4, file.absolutePath)
        // 塞一条旧统计：迁移后 bookId 记空串，老总量含义不变
        val raw = SQLiteDatabase.openDatabase(
            file.absolutePath, null,
            SQLiteDatabase.OPEN_READWRITE,
        )
        raw.execSQL(
            "INSERT INTO daily_stats (date, readSeconds, listenSeconds) VALUES ('2026-01-01', 60, 30)",
        )
        raw.setVersion(4)
        raw.close()

        val db = Room.databaseBuilder(
            ApplicationProvider.getApplicationContext(),
            HearBookDatabase::class.java,
            file.absolutePath,
        ).addMigrations(
            HearBookDatabase.MIGRATION_2_3,
            HearBookDatabase.MIGRATION_3_4,
            HearBookDatabase.MIGRATION_4_5,
            HearBookDatabase.MIGRATION_5_6,
        ).allowMainThreadQueries()
            .build()
        try {
            val dao = db.dao()
            // 旧数据还在：书、章、划线（带 note）
            assertEquals("旧书", dao.book("old-book")?.title)
            assertEquals("", dao.book("old-book")?.group)
            assertEquals("", dao.book("old-book")?.ftsRulesV)
            assertEquals("旧书正文内容。", dao.chapterContent("old-book", 0))
            assertEquals("", dao.chapterIndex("old-book").first().volume)
            val anns = dao.annotations("old-book")
            assertEquals(1, anns.size)
            // 老统计行：bookId 记空串，数值不动
            val stats = dao.dailyStatsRange("0000-00-00", "9999-99-99")
            assertEquals(1, stats.size)
            assertEquals("", stats[0].bookId)
            assertEquals(60, stats[0].readSeconds)
            assertEquals(30, stats[0].listenSeconds)
            // 新表可用：规则增删查
            val id = dao.upsertReplaceRule(
                com.github.maplesukid.database.entities.hearbook.ReplaceRuleEntity(
                    name = "测试", pattern = "x", replacement = "y",
                    scope = "all", enabled = true, sort = 0,
                )
            )
            assertTrue(id > 0)
            assertEquals(1, dao.replaceRules().size)
            dao.deleteReplaceRule(id)
            assertEquals(0, dao.replaceRules().size)
            // 新列可写
            dao.updateBookGroup("old-book", "仙侠")
            assertEquals("仙侠", dao.book("old-book")?.group)
            dao.updateBookFtsRulesV("old-book", "abc123")
            assertEquals("abc123", dao.book("old-book")?.ftsRulesV)
            // FTS 照常可用
            val raw2 = "旧书正文内容。"
            dao.insertFts(
                listOf(
                    com.github.maplesukid.database.entities.hearbook.ChapterFtsEntity(
                        "old-book", 0, 0, TxtParser.spaceForFts(raw2), raw2
                    )
                )
            )
            val hits = dao.searchFts("old-book", TxtParser.buildFtsQuery("正文")!!, 10)
            assertEquals(1, hits.size)
        } finally {
            db.close()
        }
    }

    @Test
    fun migration45DdlMatchesGeneratedSchema() {
        // MIGRATION_4_5 的建表语句必须和 Room 生成的 5.json 完全一致；
        // daily_stats 是重建的：生成器里的新表 CREATE 必须和迁移里的语句一致
        // （表名占位不同，比较时统一后再比）。
        // ALTER 只加列不改列，这里锁死 CREATE + 新列存在。
        val stream = javaClass.classLoader!!
            .getResourceAsStream("migration/5.json")
            ?: error("test resources 里找不到 migration/5.json")
        val schema = JSONObject(stream.bufferedReader().readText())
        val entities = schema.getJSONObject("database").getJSONArray("entities")
        var ruleSql: String? = null
        var dailySql: String? = null
        var chapterSql: String? = null
        var bookSql: String? = null
        for (i in 0 until entities.length()) {
            val e = entities.getJSONObject(i)
            when (e.getString("tableName")) {
                "replace_rule" -> ruleSql =
                    e.getString("createSql").replace("\${TABLE_NAME}", "replace_rule")
                "daily_stats" -> dailySql =
                    e.getString("createSql").replace("\${TABLE_NAME}", "daily_stats_new")
                "chapter" -> chapterSql = e.getString("createSql")
                "book" -> bookSql = e.getString("createSql")
            }
        }
        requireNotNull(ruleSql) { "5.json 里没有 replace_rule" }
        val norm = { s: String -> s.replace("\\s+".toRegex(), " ").trim() }
        assertEquals(norm(ruleSql!!), norm(HearBookDatabase.CREATE_REPLACE_RULE))
        requireNotNull(dailySql)
        val generatedNew = norm(dailySql!!)
        val expectedNew = norm(
            "CREATE TABLE IF NOT EXISTS `daily_stats_new` (" +
                "`date` TEXT NOT NULL, " +
                "`bookId` TEXT NOT NULL, " +
                "`readSeconds` INTEGER NOT NULL, " +
                "`listenSeconds` INTEGER NOT NULL, " +
                "PRIMARY KEY(`date`, `bookId`))",
        )
        assertEquals(expectedNew, generatedNew)
        require(chapterSql!!.contains("`volume` TEXT NOT NULL")) { "5.json 的 chapter 缺 volume 列" }
        require(bookSql!!.contains("`group` TEXT NOT NULL")) { "5.json 的 book 缺 group 列" }
        require(bookSql.contains("`ftsRulesV` TEXT NOT NULL")) { "5.json 的 book 缺 ftsRulesV 列" }
    }
}
