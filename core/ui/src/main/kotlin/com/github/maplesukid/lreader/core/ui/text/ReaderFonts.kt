package com.github.maplesukid.lreader.core.ui.text

import android.content.Context
import android.net.Uri
import androidx.compose.ui.text.font.FontFamily
import java.io.File

/**
 * 阅读字体：内置三种 + 系统字体目录 + 用户导入字体。
 *
 * Android 没有公开的“枚举已安装字体”API，只能读 /system/fonts；
 * 部分机型不可读时列表为空，不影响内置字体与已导入字体。
 */
object ReaderFonts {

    data class FontOption(val label: String, val path: String)

    private val extensions = listOf(".ttf", ".otf", ".ttc")

    private val blacklist = listOf(
        "emoji", "icon", "symbol", "material", "noto_color", "notoemoji",
        "droid_sans_fallback", "webview",
    )

    @Volatile
    private var systemCache: List<FontOption>? = null

    /** 内置字体：0 默认，1 衬线，2 等宽。 */
    fun builtIn(familyIndex: Int): FontFamily = when (familyIndex) {
        1 -> FontFamily.Serif
        2 -> FontFamily.Monospace
        else -> FontFamily.Default
    }

    /** 整条字体链路：内置索引 + 已导入路径；路径不可用时回退内置。 */
    fun resolve(fontFamily: Int, fontPath: String): FontFamily =
        family(fontPath) ?: builtIn(fontFamily)

    fun systemFonts(): List<FontOption> {
        systemCache?.let { return it }
        val out = mutableListOf<FontOption>()
        runCatching {
            File("/system/fonts").listFiles()?.forEach { f ->
                if (!f.isFile) return@forEach
                val name = f.name.lowercase()
                if (extensions.none { name.endsWith(it) }) return@forEach
                if (blacklist.any { name.contains(it) }) return@forEach
                val label = f.nameWithoutExtension.replace('_', ' ').replace('-', ' ')
                out.add(FontOption(label, f.absolutePath))
            }
        }
        val sorted = out.distinctBy { it.path }.sortedBy { it.label.lowercase() }
        systemCache = sorted
        return sorted
    }

    fun fontsDir(context: Context): File = File(context.filesDir, "fonts").apply { mkdirs() }

    fun importedFonts(context: Context): List<FontOption> {
        val out = mutableListOf<FontOption>()
        runCatching {
            fontsDir(context).listFiles()?.forEach { f ->
                if (!f.isFile) return@forEach
                if (extensions.none { f.name.lowercase().endsWith(it) }) return@forEach
                out.add(FontOption(f.nameWithoutExtension, f.absolutePath))
            }
        }
        return out.sortedBy { it.label.lowercase() }
    }

    /** 从 SAF 导入字体；重名自动加序号，失败返回 null。 */
    fun importFont(context: Context, uri: Uri, displayName: String?): File? {
        val raw = (displayName ?: uri.lastPathSegment ?: "font.ttf").trim()
        if (extensions.none { raw.lowercase().endsWith(it) }) return null
        val base = raw.take(60)
            .filter { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' || it == ' ' }
            .ifBlank { "font.ttf" }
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

    fun deleteImported(path: String): Boolean {
        familyCache.remove(path)
        return runCatching { File(path).delete() }.getOrDefault(false)
    }

    /** path -> FontFamily 缓存：Typeface.createFromFile 很贵，不能每次重组都建。 */
    private val familyCache = java.util.concurrent.ConcurrentHashMap<String, FontFamily>()

    fun family(path: String): FontFamily? {
        if (path.isBlank()) return null
        familyCache[path]?.let { return it }
        return runCatching {
            val file = File(path)
            if (!file.exists()) return null
            val typeface = android.graphics.Typeface.createFromFile(file)
            FontFamily(typeface).also { familyCache[path] = it }
        }.getOrNull()
    }
}
