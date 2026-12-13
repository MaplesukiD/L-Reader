package com.github.maplesukid.lreader.hearbook.data

import android.content.Context
import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** 老 SharedPreferences 文件名：首次读 DataStore 时自动迁入，之后不再读写它 */
private const val LEGACY_SP = "hearbook_progress"

private val MIGRATED_SETTINGS_KEYS = setOf(
    "read_font_size",
    "read_line_height",
    "para_gap",
    "read_theme",
    "read_font",
    "read_font_path",
    "read_mode",
    "read_mode_v3",
    "auto_page",
    "auto_page_sec",
    "auto_scroll_speed",
    "skip_brackets",
    "auto_next",
    "prefetch_ahead",
    "pool_chapters",
    "shelf_scroll",
    "orientation",
)

private val Context.appSettingsStore by preferencesDataStore(
    name = "app_settings",
    produceMigrations = { ctx ->
        listOf<DataMigration<Preferences>>(
            SharedPreferencesMigration(
                produceSharedPreferences = { ctx.getSharedPreferences(LEGACY_SP, Context.MODE_PRIVATE) },
                keysToMigrate = MIGRATED_SETTINGS_KEYS,
            ),
        )
    },
)

private val KEY_FONT_SIZE = intPreferencesKey("read_font_size")
private val KEY_LINE_HEIGHT = intPreferencesKey("read_line_height")
private val KEY_PARA_GAP = intPreferencesKey("para_gap")
private val KEY_READ_THEME = intPreferencesKey("read_theme")
private val KEY_READ_THEME_AUTO = booleanPreferencesKey("read_theme_auto")
private val KEY_LAST_AUDIO_BOOK = stringPreferencesKey("last_audio_book")
private val KEY_THEME_DEFAULT_V2 = booleanPreferencesKey("read_theme_v2")
private val KEY_BG_TEXTURE = intPreferencesKey("read_bg_texture")
private val KEY_TEXTURE_OPACITY = intPreferencesKey("read_texture_opacity")
private val KEY_BG_IMAGE_PATH = stringPreferencesKey("read_bg_image_path")
private val KEY_BG_OPACITY = intPreferencesKey("read_bg_opacity")
private val KEY_READ_FONT = intPreferencesKey("read_font")
private val KEY_FONT_PATH = stringPreferencesKey("read_font_path")
private val KEY_READ_MODE = intPreferencesKey("read_mode")
private val KEY_READ_MODE_V3 = booleanPreferencesKey("read_mode_v3")
private val KEY_AUTO_PAGE = booleanPreferencesKey("auto_page")
private val KEY_AUTO_PAGE_SEC = intPreferencesKey("auto_page_sec")
private val KEY_AUTO_SCROLL_SPEED = floatPreferencesKey("auto_scroll_speed")
private val KEY_SKIP_BRACKETS = booleanPreferencesKey("skip_brackets")
private val KEY_AUTO_NEXT = booleanPreferencesKey("auto_next")
private val KEY_PREFETCH_AHEAD = intPreferencesKey("prefetch_ahead")
private val KEY_POOL_CHAPTERS = intPreferencesKey("pool_chapters")
private val KEY_SHELF_SCROLL = intPreferencesKey("shelf_scroll")
private val KEY_ORIENTATION = intPreferencesKey("orientation")

/**
 * 界面设置：StateFlow 单一来源，UI 只 collectAsState，不再各页面镜像 remember。
 *
 * 之前每个页面 `remember { mutableStateOf(progress.fontSize()) }` 各存一份，
 * 设置页改了阅读页不跟着变，还出现三处夹取范围不一致。
 * 现在所有写操作都走这里：写 DataStore + 推 Flow，保证各页面实时一致。
 *
 * 对外 API 与 SharedPreferences 时代完全一致（同名 StateFlow + 同名 setter），
 * 调用方零改动；老 `hearbook_progress` 文件由 SharedPreferencesMigration
 * 在首次访问时自动迁入，v3 翻页编号迁移逻辑一并保留。
 *
 * 进程单例（DataStore 文件本身就是进程级存储），[HearBookProgress] 的同名读写
 * 全部委托到这里，不存在两套真相源。
 */
class AppSettings private constructor(context: Context) {

    companion object {
        /** 字号 sp 范围：唯一来源，抽屉/捏合/落盘都用它 */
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

    private val appCtx = context.applicationContext
    private val store get() = appCtx.appSettingsStore
    // 单线程写协程：保证快速连续修改设置时按调用顺序落盘，不会后发先至覆盖新值
    private val ioScope = CoroutineScope(
        SupervisorJob() + Executors.newSingleThreadExecutor { r ->
            Thread(r, "app-settings-io").apply { isDaemon = true }
        }.asCoroutineDispatcher(),
    )

    /**
     * 同步读出迁移后的首份快照：构造期只跑一次（进程单例），之后读写全走内存 Flow。
     * main 线程上最多挡一帧（单个小文件一次读），换来调用方零改动——
     * 所有 `Xxx.value` 同步读保持迁移前语义，不会有"先默认值后一闪"的中间态。
     */
    private val initial: Preferences = runBlocking {
        store.data
            .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
            .first()
    }

    // ---------------- 阅读外观 ----------------

    val fontSize = MutableStateFlow(initial[KEY_FONT_SIZE] ?: 18)
    fun setFontSize(v: Int) = setInt(KEY_FONT_SIZE, v.coerceIn(FONT_MIN, FONT_MAX), fontSize)

    val lineHeight = MutableStateFlow(initial[KEY_LINE_HEIGHT] ?: 31)
    fun setLineHeight(v: Int) = setInt(KEY_LINE_HEIGHT, v.coerceIn(LINE_MIN, LINE_MAX), lineHeight)

    val paraGap = MutableStateFlow((initial[KEY_PARA_GAP] ?: 18).coerceIn(0, 40))
    fun setParaGap(v: Int) = setInt(KEY_PARA_GAP, v.coerceIn(0, 40), paraGap)

    val readTheme = MutableStateFlow(loadReadTheme(initial))
    fun setReadTheme(v: Int) = setInt(KEY_READ_THEME, v.coerceIn(0, 4), readTheme)

    /** 跟随系统深色：开时忽略 readTheme，系统深色用夜间主题、浅色用默认暖羊皮 */
    val readThemeAuto = MutableStateFlow(initial[KEY_READ_THEME_AUTO] ?: false)
    fun setReadThemeAuto(v: Boolean) {
        readThemeAuto.value = v
        ioScope.launch { store.edit { it[KEY_READ_THEME_AUTO] = v } }
    }

    /** 最近一次听书的书 id：进程被杀后媒体卡「继续播放」靠它重建播放列表 */
    val lastAudioBook = MutableStateFlow(initial[KEY_LAST_AUDIO_BOOK] ?: "")
    fun setLastAudioBook(v: String) {
        if (lastAudioBook.value == v) return
        lastAudioBook.value = v
        ioScope.launch { store.edit { it[KEY_LAST_AUDIO_BOOK] = v } }
    }

    val bgTexture = MutableStateFlow((initial[KEY_BG_TEXTURE] ?: 0).coerceIn(0, 2))
    fun setBgTexture(v: Int) = setInt(KEY_BG_TEXTURE, v.coerceIn(0, 2), bgTexture)

    val textureOpacity = MutableStateFlow((initial[KEY_TEXTURE_OPACITY] ?: 55).coerceIn(5, 100))
    fun setTextureOpacity(v: Int) = setInt(KEY_TEXTURE_OPACITY, v.coerceIn(5, 100), textureOpacity)

    val bgImagePath: MutableStateFlow<String> = MutableStateFlow(initial[KEY_BG_IMAGE_PATH] ?: "")
    fun setBgImagePath(v: String) = setString(KEY_BG_IMAGE_PATH, v, bgImagePath)

    val bgOpacity = MutableStateFlow((initial[KEY_BG_OPACITY] ?: 25).coerceIn(5, 95))
    fun setBgOpacity(v: Int) = setInt(KEY_BG_OPACITY, v.coerceIn(5, 95), bgOpacity)

    val readFont = MutableStateFlow((initial[KEY_READ_FONT] ?: 0).coerceIn(0, 2))
    fun setReadFont(v: Int) = setInt(KEY_READ_FONT, v.coerceIn(0, 2), readFont)

    val fontPath: MutableStateFlow<String> =
        MutableStateFlow(initial[KEY_FONT_PATH] ?: "")
    fun setFontPath(v: String) {
        fontPath.value = v
        ioScope.launch { store.edit { it[KEY_FONT_PATH] = v } }
    }

    val readMode: MutableStateFlow<Int> = MutableStateFlow(loadReadMode(initial))
    fun setReadMode(v: Int) = setInt(KEY_READ_MODE, v.coerceIn(0, 5), readMode)

    val autoPage = MutableStateFlow(initial[KEY_AUTO_PAGE] ?: false)
    fun setAutoPage(v: Boolean) = setBool(KEY_AUTO_PAGE, v, autoPage)

    val autoPageSec = MutableStateFlow(initial[KEY_AUTO_PAGE_SEC] ?: 30)
    fun setAutoPageSec(v: Int) = setInt(KEY_AUTO_PAGE_SEC, v.coerceIn(5, 300), autoPageSec)

    val autoScrollSpeed = MutableStateFlow(initial[KEY_AUTO_SCROLL_SPEED] ?: 1f)
    fun setAutoScrollSpeed(v: Float) =
        setFloat(KEY_AUTO_SCROLL_SPEED, v.coerceIn(0.25f, 3f), autoScrollSpeed)

    val skipBrackets = MutableStateFlow(initial[KEY_SKIP_BRACKETS] ?: true)
    fun setSkipBrackets(v: Boolean) = setBool(KEY_SKIP_BRACKETS, v, skipBrackets)

    // ---------------- 听书行为 ----------------

    val autoNext = MutableStateFlow(initial[KEY_AUTO_NEXT] ?: true)
    fun setAutoNext(v: Boolean) = setBool(KEY_AUTO_NEXT, v, autoNext)

    val prefetchAhead = MutableStateFlow(initial[KEY_PREFETCH_AHEAD] ?: 5)
    fun setPrefetchAhead(v: Int) = setInt(KEY_PREFETCH_AHEAD, v.coerceIn(0, 50), prefetchAhead)

    val poolChapters = MutableStateFlow((initial[KEY_POOL_CHAPTERS] ?: 20).coerceAtLeast(0))
    fun setPoolChapters(v: Int) = setInt(KEY_POOL_CHAPTERS, v.coerceAtLeast(0), poolChapters)

    /** 书架滚动位置 */
    val shelfScroll = MutableStateFlow(initial[KEY_SHELF_SCROLL] ?: 0)
    fun setShelfScroll(v: Int) = setInt(KEY_SHELF_SCROLL, v.coerceAtLeast(0), shelfScroll)

    /**
     * 屏幕方向：0 跟随系统，1 竖屏，2 横屏。
     * 阅读页进出时应用/恢复，不影响别处。
     */
    val orientation = MutableStateFlow((initial[KEY_ORIENTATION] ?: 0).coerceIn(0, 2))
    fun setOrientation(v: Int) = setInt(KEY_ORIENTATION, v.coerceIn(0, 2), orientation)

    // ---------------- 内部 ----------------

    private fun setInt(key: Preferences.Key<Int>, v: Int, flow: MutableStateFlow<Int>) {
        flow.value = v
        ioScope.launch { store.edit { it[key] = v } }
    }

    private fun setBool(key: Preferences.Key<Boolean>, v: Boolean, flow: MutableStateFlow<Boolean>) {
        flow.value = v
        ioScope.launch { store.edit { it[key] = v } }
    }

    private fun setFloat(key: Preferences.Key<Float>, v: Float, flow: MutableStateFlow<Float>) {
        flow.value = v
        ioScope.launch { store.edit { it[key] = v } }
    }

    private fun setString(key: Preferences.Key<String>, v: String, flow: MutableStateFlow<String>) {
        flow.value = v
        ioScope.launch { store.edit { it[key] = v } }
    }

    /**
     * 翻页方式迁移（老编号 1仿真 2覆盖 3平移 4无动画 → 现编号 0滚动 1覆盖 2平移 3无动画 4上下 5仿真）。
     * 只跑一次，和原来 SP 时代的逻辑一致；迁移结果写回 DataStore。
     */
    private fun loadReadTheme(prefs: Preferences): Int {
        if (prefs[KEY_THEME_DEFAULT_V2] != true) {
            val raw = prefs[KEY_READ_THEME]
            // 新版默认改为护眼米黄色（1）；保留用户已主动选好的夜间模式（2）
            val migrated = if (raw == null || raw == 0) 1 else raw.coerceIn(0, 4)
            ioScope.launch {
                store.edit {
                    it[KEY_READ_THEME] = migrated
                    it[KEY_THEME_DEFAULT_V2] = true
                }
            }
            return migrated
        }
        return (prefs[KEY_READ_THEME] ?: 1).coerceIn(0, 4)
    }

    private fun loadReadMode(prefs: Preferences): Int {
        if (prefs[KEY_READ_MODE_V3] != true) {
            val raw = prefs[KEY_READ_MODE]
            val migrated = if (raw == null) {
                // 新用户默认「覆盖」翻页（1），对齐番茄/起点等主流阅读器
                1
            } else {
                when (raw) {
                    1 -> 2
                    2 -> 1
                    3 -> 2
                    4 -> 3
                    else -> raw
                }.coerceIn(0, 5)
            }
            ioScope.launch {
                store.edit {
                    it[KEY_READ_MODE] = migrated
                    it[KEY_READ_MODE_V3] = true
                }
            }
            return migrated
        }
        return (prefs[KEY_READ_MODE] ?: 1).coerceIn(0, 5)
    }
}
