package com.github.maplesukid.common.utils

import java.io.InputStream

object FileUtils {
    /**
     * 按行读取文本
     */
    fun InputStream.readAllText(): String {
        return use {
            bufferedReader().use { reader ->
                val buffer = StringBuilder()
                var str: String?
                while (reader.readLine().also { str = it } != null) {
                    buffer.appendLine(str)
                }
                buffer.toString()
            }
        }
    }
}
