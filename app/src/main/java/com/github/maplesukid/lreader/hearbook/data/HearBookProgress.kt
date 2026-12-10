package com.github.maplesukid.lreader.hearbook.data

import android.content.Context
import com.github.maplesukid.database.entities.hearbook.ChapterReadEntity
import com.github.maplesukid.database.entities.hearbook.AudioProgressEntity
import com.github.maplesukid.database.hearbook.hdb
import com.github.maplesukid.tts.local.TtsModels
import kotlinx.coroutines.flow.first

/**
 * 断点记忆（progress / chapter_read / audio_progress）+ 开关与音色（SharedPreferences）。
 *
 * - 标注走 [AnnotationStore]，统计走 [ReadingStatsStore]，这里只做转发；
 * - 阅读外观走 [AppSettings] 单一来源，这里不再有任何字号/主题/翻页的读写。
 *
 * **charOffset 是唯一定位依据**；sentenceIndex 只做渲染缓存，读的时候允许返回，但不能用它定位。
 * 开关与音色（hear_mode、speed、tts_model……）是设备级偏好，继续放 SharedPreferences。
 *
 * 旧键 text_ / audio_ / tlast / pct_ / bm_ / rd_ / ls_ 一律不再读写。
 */
class HearBookProgress(context: Context) {

    private val appCtx = context.applicationContext
    private val sp = appCtx
        .getSharedPreferences("hearbook_progress", Context.MODE_PRIVATE)

    /** 标注、书签与统计各自独立，进度类只保留进度与开关/音色 */
    private val annotationStore by lazy { AnnotationStore(appCtx) }
    private val bookmarkStore by lazy { BookmarkStore(appCtx) }
    private val statsStore by lazy { ReadingStatsStore(appCtx) }

    private val dao get() = hdb.dao()

    // ---------------- 阅读进度 ----------------

    /**
     * 保存阅读位置。偏移由调用方从当前章的分句结果里直接拿到（O(1)），
     * 不再每次落盘都重读整章 + 重新分句。
     */
    suspend fun saveText(bookId: String, chapter: Int, sentence: Int, charOffset: Int) {
        saveTextPos(bookId, chapter, charOffset, sentence)
    }

    /** 权威写入口：charOffset 定位，sentenceIndex 仅缓存 */
    suspend fun saveTextPos(bookId: String, chapter: Int, charOffset: Int, sentenceIndex: Int) {
        dao.mergeTextProgress(
            bookId = bookId,
            chapter = chapter,
            charOffset = charOffset.coerceAtLeast(0),
            sentenceIndex = sentenceIndex.coerceAtLeast(0),
            now = System.currentTimeMillis(),
        )
    }

    /** 某章的阅读偏移（章内字符）：恢复位置用这个，句号只是渲染缓存 */
    suspend fun savedOffset(bookId: String, chapter: Int): Int =
        dao.progress(bookId)?.takeIf { it.chapterIndex == chapter }?.charOffset ?: 0

    /** 阅读位置（章 + 分句下标）：分句下标是缓存，允许过期，不用于定位 */
    suspend fun textProgress(bookId: String): Pair<Int, Int>? =
        dao.progress(bookId)?.let { it.chapterIndex to it.sentenceIndex }

    /** 书架聚合：一次查出所有书的阅读位置，和逐本查 textProgress 结果一致 */
    suspend fun allTextProgress(): Map<String, Pair<Int, Int>> =
        dao.allTextProgress().associate { it.bookId to (it.chapterIndex to it.sentenceIndex) }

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
        dao.mergePercent(bookId, chapter, v.toFloat(), System.currentTimeMillis())
    }

    /** 整本每章百分比：一次查询，目录页别按章轮询 */
    suspend fun chapterPercents(bookId: String, chapterCount: Int): IntArray {
        val out = IntArray(chapterCount)
        for (r in dao.chapterReads(bookId)) {
            if (r.idx in out.indices) out[r.idx] = r.percent
        }
        return out
    }

    // ---------------- 播放进度 ----------------

    suspend fun saveAudio(bookId: String, chapter: Int, group: Int) {
        dao.upsertAudioProgress(
            AudioProgressEntity(
                bookId = bookId,
                chapter = chapter,
                group = group.coerceAtLeast(0),
                updatedAt = System.currentTimeMillis(),
            )
        )
    }

    /** 收听位置（章 + 组）；没有记录 = 还没播过 */
    suspend fun audioProgress(bookId: String): Pair<Int, Int>? =
        dao.audioProgress(bookId)?.let { it.chapter to it.group }

    /** 清空一本书的进度（不是删书，删书走 HearBookRepository.deleteBook 的级联） */
    suspend fun clearBook(bookId: String) {
        dao.deleteProgress(bookId)
        dao.deleteAudioProgressOfBook(bookId)
        dao.deleteChapterReadsOfBook(bookId)
    }

    /** 最近一次打开这本书的时间，用于书架「最近阅读」排序 */
    suspend fun touchBook(bookId: String) {
        dao.touchBook(bookId, System.currentTimeMillis())
    }

    // ---------------- 划线（字符级，委托 AnnotationStore）----------------

    suspend fun annotations(bookId: String): List<HearAnnotation> =
        annotationStore.list(bookId)

    /** 某本书的所有划线（DAO 已按章节 + 起点排序，目录页列表用） */
    suspend fun annotationsOf(bookId: String): List<HearAnnotation> = annotations(bookId)

    /** 按章查：阅读页只关心当前章 */
    suspend fun annotationsOfChapter(bookId: String, chapter: Int): List<HearAnnotation> =
        annotationStore.listOfChapter(bookId, chapter)

    suspend fun addAnnotation(bookId: String, an: HearAnnotation) {
        annotationStore.add(bookId, an)
    }

    suspend fun removeAnnotation(bookId: String, an: HearAnnotation) {
        annotationStore.remove(bookId, an)
    }

    suspend fun updateAnnotationNote(bookId: String, an: HearAnnotation, note: String) {
        annotationStore.updateNote(bookId, an, note)
    }

    // ---------------- 书签 ----------------

    suspend fun bookmarksOf(bookId: String): List<HearBookmark> =
        bookmarkStore.list(bookId)

    suspend fun addBookmark(bookId: String, b: HearBookmark) {
        bookmarkStore.add(bookId, b)
    }

    suspend fun removeBookmark(bookId: String, b: HearBookmark) {
        bookmarkStore.remove(bookId, b)
    }

    // ---------------- 阅读 / 收听统计（委托 ReadingStatsStore）----------------

    suspend fun addReadSeconds(bookId: String, sec: Int) {
        statsStore.addReadSeconds(bookId, sec)
    }

    suspend fun addListenSeconds(bookId: String, sec: Int) {
        statsStore.addListenSeconds(bookId, sec)
    }

    suspend fun readSeconds(offset: Int = 0): Int = statsStore.readSeconds(offset)

    suspend fun listenSeconds(offset: Int = 0): Int = statsStore.listenSeconds(offset)

    suspend fun weekReadSeconds(): Int = statsStore.weekReadSeconds()

    suspend fun weekListenSeconds(): Int = statsStore.weekListenSeconds()

    /** 单本维度：某天 / 近 7 天 / 累计 / 连续阅读天数 */
    suspend fun readSeconds(offset: Int, bookId: String): Int =
        statsStore.readSeconds(offset, bookId)

    suspend fun listenSeconds(offset: Int, bookId: String): Int =
        statsStore.listenSeconds(offset, bookId)

    suspend fun weekReadSeconds(bookId: String): Int = statsStore.weekReadSeconds(bookId)

    suspend fun weekListenSeconds(bookId: String): Int = statsStore.weekListenSeconds(bookId)

    suspend fun totalReadSeconds(bookId: String): Int = statsStore.totalReadSeconds(bookId)

    suspend fun totalListenSeconds(bookId: String): Int = statsStore.totalListenSeconds(bookId)

    suspend fun readStreakDays(bookId: String): Int = statsStore.readStreakDays(bookId)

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

    /** v2 迁移：确保旧设备升级后默认进入阅读模式而非听书模式 */
    fun defaultsMigratedV2(): Boolean = sp.getBoolean("defaults_migrated_v2", false)

    fun setDefaultsMigratedV2() {
        sp.edit().putBoolean("defaults_migrated_v2", true).apply()
    }

    /** v3 迁移：方案 A 下若旧设置选了未下载的内置模型，安全回退到系统语音兜底 */
    fun defaultsMigratedV3(): Boolean = sp.getBoolean("defaults_migrated_v3", false)

    fun setDefaultsMigratedV3() {
        sp.edit().putBoolean("defaults_migrated_v3", true).apply()
    }

    fun speed(): Float = sp.getFloat("speed", 1f)

    fun setSpeed(v: Float) {
        sp.edit().putFloat("speed", v).apply()
    }

    /** 一组多少字（首组之外），参考番茄/起点语义短组默认 140 字（首组 80 字，无需预览补丁且起播快） */
    fun groupSize(): Int = sp.getInt("group_size", 140)

    /**
     * 界面设置的只读取口（供 HearBookSession 内部判断用）。
     * 写操作一律走 AppSettings；这里不提供 setter，避免出现第二个写入源。
     */
    private val settings: AppSettings get() = AppSettings.get(appCtx)

    fun autoNext(): Boolean = settings.autoNext.value

    fun prefetchAhead(): Int = settings.prefetchAhead.value

    fun poolChapters(): Int = settings.poolChapters.value

    fun skipBrackets(): Boolean = settings.skipBrackets.value

    /** 后台播放（前台服务 + 通知栏控制 + 锁屏继续） */
    fun bgPlay(): Boolean = sp.getBoolean("bg_play", true)

    fun setBgPlay(on: Boolean) {
        sp.edit().putBoolean("bg_play", on).apply()
    }

    // ---------------- 朗读音色 ----------------

    fun ttsModel(): String =
        TtsModels.normalizeId(sp.getString("tts_model", TtsModels.SYSTEM) ?: TtsModels.SYSTEM)

    fun setTtsModel(v: String) {
        sp.edit().putString("tts_model", TtsModels.normalizeId(v)).apply()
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
