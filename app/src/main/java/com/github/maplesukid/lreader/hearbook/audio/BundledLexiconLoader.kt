package com.github.maplesukid.lreader.hearbook.audio

import com.github.maplesukid.lreader.App
import com.github.maplesukid.lreader.core.data.HearBookLog
import java.io.InputStream

/**
 * 打包纯文本词表加载器（UTF-8，一行一词，忽略空行与 `#` 注释行）：
 * - 生产端仅走 Android `assets.open(...)`，失败时打 warn 日志并返回空集；
 * - 纯 JVM 单测通过 [loadWordsFromStream] / [loadWordsFromClassLoader] 显式传参读取。
 */
internal object BundledLexiconLoader {

    fun loadWords(assetName: String): Set<String> = try {
        App.instance.assets.open(assetName).use { loadWordsFromStream(it) }
    } catch (e: Throwable) {
        runCatching {
            HearBookLog.warn(
                "词表",
                "读取打包词表失败：$assetName（${e.javaClass.simpleName}: ${e.message ?: "unknown"}）",
            )
        }
        emptySet()
    }

    fun loadWordsFromClassLoader(loader: ClassLoader, resourceName: String): Set<String> {
        val stream = loader.getResourceAsStream(resourceName)
            ?: loader.getResourceAsStream("assets/$resourceName")
            ?: return emptySet()
        return stream.use { loadWordsFromStream(it) }
    }

    fun loadWordsFromStream(input: InputStream): Set<String> =
        input.bufferedReader(Charsets.UTF_8).useLines { lines ->
            parseWords(lines)
        }

    fun parseWords(lines: Sequence<String>): Set<String> =
        lines.map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .toSet()
}
