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
 * v2 → v3 真迁移测试：按 schemas/2.json 的 DDL 建出 v2 库（带旧数据），
 * 再用 Room v3 + MIGRATION_2_3 打开。
 *
 * - 2.json 是构建时导出的 v2 真实 DDL，不是手写的；
 * - Room 打开时会自动校验身份哈希 + 迁移后 schema，不匹配直接抛异常；
 * - 迁移后旧数据必须还在，chapter_fts 必须可写可查。
 *
 * 3.json 只用于开发期对照（schemas 目录里看得见），测试不读它：
 * 读了也没用——Room 启动时已经拿编译进代码的实体定义校验过一遍了。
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

    /** 用 2.json 的建表语句建 v2 库，并塞一条旧数据 */
    private fun createV2(path: String) {
        val stream = javaClass.classLoader!!
            .getResourceAsStream("migration/2.json")
            ?: error("test resources 里找不到 migration/2.json")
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
            db.version = 2
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
            db.close()
        }
    }

    @Test
    fun migrate2To3KeepsDataAndEnablesFts() = runBlocking {
        val file = newDbFile()
        createV2(file.absolutePath)

        val db = Room.databaseBuilder(
            ApplicationProvider.getApplicationContext(),
            HearBookDatabase::class.java,
            file.absolutePath,
        ).addMigrations(HearBookDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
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
}
