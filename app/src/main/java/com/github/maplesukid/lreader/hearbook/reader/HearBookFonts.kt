package com.github.maplesukid.lreader.hearbook.reader

import android.content.Context
import android.net.Uri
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

    /** 用户导入的字体目录：filesDir 下的 fonts 子目录（ttf/otf/ttc） */
    fun fontsDir(context: Context): File =
        File(context.filesDir, "fonts").apply { mkdirs() }

    /** 已导入的字体（按文件名排序）：设置页列表用 */
    fun importedFonts(context: Context): List<SysFont> {
        val out = mutableListOf<SysFont>()
        runCatching {
            fontsDir(context).listFiles()?.forEach { f ->
                if (!f.isFile) return@forEach
                val name = f.name.lowercase()
                if (exts.none { name.endsWith(it) }) return@forEach
                out.add(SysFont(f.nameWithoutExtension, f.absolutePath))
            }
        }
        return out.sortedBy { it.label.lowercase() }
    }

    /**
     * 从 SAF uri 导入字体：只认 ttf/otf/ttc（后缀判断），重名自动加后缀。
     * 失败返回 null（调用方 toast 原因）。
     */
    fun importFont(context: Context, uri: Uri, displayName: String?): File? {
        val raw = (displayName ?: uri.lastPathSegment ?: "font.ttf").trim()
        val lower = raw.lowercase()
        if (exts.none { lower.endsWith(it) }) return null
        val base = raw.take(60).filter { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' || it == ' ' }.ifBlank { "font.ttf" }
        return runCatching {
            val dir = fontsDir(context)
            var out = File(dir, base)
            var n = 1
            while (out.exists()) {
                val dot = base.lastIndexOf('.')
                val stem = if (dot > 0) base.substring(0, dot) else base
                val ext = if (dot > 0) base.substring(dot) else ".ttf"
                out = File(dir, "${stem}_$n$ext")
                n++
            }
            context.contentResolver.openInputStream(uri)?.use { ins ->
                out.outputStream().use { ins.copyTo(it) }
            } ?: return null
            if (out.length() <= 0) {
                out.delete()
                return null
            }
            out
        }.getOrNull()
    }

    /** 删除已导入的字体（含内存缓存）：当前正在用的话调用方负责回退内置字体 */
    fun deleteImported(path: String): Boolean {
        familyCache.remove(path)
        return runCatching { File(path).delete() }.getOrDefault(false)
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
