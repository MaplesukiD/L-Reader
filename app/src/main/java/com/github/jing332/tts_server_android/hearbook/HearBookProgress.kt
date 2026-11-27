package com.github.jing332.tts_server_android.hearbook

import android.content.Context

/**
 * 断点记忆：
 *   text_/tlast  -> 阅读进度（第几章第几段，跟着文字滚动走）
 *   audio_       -> 播放进度（第几章第几组，跟着音频走）
 * 两者分开存，互不干扰。
 */
class HearBookProgress(context: Context) {

    private val sp = context.applicationContext
        .getSharedPreferences("hearbook_progress", Context.MODE_PRIVATE)

    // ---------------- 阅读进度 ----------------

    fun saveText(bookId: String, chapter: Int, item: Int) {
        sp.edit()
            .putString("tlast", "$bookId|$chapter|$item")
            .putString("text_$bookId", "$chapter|$item")
            .apply()
    }

    /** 每章读到百分之多少（目录里显示「已读 x%」） */
    fun saveChapterPercent(bookId: String, chapter: Int, pct: Int) {
        sp.edit().putInt("pct_${bookId}_$chapter", pct.coerceIn(0, 100)).apply()
    }

    fun chapterPercent(bookId: String, chapter: Int): Int =
        sp.getInt("pct_${bookId}_$chapter", 0)

    fun textProgress(bookId: String): Pair<Int, Int>? =
        sp.getString("text_$bookId", null)?.let { parsePair(it) }

    fun lastText(): Triple<String, Int, Int>? =
        sp.getString("tlast", null)?.let { raw ->
            val p = raw.split("|")
            if (p.size != 3) null
            else Triple(p[0], p[1].toIntOrNull() ?: 0, p[2].toIntOrNull() ?: 0)
        }

    // ---------------- 播放进度 ----------------

    fun saveAudio(bookId: String, chapter: Int, group: Int) {
        sp.edit()
            .putString("audio_$bookId", "$chapter|$group")
            .apply()
    }

    fun audioProgress(bookId: String): Pair<Int, Int>? =
        sp.getString("audio_$bookId", null)?.let { parsePair(it) }

    fun clearBook(bookId: String) {
        sp.edit()
            .remove("text_$bookId")
            .remove("audio_$bookId")
            .apply()
        if (sp.getString("tlast", null)?.startsWith("$bookId|") == true) {
            sp.edit().remove("tlast").apply()
        }
    }

    // ---------------- 设置 ----------------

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

    /** 多角色朗读：对白音色（空 = 关闭） */
    fun dialogVoice(): String = sp.getString("dialog_voice", "") ?: ""

    fun setDialogVoice(v: String) {
        sp.edit().putString("dialog_voice", v).apply()
    }

    // ---------------- 阅读 / 收听统计（按天 × 按书）----------------

    private fun dayKey(offset: Int = 0): String {
        val cal = java.util.Calendar.getInstance()
        cal.add(java.util.Calendar.DAY_OF_YEAR, -offset)
        return java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(cal.time)
    }

    private fun statBooks(prefix: String): MutableSet<String> =
        (sp.getStringSet(prefix + "_books", emptySet()) ?: emptySet()).toMutableSet()

    private fun bumpForBook(prefix: String, bookId: String, sec: Int) {
        if (sec <= 0 || bookId.isBlank()) return
        val key = "${prefix}_${bookId}_${dayKey()}"
        val set = statBooks(prefix).apply { add(bookId) }
        sp.edit()
            .putInt(key, sp.getInt(key, 0) + sec)
            .putStringSet(prefix + "_books", set)
            .apply()
    }

    private fun sumFor(prefix: String, offset: Int): Int {
        val day = dayKey(offset)
        return statBooks(prefix).sumOf { sp.getInt("${prefix}_${it}_$day", 0) }
    }

    fun addReadSeconds(bookId: String, sec: Int) = bumpForBook("rd", bookId, sec)

    fun addListenSeconds(bookId: String, sec: Int) = bumpForBook("ls", bookId, sec)

    /** 某天全部书的阅读秒数 */
    fun readSeconds(offset: Int = 0): Int = sumFor("rd", offset)

    /** 某天全部书的收听秒数 */
    fun listenSeconds(offset: Int = 0): Int = sumFor("ls", offset)

    fun weekReadSeconds(): Int = (0..6).sumOf { readSeconds(it) }

    fun weekListenSeconds(): Int = (0..6).sumOf { listenSeconds(it) }

    fun setSkipBrackets(on: Boolean) {
        sp.edit().putBoolean("skip_brackets", on).apply()
    }

    /** 最近一次打开这本书的时间，用于书架「最近阅读」排序 */
    fun touchBook(bookId: String) {
        sp.edit().putLong("open_$bookId", System.currentTimeMillis()).apply()
    }

    fun lastOpenAt(bookId: String): Long = sp.getLong("open_$bookId", 0L)

    // ---------------- 划线（字符级）----------------

    fun annotations(bookId: String): List<HearAnnotation> {
        val raw = sp.getString("bm_$bookId", null) ?: return emptyList()
        return runCatching {
            kotlinx.serialization.json.Json.decodeFromString<List<HearAnnotation>>(raw)
        }.getOrDefault(emptyList())
    }

    /** 某本书的所有划线（按章节+位置排序，目录页列表用） */
    fun annotationsOf(bookId: String): List<HearAnnotation> =
        annotations(bookId).sortedWith(compareBy({ it.chapter }, { it.startSentence }))

    /**
     * 新增或更新一条划线。key = 章节 + 起止位置：
     * 同 key 直接覆盖，不会产生重复条目。
     */
    fun addAnnotation(bookId: String, an: HearAnnotation) {
        val list = annotations(bookId).toMutableList()
        val idx = list.indexOfFirst {
            it.chapter == an.chapter && it.startSentence == an.startSentence &&
                    it.startChar == an.startChar && it.endSentence == an.endSentence &&
                    it.endChar == an.endChar
        }
        if (idx >= 0) list[idx] = an else list.add(0, an)
        saveAnnotations(bookId, list)
    }

    fun removeAnnotation(bookId: String, an: HearAnnotation) {
        val list = annotations(bookId).filterNot {
            it.chapter == an.chapter && it.startSentence == an.startSentence &&
                    it.startChar == an.startChar && it.endSentence == an.endSentence &&
                    it.endChar == an.endChar
        }
        saveAnnotations(bookId, list)
    }

    private fun saveAnnotations(bookId: String, list: List<HearAnnotation>) {
        kotlinx.serialization.json.Json.encodeToString(
            kotlinx.serialization.builtins.ListSerializer(HearAnnotation.serializer()),
            list
        ).let { sp.edit().putString("bm_$bookId", it).apply() }
    }

    private fun parsePair(raw: String): Pair<Int, Int>? {
        val p = raw.split("|")
        if (p.size != 2) return null
        return (p[0].toIntOrNull() ?: 0) to (p[1].toIntOrNull() ?: 0)
    }
}
