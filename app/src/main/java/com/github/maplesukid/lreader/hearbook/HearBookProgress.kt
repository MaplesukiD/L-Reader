package com.github.maplesukid.lreader.hearbook

import android.content.Context
import com.github.maplesukid.database.entities.hearbook.AnnotationEntity
import com.github.maplesukid.database.entities.hearbook.ChapterReadEntity
import com.github.maplesukid.database.entities.hearbook.ProgressEntity
import com.github.maplesukid.database.hearbook.hdb
import com.github.maplesukid.tts.local.TtsModels
import kotlinx.coroutines.flow.first
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * 断点记忆 + 阅读/收听统计，全部落 Room：
 *   progress      阅读位置（chapterIndex + charOffset，sentenceIndex 只是渲染缓存）+ 播放组号
 *   chapter_read  每章读到百分之多少
 *   daily_stats   每天阅读 / 收听秒数
 *   annotation    划线（字符级区间）
 *
 * **charOffset 是唯一定位依据**；sentenceIndex 只做渲染缓存，读的时候允许返回，但不能用它定位。
 *
 * 开关与外观配置（hear_mode、defaults_migrated_v1、字号、翻页方式……）继续留 SharedPreferences：
 * 它们是设备级偏好，不是阅读数据，迁库没有收益。
 *
 * 旧键 text_ / audio_ / tlast / pct_ / bm_ / rd_ / ls_ 一律不再读写。
 */
class HearBookProgress(context: Context) {

    private val sp = context.applicationContext
        .getSharedPreferences("hearbook_progress", Context.MODE_PRIVATE)

    private val dao get() = hdb.dao()

    // ---------------- 阅读进度 ----------------

    /**
     * 保存阅读位置。参数 [item] 是分句下标（渲染单位），落库前换算成章内字符偏移，
     * 保证 charOffset 始终是权威定位。
     */
    suspend fun saveText(bookId: String, chapter: Int, item: Int) {
        saveTextPos(bookId, chapter, charOffsetOf(bookId, chapter, item), item)
    }

    /** 权威写入口：charOffset 定位，sentenceIndex 仅缓存 */
    suspend fun saveTextPos(bookId: String, chapter: Int, charOffset: Int, sentenceIndex: Int) {
        val old = dao.progress(bookId)
        dao.upsertProgress(
            ProgressEntity(
                bookId = bookId,
                chapterIndex = chapter,
                charOffset = charOffset.coerceAtLeast(0),
                sentenceIndex = sentenceIndex.coerceAtLeast(0),
                percent = old?.percent ?: 0f,
                lastAudioGroup = old?.lastAudioGroup ?: 0,
                audioChapter = old?.audioChapter ?: 0,
                updatedAt = System.currentTimeMillis(),
            )
        )
    }

    /**
     * 分句下标 -> 章内字符偏移：逐句在原文里向后找位置，找不到就停在上一句末尾。
     * 只在保存位置时算一次（每次保存一次分句，成本可接受）。
     */
    private suspend fun charOffsetOf(bookId: String, chapter: Int, sentence: Int): Int {
        if (sentence <= 0) return 0
        val content = dao.chapterContent(bookId, chapter) ?: return 0
        val sents = TxtParser.splitSentences(content)
        var pos = 0
        for (i in 0 until minOf(sentence, sents.size)) {
            val at = content.indexOf(sents[i], pos)
            if (at < 0) break
            pos = at + sents[i].length
        }
        return pos.coerceIn(0, content.length)
    }

    /** 阅读位置（章 + 字符偏移）：定位用这个 */
    suspend fun textOffset(bookId: String): Pair<Int, Int>? =
        dao.progress(bookId)?.let { it.chapterIndex to it.charOffset }

    /** 阅读位置（章 + 分句下标）：分句下标是缓存，允许过期，不用于定位 */
    suspend fun textProgress(bookId: String): Pair<Int, Int>? =
        dao.progress(bookId)?.let { it.chapterIndex to it.sentenceIndex }

    /** 最近在读的书 + 位置（book.lastReadAt 排序，进度取 progress 行） */
    suspend fun lastText(): Triple<String, Int, Int>? {
        val book = dao.books().first().firstOrNull() ?: return null
        val p = dao.progress(book.id) ?: return Triple(book.id, 0, 0)
        return Triple(book.id, p.chapterIndex, p.sentenceIndex)
    }

    /** 每章读到百分之多少（目录里显示「已读 x%」） */
    suspend fun saveChapterPercent(bookId: String, chapter: Int, pct: Int) {
        val v = pct.coerceIn(0, 100)
        dao.upsertChapterReads(
            listOf(
                ChapterReadEntity(
                    bookId = bookId,
                    idx = chapter,
                    percent = v,
                    lastAt = System.currentTimeMillis(),
                )
            )
        )
        // 当前章的百分比顺手镜像到 progress.percent，避免两处对不上
        val p = dao.progress(bookId)
        if (p != null && p.chapterIndex == chapter) dao.upsertProgress(p.copy(percent = v.toFloat()))
    }

    suspend fun chapterPercent(bookId: String, chapter: Int): Int =
        dao.chapterReadPercent(bookId, chapter) ?: 0

    // ---------------- 播放进度 ----------------

    suspend fun saveAudio(bookId: String, chapter: Int, group: Int) {
        val old = dao.progress(bookId)
        dao.upsertProgress(
            ProgressEntity(
                bookId = bookId,
                // 文字位置归 chapterIndex，音频位置归 audioChapter，两者互不覆盖
                chapterIndex = old?.chapterIndex ?: chapter,
                charOffset = old?.charOffset ?: 0,
                sentenceIndex = old?.sentenceIndex ?: 0,
                percent = old?.percent ?: 0f,
                lastAudioGroup = group.coerceAtLeast(0),
                audioChapter = chapter,
                updatedAt = System.currentTimeMillis(),
            )
        )
    }

    /** 音频位置（章 + 组）；audioChapter 与 lastAudioGroup 都是 0 = 还没播过 */
    suspend fun audioProgress(bookId: String): Pair<Int, Int>? {
        val p = dao.progress(bookId) ?: return null
        if (p.audioChapter == 0 && p.lastAudioGroup == 0) return null
        return p.audioChapter to p.lastAudioGroup
    }

    /** 清空一本书的进度（不是删书，删书走 HearBookRepository.deleteBook 的级联） */
    suspend fun clearBook(bookId: String) {
        dao.deleteProgress(bookId)
        dao.deleteChapterReadsOfBook(bookId)
    }

    /** 最近一次打开这本书的时间，用于书架「最近阅读」排序 */
    suspend fun touchBook(bookId: String) {
        dao.touchBook(bookId, System.currentTimeMillis())
    }

    suspend fun lastOpenAt(bookId: String): Long = dao.book(bookId)?.lastReadAt ?: 0L

    // ---------------- 划线（字符级）----------------

    suspend fun annotations(bookId: String): List<HearAnnotation> =
        dao.annotations(bookId).map { it.toModel() }

    /** 某本书的所有划线（DAO 已按章节 + 起点排序，目录页列表用） */
    suspend fun annotationsOf(bookId: String): List<HearAnnotation> = annotations(bookId)

    /** 按章查：阅读页只关心当前章 */
    suspend fun annotationsOfChapter(bookId: String, chapter: Int): List<HearAnnotation> =
        dao.annotationsOfChapter(bookId, chapter).map { it.toModel() }

    /**
     * 新增一条划线。重叠规则：
     *  - 新划线**完全包含**旧划线 → 旧的删掉（只保留新的）
     *  - 只是交叉 → 两条都留（渲染时交叉处按层数换色）
     */
    suspend fun addAnnotation(bookId: String, an: HearAnnotation) {
        for (e in dao.annotations(bookId)) {
            if (an.contains(e.toModel())) dao.deleteAnnotation(e.id)
        }
        dao.insertAnnotation(an.toEntity(bookId))
    }

    suspend fun removeAnnotation(bookId: String, an: HearAnnotation) {
        for (e in dao.annotations(bookId)) {
            if (!e.sameSpan(an)) continue
            dao.deleteAnnotation(e.id)
        }
    }

    private fun AnnotationEntity.sameSpan(an: HearAnnotation): Boolean =
        chapterIndex == an.chapter && startSentence == an.startParagraph &&
            startChar == an.startChar && endSentence == an.endParagraph && endChar == an.endChar

    /**
     * 一期 annotation 表存定位 + 摘录 + 样式 + 时间，全部字段都能完整往返。
     */
    private fun AnnotationEntity.toModel(): HearAnnotation = HearAnnotation(
        chapter = chapterIndex,
        startParagraph = startSentence,
        startChar = startChar,
        endParagraph = endSentence,
        endChar = endChar,
        text = text,
        time = createdAt,
    )

    private fun HearAnnotation.toEntity(bookId: String): AnnotationEntity = AnnotationEntity(
        bookId = bookId,
        chapterIndex = chapter,
        startSentence = startParagraph,
        startChar = startChar,
        endSentence = endParagraph,
        endChar = endChar,
        text = text,
        style = 0,
        createdAt = if (time > 0L) time else System.currentTimeMillis(),
    )

    // ---------------- 阅读 / 收听统计（按天）----------------

    /** 统计日期键：daily_stats 主键格式 yyyy-MM-dd */
    private fun dayKey(offset: Int = 0): String {
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, -offset)
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
    }

    /** 记阅读秒数：daily_stats 只有按天维度，bookId 参数只为调用方兼容保留 */
    suspend fun addReadSeconds(bookId: String, sec: Int) {
        if (sec <= 0 || bookId.isBlank()) return
        dao.addDailyStats(dayKey(), read = sec, listen = 0)
    }

    /** 记收听秒数 */
    suspend fun addListenSeconds(bookId: String, sec: Int) {
        if (sec <= 0 || bookId.isBlank()) return
        dao.addDailyStats(dayKey(), read = 0, listen = sec)
    }

    /** 某天全部书的阅读秒数 */
    suspend fun readSeconds(offset: Int = 0): Int =
        dao.dailyStats(dayKey(offset))?.readSeconds ?: 0

    /** 某天全部书的收听秒数 */
    suspend fun listenSeconds(offset: Int = 0): Int =
        dao.dailyStats(dayKey(offset))?.listenSeconds ?: 0

    suspend fun weekReadSeconds(): Int =
        dao.dailyStatsRange(dayKey(6), dayKey(0)).sumOf { it.readSeconds }

    suspend fun weekListenSeconds(): Int =
        dao.dailyStatsRange(dayKey(6), dayKey(0)).sumOf { it.listenSeconds }

    // ---------------- 设置（仍留 SharedPreferences）----------------

    /**
     * 听书总开关：关 = 纯阅读（不合成不播）。
     * 默认 false = 纯阅读优先：新用户打开一本书不会立刻开始在后台合成音频，
     * 想听再去抽屉/设置里打开（之后记住选择）。
     * 想改成"听书优先"，把这里改回 true 即可（一行）。
     */
    fun hearMode(): Boolean = sp.getBoolean("hear_mode", false)

    fun setHearMode(on: Boolean) {
        sp.edit().putBoolean("hear_mode", on).apply()
    }

    /** 一次性默认值迁移标记：老版本默认听书开，新版默认纯阅读 */
    fun defaultsMigrated(): Boolean = sp.getBoolean("defaults_migrated_v1", false)

    fun setDefaultsMigrated() {
        sp.edit().putBoolean("defaults_migrated_v1", true).apply()
    }

    fun speed(): Float = sp.getFloat("speed", 1f)

    fun setSpeed(v: Float) {
        sp.edit().putFloat("speed", v).apply()
    }

    /** 一组多少字（首组之外），默认 400：本地引擎固定开销贵，组大一点调用次数少几倍 */
    fun groupSize(): Int = sp.getInt("group_size", 400)

    /** 后台播放（前台服务 + 通知栏控制 + 锁屏继续） */
    fun bgPlay(): Boolean = sp.getBoolean("bg_play", true)

    fun setBgPlay(on: Boolean) {
        sp.edit().putBoolean("bg_play", on).apply()
    }

    /** 本章播完自动接下一章 */
    fun autoNext(): Boolean = sp.getBoolean("auto_next", true)

    fun setAutoNext(on: Boolean) {
        sp.edit().putBoolean("auto_next", on).apply()
    }

    /** 当前章之后自动补几章音频（3/5/8/10） */
    fun prefetchAhead(): Int = sp.getInt("prefetch_ahead", 5)

    fun setPrefetchAhead(v: Int) {
        sp.edit().putInt("prefetch_ahead", v.coerceIn(0, 50)).apply()
    }

    /** 音频池最多保留几章（0 = 不限） */
    fun poolChapters(): Int = sp.getInt("pool_chapters", 20)

    fun setPoolChapters(v: Int) {
        sp.edit().putInt("pool_chapters", v).apply()
    }

    // ---------------- 阅读外观 ----------------

    /** 字号 sp，14~30 */
    fun fontSize(): Int = sp.getInt("read_font_size", 18)

    fun setFontSize(v: Int) {
        sp.edit().putInt("read_font_size", v.coerceIn(14, 30)).apply()
    }

    /** 行距 sp */
    fun lineHeight(): Int = sp.getInt("read_line_height", 31)

    /** 段间距（dp），阅读/听书共用 */
    fun paraGap(): Int = sp.getInt("para_gap", 18).coerceIn(0, 40)

    fun setParaGap(v: Int) {
        sp.edit().putInt("para_gap", v.coerceIn(0, 40)).apply()
    }

    fun setLineHeight(v: Int) {
        sp.edit().putInt("read_line_height", v.coerceIn(20, 56)).apply()
    }

    /** 主题：0 纸白 1 护眼米黄 2 夜间 */
    fun readTheme(): Int = sp.getInt("read_theme", 0)

    fun setReadTheme(v: Int) {
        sp.edit().putInt("read_theme", v.coerceIn(0, 2)).apply()
    }

    /** 字体：0 系统默认 1 衬线 2 等宽 */
    fun readFont(): Int = sp.getInt("read_font", 0)

    fun setReadFont(v: Int) {
        sp.edit().putInt("read_font", v.coerceIn(0, 2)).apply()
    }

    /** 自定义字体：系统字体路径，空 = 用上面的内置字体 */
    fun fontPath(): String = sp.getString("read_font_path", "") ?: ""

    fun setFontPath(path: String) {
        sp.edit().putString("read_font_path", path).apply()
    }

    /**
     * 翻页方式（一个维度）：
     * 0 滚动　1 覆盖　2 平移　3 无动画
     * （仿真卷页已移除）
     */
    fun readMode(): Int {
        if (!sp.getBoolean("read_mode_v3", false)) {
            val old = sp.getInt("read_mode", 0)
            // 老编号：0滚动 1仿真 2覆盖 3平移 4无动画
            val migrated = when (old) {
                1 -> 2      // 仿真已删除 → 退回平移
                2 -> 1      // 覆盖
                3 -> 2      // 平移
                4 -> 3      // 无动画
                else -> old
            }
            sp.edit()
                .putInt("read_mode", migrated)
                .putBoolean("read_mode_v3", true)
                .apply()
            return migrated.coerceIn(0, 3)
        }
        return sp.getInt("read_mode", 0).coerceIn(0, 3)
    }

    fun setReadMode(v: Int) {
        sp.edit().putInt("read_mode", v.coerceIn(0, 3)).apply()
    }

    /** 书架滚动位置 */
    fun shelfScroll(): Int = sp.getInt("shelf_scroll", 0)

    fun setShelfScroll(v: Int) {
        sp.edit().putInt("shelf_scroll", v.coerceAtLeast(0)).apply()
    }

    /** 自动翻页 */
    fun autoPage(): Boolean = sp.getBoolean("auto_page", false)

    fun setAutoPage(on: Boolean) {
        sp.edit().putBoolean("auto_page", on).apply()
    }

    /** 自动翻页间隔（秒）——翻页模式用 */
    fun autoPageSec(): Int = sp.getInt("auto_page_sec", 30)

    fun setAutoPageSec(v: Int) {
        sp.edit().putInt("auto_page_sec", v.coerceIn(5, 300)).apply()
    }

    /** 自动滚动倍速（滚动模式用）：0.5 ~ 2.0 */
    fun autoScrollSpeed(): Float = sp.getFloat("auto_scroll_speed", 1f)

    fun setAutoScrollSpeed(v: Float) {
        sp.edit().putFloat("auto_scroll_speed", v.coerceIn(0.25f, 3f)).apply()
    }

    /** 朗读时跳过括号里的注释内容 */
    fun skipBrackets(): Boolean = sp.getBoolean("skip_brackets", true)

    fun setSkipBrackets(on: Boolean) {
        sp.edit().putBoolean("skip_brackets", on).apply()
    }

    // ---------------- 朗读音色 ----------------

    fun ttsModel(): String = sp.getString("tts_model", TtsModels.MELO) ?: TtsModels.MELO

    fun setTtsModel(v: String) {
        sp.edit().putString("tts_model", v).apply()
    }

    fun ttsVoice(): Int = sp.getInt("tts_voice", 0)

    fun setTtsVoice(v: Int) {
        sp.edit().putInt("tts_voice", v).apply()
    }

    /** 对白音色；-1 = 关闭多角色 */
    fun dialogVoice(): Int = sp.getInt("tts_dialog_voice", -1)

    fun setDialogVoice(v: Int) {
        sp.edit().putInt("tts_dialog_voice", v).apply()
    }
}
