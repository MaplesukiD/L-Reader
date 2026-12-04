package com.github.maplesukid.lreader.hearbook

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 界面设置：StateFlow 单一来源，UI 只 collectAsState，不再各页面镜像 remember。
 *
 * 之前每个页面 `remember { mutableStateOf(progress.fontSize()) }` 各存一份，
 * 设置页改了阅读页不跟着变，还出现三处夹取范围不一致。
 * 现在所有写操作都走这里：写 SP + 推 Flow，保证各页面实时一致。
 *
 * 进程单例（SP 文件本身就是进程级存储），[HearBookProgress] 的同名读写
 * 全部委托到这里，不存在两套真相源。
 */
class AppSettings private constructor(context: Context) {

    companion object {
        /** 字号 sp 范围：唯一来源，抽屉/捏合/落库都用它 */
        const val FONT_MIN = 14
        const val FONT_MAX = 30
        /** 行距 sp 范围：唯一来源 */
        const val LINE_MIN = 20
        const val LINE_MAX = 56

        @Volatile
        private var instance: AppSettings? = null

        fun get(context: Context): AppSettings = instance ?: synchronized(this) {
            instance ?: AppSettings(context.applicationContext).also { instance = it }
        }
    }

    private val sp = context.getSharedPreferences("hearbook_progress", Context.MODE_PRIVATE)

    // ---------------- 阅读外观 ----------------

    val fontSize = MutableStateFlow(sp.getInt("read_font_size", 18))
    fun setFontSize(v: Int) = setInt("read_font_size", v.coerceIn(FONT_MIN, FONT_MAX), fontSize)

    val lineHeight = MutableStateFlow(sp.getInt("read_line_height", 31))
    fun setLineHeight(v: Int) = setInt("read_line_height", v.coerceIn(LINE_MIN, LINE_MAX), lineHeight)

    val paraGap = MutableStateFlow(sp.getInt("para_gap", 18).coerceIn(0, 40))
    fun setParaGap(v: Int) = setInt("para_gap", v.coerceIn(0, 40), paraGap)

    val readTheme = MutableStateFlow(sp.getInt("read_theme", 0).coerceIn(0, 2))
    fun setReadTheme(v: Int) = setInt("read_theme", v.coerceIn(0, 2), readTheme)

    val readFont = MutableStateFlow(sp.getInt("read_font", 0).coerceIn(0, 2))
    fun setReadFont(v: Int) = setInt("read_font", v.coerceIn(0, 2), readFont)

    val fontPath: MutableStateFlow<String> =
        MutableStateFlow(sp.getString("read_font_path", "") ?: "")
    fun setFontPath(v: String) {
        sp.edit().putString("read_font_path", v).apply()
        fontPath.value = v
    }

    val readMode: MutableStateFlow<Int> = MutableStateFlow(loadReadMode())
    fun setReadMode(v: Int) = setInt("read_mode", v.coerceIn(0, 3), readMode)

    val autoPage = MutableStateFlow(sp.getBoolean("auto_page", false))
    fun setAutoPage(v: Boolean) = setBool("auto_page", v, autoPage)

    val autoPageSec = MutableStateFlow(sp.getInt("auto_page_sec", 30))
    fun setAutoPageSec(v: Int) = setInt("auto_page_sec", v.coerceIn(5, 300), autoPageSec)

    val autoScrollSpeed = MutableStateFlow(sp.getFloat("auto_scroll_speed", 1f))
    fun setAutoScrollSpeed(v: Float) =
        setFloat("auto_scroll_speed", v.coerceIn(0.25f, 3f), autoScrollSpeed)

    val skipBrackets = MutableStateFlow(sp.getBoolean("skip_brackets", true))
    fun setSkipBrackets(v: Boolean) = setBool("skip_brackets", v, skipBrackets)

    // ---------------- 听书行为 ----------------

    val autoNext = MutableStateFlow(sp.getBoolean("auto_next", true))
    fun setAutoNext(v: Boolean) = setBool("auto_next", v, autoNext)

    val prefetchAhead = MutableStateFlow(sp.getInt("prefetch_ahead", 5))
    fun setPrefetchAhead(v: Int) = setInt("prefetch_ahead", v.coerceIn(0, 50), prefetchAhead)

    val poolChapters = MutableStateFlow(sp.getInt("pool_chapters", 20))
    fun setPoolChapters(v: Int) = setInt("pool_chapters", v, poolChapters)

    /** 书架滚动位置 */
    val shelfScroll = MutableStateFlow(sp.getInt("shelf_scroll", 0))
    fun setShelfScroll(v: Int) = setInt("shelf_scroll", v.coerceAtLeast(0), shelfScroll)

    /**
     * 屏幕方向：0 跟随系统，1 竖屏，2 横屏。
     * 阅读页进出时应用/恢复，不影响别处。
     */
    val orientation = MutableStateFlow(sp.getInt("orientation", 0).coerceIn(0, 2))
    fun setOrientation(v: Int) = setInt("orientation", v.coerceIn(0, 2), orientation)

    // ---------------- 内部 ----------------

    private fun setInt(key: String, v: Int, flow: MutableStateFlow<Int>) {
        sp.edit().putInt(key, v).apply()
        flow.value = v
    }

    private fun setBool(key: String, v: Boolean, flow: MutableStateFlow<Boolean>) {
        sp.edit().putBoolean(key, v).apply()
        flow.value = v
    }

    private fun setFloat(key: String, v: Float, flow: MutableStateFlow<Float>) {
        sp.edit().putFloat(key, v).apply()
        flow.value = v
    }

    /**
     * 翻页方式迁移（老编号 1仿真 2覆盖 3平移 4无动画 → 新编号 0滚动 1覆盖 2平移 3无动画）。
     * 只跑一次，和原来 [HearBookProgress.readMode] 的逻辑一致。
     */
    private fun loadReadMode(): Int {
        if (!sp.getBoolean("read_mode_v3", false)) {
            val old = sp.getInt("read_mode", 0)
            val migrated = when (old) {
                1 -> 2
                2 -> 1
                3 -> 2
                4 -> 3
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

    /** 供不需要订阅的调用方（签名计算、导入）直接读当前值 */
    fun snapshot(): Snapshot = Snapshot(
        fontSize = fontSize.value,
        lineHeight = lineHeight.value,
        paraGap = paraGap.value,
        readTheme = readTheme.value,
        readFont = readFont.value,
        fontPath = fontPath.value,
        readMode = readMode.value,
        autoPage = autoPage.value,
        autoPageSec = autoPageSec.value,
        autoScrollSpeed = autoScrollSpeed.value,
        skipBrackets = skipBrackets.value,
        autoNext = autoNext.value,
        prefetchAhead = prefetchAhead.value,
        poolChapters = poolChapters.value,
    )

    data class Snapshot(
        val fontSize: Int,
        val lineHeight: Int,
        val paraGap: Int,
        val readTheme: Int,
        val readFont: Int,
        val fontPath: String,
        val readMode: Int,
        val autoPage: Boolean,
        val autoPageSec: Int,
        val autoScrollSpeed: Float,
        val skipBrackets: Boolean,
        val autoNext: Boolean,
        val prefetchAhead: Int,
        val poolChapters: Int,
    )
}
