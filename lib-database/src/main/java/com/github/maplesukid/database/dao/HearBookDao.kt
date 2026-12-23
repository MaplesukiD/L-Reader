package com.github.maplesukid.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.github.maplesukid.database.entities.hearbook.AnnotationEntity
import com.github.maplesukid.database.entities.hearbook.AudioChapterEntity
import com.github.maplesukid.database.entities.hearbook.AudioGroupEntity
import com.github.maplesukid.database.entities.hearbook.AudioProgressEntity
import com.github.maplesukid.database.entities.hearbook.BookEntity
import com.github.maplesukid.database.entities.hearbook.BookmarkEntity
import com.github.maplesukid.database.entities.hearbook.ChapterEntity
import com.github.maplesukid.database.entities.hearbook.ChapterFtsEntity
import com.github.maplesukid.database.entities.hearbook.ChapterIndexRow
import com.github.maplesukid.database.entities.hearbook.ChapterReadEntity
import com.github.maplesukid.database.entities.hearbook.DailyStatsEntity
import com.github.maplesukid.database.entities.hearbook.ProgressEntity
import com.github.maplesukid.database.entities.hearbook.ReplaceRuleEntity
import com.github.maplesukid.database.entities.hearbook.ProgressTextRow
import kotlinx.coroutines.flow.Flow

/**
 * 阅读域 DAO（一期）。
 *
 * - 不建外键，删除一律走 [deleteBookCascade] 的固定顺序手删。
 * - 用抽象类而不是接口：`@Transaction` 只有在非抽象实现上才会生效。
 */
@Dao
abstract class HearBookDao {

    // ---------------- book ----------------

    @Query("SELECT * FROM book ORDER BY lastReadAt DESC")
    abstract fun books(): Flow<List<BookEntity>>

    @Query("SELECT * FROM book WHERE id = :id")
    abstract suspend fun book(id: String): BookEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertBook(book: BookEntity)

    @Query("UPDATE book SET lastReadAt = :at WHERE id = :id")
    abstract suspend fun touchBook(id: String, at: Long)

    /** 流式导入收尾：解析完才知道总字数与章数 */
    @Query("UPDATE book SET totalChars = :chars, chapterCount = :count WHERE id = :id")
    abstract suspend fun updateBookStats(id: String, chars: Int, count: Int)

    @Query("UPDATE book SET title = :title WHERE id = :id")
    abstract suspend fun renameBook(id: String, title: String)

    @Query("UPDATE book SET script = :script WHERE id = :id")
    abstract suspend fun updateBookScript(id: String, script: String)

    @Query("UPDATE book SET `group` = :group WHERE id = :id")
    abstract suspend fun updateBookGroup(id: String, group: String)

    @Query("UPDATE book SET ftsRulesV = :version WHERE id = :id")
    abstract suspend fun updateBookFtsRulesV(id: String, version: String)

    // ---------------- chapter ----------------

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertChapters(chapters: List<ChapterEntity>)

    /** 只查索引，不读正文 */
    @Query("SELECT idx, title, chars, plannedGroups, volume FROM chapter WHERE bookId = :bookId ORDER BY idx")
    abstract suspend fun chapterIndex(bookId: String): List<ChapterIndexRow>

    @Query("SELECT content FROM chapter WHERE bookId = :bookId AND idx = :idx")
    abstract suspend fun chapterContent(bookId: String, idx: Int): String?

    /** 按连续区间批量只读正文（供全书定向性别采样分批扫盘，避免逐章查库） */
    @Query("SELECT idx, content FROM chapter WHERE bookId = :bookId AND idx >= :fromIdx AND idx < :toIdx ORDER BY idx")
    abstract suspend fun chapterContentsRange(bookId: String, fromIdx: Int, toIdx: Int): List<ChapterContentRow>

    /** 按离散章号集合批量只读正文（单次 IN 建议 <= 200 章） */
    @Query("SELECT idx, content FROM chapter WHERE bookId = :bookId AND idx IN (:indices) ORDER BY idx")
    abstract suspend fun chapterContentsByIndices(bookId: String, indices: List<Int>): List<ChapterContentRow>

    @Query("SELECT COUNT(*) FROM chapter WHERE bookId = :bookId")
    abstract suspend fun chapterCount(bookId: String): Int

    // ---------------- progress ----------------

    @Query("SELECT * FROM progress WHERE bookId = :bookId")
    abstract suspend fun progress(bookId: String): ProgressEntity?

    /** 书架聚合：一次查出所有书的阅读位置（章 + 分句下标） */
    @Query("SELECT bookId, chapterIndex, sentenceIndex FROM progress")
    abstract suspend fun allTextProgress(): List<ProgressTextRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertProgress(progress: ProgressEntity)

    /**
     * 文字进度：只改文字相关列，读改写在同一事务里，避免和音频进度互相覆盖。
     */
    @Transaction
    open suspend fun mergeTextProgress(
        bookId: String, chapter: Int, charOffset: Int, sentenceIndex: Int, now: Long,
    ) {
        val old = progress(bookId) ?: ProgressEntity(bookId, 0, 0, 0, 0f, now)
        upsertProgress(
            old.copy(
                chapterIndex = chapter,
                charOffset = charOffset,
                sentenceIndex = sentenceIndex,
                updatedAt = now,
            )
        )
    }

    /** 章内百分比：只改 percent，且仅当仍在同一章 */
    @Transaction
    open suspend fun mergePercent(bookId: String, chapter: Int, percent: Float, now: Long) {
        val old = progress(bookId) ?: return
        if (old.chapterIndex != chapter) return
        upsertProgress(old.copy(percent = percent, updatedAt = now))
    }

    // ---------------- chapter_read ----------------

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertChapterReads(reads: List<ChapterReadEntity>)

    @Query("SELECT * FROM chapter_read WHERE bookId = :bookId")
    abstract suspend fun chapterReads(bookId: String): List<ChapterReadEntity>

    @Query("SELECT percent FROM chapter_read WHERE bookId = :bookId AND idx = :idx")
    abstract suspend fun chapterReadPercent(bookId: String, idx: Int): Int?

    // ---------------- daily_stats ----------------

    /**
     * 按日期+书累加。拆成「读 + 写」两步而不是用 SQLite 的 UPSERT 语法：
     * `ON CONFLICT ... DO UPDATE` 需要 SQLite 3.24（Android 11+），
     * 本 App minSdk 21，老系统上会直接抛语法错误。
     * v5 以前攒的总量 bookId 记 ""（不知道是哪本书的），查总数时一起算。
     */
    @Query("SELECT * FROM daily_stats WHERE date = :date AND bookId = :bookId")
    abstract suspend fun dailyStats(date: String, bookId: String): DailyStatsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertDailyStats(stats: DailyStatsEntity)

    /** 累加一条统计；不存在则插入。整体在事务里执行。 */
    @Transaction
    open suspend fun addDailyStats(date: String, bookId: String, read: Int, listen: Int) {
        val old = dailyStats(date, bookId)
        upsertDailyStats(
            DailyStatsEntity(
                date = date,
                bookId = bookId,
                readSeconds = (old?.readSeconds ?: 0) + read,
                listenSeconds = (old?.listenSeconds ?: 0) + listen,
            )
        )
    }

    @Query("SELECT * FROM daily_stats WHERE date >= :from AND date <= :to ORDER BY date")
    abstract suspend fun dailyStatsRange(from: String, to: String): List<DailyStatsEntity>

    @Query("SELECT COALESCE(SUM(readSeconds), 0) FROM daily_stats WHERE bookId = :bookId")
    abstract suspend fun totalReadSecondsOfBook(bookId: String): Int

    @Query("SELECT COALESCE(SUM(listenSeconds), 0) FROM daily_stats WHERE bookId = :bookId")
    abstract suspend fun totalListenSecondsOfBook(bookId: String): Int

    @Query("SELECT date FROM daily_stats WHERE bookId = :bookId AND readSeconds > 0 ORDER BY date DESC")
    abstract suspend fun readDatesDescending(bookId: String): List<String>

    @Query("DELETE FROM daily_stats WHERE bookId = :bookId")
    abstract suspend fun deleteDailyStatsOfBook(bookId: String)

    // ---------------- replace_rule ----------------

    @Query("SELECT * FROM replace_rule ORDER BY sort, id")
    abstract suspend fun replaceRules(): List<ReplaceRuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertReplaceRule(rule: ReplaceRuleEntity): Long

    @Query("DELETE FROM replace_rule WHERE id = :id")
    abstract suspend fun deleteReplaceRule(id: Long)

    @Query("DELETE FROM replace_rule")
    abstract suspend fun clearReplaceRules()

    // ---------------- annotation ----------------

    @Insert
    abstract suspend fun insertAnnotation(annotation: AnnotationEntity): Long

    @Query("SELECT * FROM annotation WHERE bookId = :bookId ORDER BY chapterIndex, startSentence, startChar")
    abstract suspend fun annotations(bookId: String): List<AnnotationEntity>

    @Query("SELECT * FROM annotation WHERE chapterIndex = :chapter AND bookId = :bookId ORDER BY startSentence, startChar")
    abstract suspend fun annotationsOfChapter(bookId: String, chapter: Int): List<AnnotationEntity>

    @Query("DELETE FROM annotation WHERE id = :id")
    abstract suspend fun deleteAnnotation(id: Long)

    @Query("UPDATE annotation SET note = :note WHERE chapterIndex = :chapter AND bookId = :bookId AND startSentence = :startSentence AND startChar = :startChar AND endSentence = :endSentence AND endChar = :endChar")
    abstract suspend fun updateAnnotationNote(bookId: String, chapter: Int, startSentence: Int, startChar: Int, endSentence: Int, endChar: Int, note: String)

    // ---------------- bookmark ----------------

    @Insert
    abstract suspend fun insertBookmark(bookmark: BookmarkEntity): Long

    @Query("SELECT * FROM bookmark WHERE bookId = :bookId ORDER BY chapter, charOffset")
    abstract suspend fun bookmarks(bookId: String): List<BookmarkEntity>

    @Query("DELETE FROM bookmark WHERE id = :id")
    abstract suspend fun deleteBookmark(id: Long)

    @Query("DELETE FROM bookmark WHERE bookId = :bookId")
    abstract suspend fun deleteBookmarksOfBook(bookId: String)

    // ---------------- audio_chapter ----------------

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertAudioChapter(chapter: AudioChapterEntity)

    @Query("SELECT * FROM audio_chapter WHERE bookId = :bookId AND idx = :idx ORDER BY updatedAt DESC LIMIT 1")
    abstract suspend fun audioChapter(bookId: String, idx: Int): AudioChapterEntity?

    @Query("SELECT * FROM audio_chapter WHERE bookId = :bookId AND idx = :idx AND bucket = :bucket")
    abstract suspend fun audioChapter(bookId: String, idx: Int, bucket: String): AudioChapterEntity?

    @Query("SELECT signature FROM audio_chapter WHERE bookId = :bookId AND idx = :idx ORDER BY updatedAt DESC LIMIT 1")
    abstract suspend fun audioChapterSignature(bookId: String, idx: Int): String?

    @Query("SELECT signature FROM audio_chapter WHERE bookId = :bookId AND idx = :idx AND bucket = :bucket")
    abstract suspend fun audioChapterSignature(bookId: String, idx: Int, bucket: String): String?

    @Query("DELETE FROM audio_chapter WHERE bookId = :bookId AND idx = :idx")
    abstract suspend fun deleteAudioChapter(bookId: String, idx: Int)

    @Query("DELETE FROM audio_chapter WHERE bookId = :bookId AND idx = :idx AND bucket = :bucket")
    abstract suspend fun deleteAudioChapterBucket(bookId: String, idx: Int, bucket: String)

    // ---------------- audio_group ----------------

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertAudioGroups(groups: List<AudioGroupEntity>)

    @Query("SELECT * FROM audio_group WHERE bookId = :bookId AND idx = :idx ORDER BY g")
    abstract suspend fun audioGroups(bookId: String, idx: Int): List<AudioGroupEntity>

    @Query("SELECT * FROM audio_group WHERE bookId = :bookId AND idx = :idx AND bucket = :bucket ORDER BY g")
    abstract suspend fun audioGroups(bookId: String, idx: Int, bucket: String): List<AudioGroupEntity>

    @Query("DELETE FROM audio_group WHERE bookId = :bookId AND idx = :idx")
    abstract suspend fun deleteAudioGroupsOfChapter(bookId: String, idx: Int)

    @Query("DELETE FROM audio_group WHERE bookId = :bookId AND idx = :idx AND bucket = :bucket")
    abstract suspend fun deleteAudioGroupsOfBucket(bookId: String, idx: Int, bucket: String)

    @Query("SELECT COALESCE(SUM(bytes), 0) FROM audio_group WHERE bookId = :bookId")
    abstract suspend fun audioBytes(bookId: String): Long

    @Query("SELECT COALESCE(SUM(bytes), 0) FROM audio_group")
    abstract suspend fun allAudioBytes(): Long

    /** 整本音频章的访问时间：按章聚合最新访问时间，支持同章多桶共存 */
    @Query("SELECT idx, MAX(updatedAt) AS updatedAt FROM audio_chapter WHERE bookId = :bookId GROUP BY idx")
    abstract suspend fun audioChapterTouches(bookId: String): List<ChapterTouchRow>

    /** 全局所有音频桶记录（按最久未访问排序），用于全局按桶 LRU 淘汰 */
    @Query("SELECT * FROM audio_chapter ORDER BY updatedAt ASC")
    abstract suspend fun allAudioChapterBuckets(): List<AudioChapterEntity>

    // ---------------- 删除协议 ----------------

    /**
     * 固定顺序：audio_group → audio_chapter → annotation → bookmark →
     * chapter_read → progress → chapter → book。
     *
     * 任何子表都不允许单独直删；wav / 封面目录由 Repository 在同一个调用链里删除。
     */
    @Transaction
    open suspend fun deleteBookCascade(bookId: String) {
        deleteAudioGroupsOfBook(bookId)
        deleteAudioChaptersOfBook(bookId)
        deleteAudioProgressOfBook(bookId)
        deleteAnnotationsOfBook(bookId)
        deleteBookmarksOfBook(bookId)
        deleteChapterReadsOfBook(bookId)
        deleteDailyStatsOfBook(bookId)
        deleteProgress(bookId)
        // FTS4 虚表偶发损坏不应回滚整本书的物理删除
        try {
            deleteFtsOfBook(bookId)
        } catch (_: Exception) {
        }
        deleteChapters(bookId)
        deleteBookRow(bookId)
    }

    @Query("DELETE FROM audio_group WHERE bookId = :bookId")
    abstract suspend fun deleteAudioGroupsOfBook(bookId: String)

    @Query("DELETE FROM audio_chapter WHERE bookId = :bookId")
    abstract suspend fun deleteAudioChaptersOfBook(bookId: String)

    @Query("DELETE FROM annotation WHERE bookId = :bookId")
    abstract suspend fun deleteAnnotationsOfBook(bookId: String)

    @Query("DELETE FROM chapter_read WHERE bookId = :bookId")
    abstract suspend fun deleteChapterReadsOfBook(bookId: String)

    @Query("DELETE FROM progress WHERE bookId = :bookId")
    abstract suspend fun deleteProgress(bookId: String)

    // ---------------- audio_progress（收听进度，独立表） ----------------

    @Query("SELECT * FROM audio_progress WHERE bookId = :bookId")
    abstract suspend fun audioProgress(bookId: String): AudioProgressEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertAudioProgress(e: AudioProgressEntity)

    @Query("DELETE FROM audio_progress WHERE bookId = :bookId")
    abstract suspend fun deleteAudioProgressOfBook(bookId: String)

    @Query("DELETE FROM audio_progress WHERE bookId = :bookId AND chapter = :chapter")
    abstract suspend fun deleteAudioProgressOfChapter(bookId: String, chapter: Int)

    @Query("DELETE FROM audio_progress")
    abstract suspend fun deleteAllAudioProgress()

    // ---------------- 导入半成品清理 ----------------

    @Query("SELECT id FROM book WHERE chapterCount = 0 AND importedAt < :cutoffMs")
    abstract suspend fun incompleteBookIds(cutoffMs: Long = Long.MAX_VALUE): List<String>

    /** 进程被杀时可能留下 chapterCount == 0 的半成品书，启动时清掉（避开正在进行的导入） */
    @Transaction
    open suspend fun cleanupIncompleteImports(cutoffMs: Long = System.currentTimeMillis() - 60_000L) {
        for (id in incompleteBookIds(cutoffMs)) deleteBookCascade(id)
    }

    @Query("DELETE FROM chapter WHERE bookId = :bookId")
    abstract suspend fun deleteChapters(bookId: String)

    @Query("DELETE FROM book WHERE id = :bookId")
    abstract suspend fun deleteBookRow(bookId: String)

    // ---------------- 听书存储层接线追加（纯追加，未改动上面任何方法） ----------------

    /** 导入：book 行 + 全部 chapter 行必须在同一个事务里落库，禁止半本书。 */
    @Transaction
    open suspend fun insertBookWithChapters(book: BookEntity, chapters: List<ChapterEntity>) {
        upsertBook(book)
        upsertChapters(chapters)
    }

    /** 只取单章标题：readChapter 不能为了标题把整本目录读进内存。 */
    @Query("SELECT title FROM chapter WHERE bookId = :bookId AND idx = :idx")
    abstract suspend fun chapterTitle(bookId: String, idx: Int): String?

    // ---------------- chapter_fts（全文索引，手写同步） ----------------

    @Insert
    abstract suspend fun insertFts(rows: List<ChapterFtsEntity>)

    @Query("DELETE FROM chapter_fts WHERE bookId = :bookId")
    abstract suspend fun deleteFtsOfBook(bookId: String)

    @Query("SELECT COUNT(*) FROM chapter_fts WHERE bookId = :bookId")
    abstract suspend fun ftsRowCount(bookId: String): Int

    /**
     * 全书搜索：MATCH 走倒排索引，只返回命中的（章，句）+ 该句原文。
     * 调用方传进来的 [match] 必须是 [TxtParser.buildFtsQuery] 拼好的
     * 列限定短语查询（形如 `text:"..."`），不要直接拼用户输入：
     * 一是 MATCH 特殊字符会抛语法错误，二是不限定列会误命中 bookId/idx/sent 这些数字列。
     */
    @Query(
        "SELECT bookId, idx, sent, raw AS snippet " +
            "FROM chapter_fts WHERE bookId = :bookId AND chapter_fts MATCH :match " +
            "LIMIT :limit"
    )
    abstract suspend fun searchFts(bookId: String, match: String, limit: Int): List<FtsHitRow>
}

/** audio_chapter 的轻量投影：淘汰排序用 */
data class ChapterTouchRow(
    val idx: Int,
    val updatedAt: Long,
)

/** FTS 命中行：snippet 是命中的那句原文（未分词，可直接展示） */
data class FtsHitRow(
    val bookId: String,
    val idx: Int,
    val sent: Int,
    val snippet: String,
)

/** chapter 轻量正文投影：批量只读 idx + content，不拉取标题/统计等无关列 */
data class ChapterContentRow(
    val idx: Int,
    val content: String,
)
