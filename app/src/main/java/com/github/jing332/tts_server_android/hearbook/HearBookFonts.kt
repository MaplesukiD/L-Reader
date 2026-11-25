package com.github.jing332.tts_server_android.hearbook

import androidx.compose.ui.text.font.FontFamily
import java.io.File

/**
 * 阅读字体：
 *   - 内置三种（系统默认 / 衬线 / 等宽）
 *   - 额外支持从 /system/fonts 里挑系统字体
 *
 * 注意：Android 没有公开的"枚举已安装字体"API，只能读 /system/fonts 目录。
 * 部分机型该目录不可读，此时列表为空，不影响内置字体。
 */
object HearBookFonts {

    data class SysFont(val label: String, val path: String)

    private val exts = listOf(".ttf", ".otf", ".ttc")

    /** 不推荐出现在正文里的字体（图标字体、emoji 等） */
    private val blacklist = listOf(
        "emoji", "icon", "symbol", "material", "noto_color", "notoemoji",
        "droid_sans_fallback", "webview"
    )

    @Volatile
    private var cache: List<SysFont>? = null

    fun systemFonts(): List<SysFont> {
        cache?.let { return it }
        val out = mutableListOf<SysFont>()
        runCatching {
            File("/system/fonts").listFiles()?.forEach { f ->
                if (!f.isFile) return@forEach
                val name = f.name.lowercase()
                if (exts.none { name.endsWith(it) }) return@forEach
                if (blacklist.any { name.contains(it) }) return@forEach
                val label = f.nameWithoutExtension
                    .replace('_', ' ')
                    .replace('-', ' ')
                out.add(SysFont(label, f.absolutePath))
            }
        }
        val sorted = out.distinctBy { it.path }.sortedBy { it.label.lowercase() }
        cache = sorted
        return sorted
    }

    /** path -> FontFamily 缓存：Typeface.createFromFile 很贵，绝不能每次重组都建 */
    private val familyCache = java.util.concurrent.ConcurrentHashMap<String, FontFamily>()

    /** 按路径加载字体，失败返回 null（调用方回退到内置字体） */
    fun family(path: String): FontFamily? {
        if (path.isBlank()) return null
        familyCache[path]?.let { return it }
        return runCatching {
            val file = File(path)
            if (!file.exists()) return null
            val tf = android.graphics.Typeface.createFromFile(file)
            FontFamily(tf).also { familyCache[path] = it }
        }.getOrNull()
    }
}
