package com.github.maplesukid.lreader.hearbook.data

import com.github.houbb.opencc4j.util.ZhConverterUtil

/**
 * 简繁转换（OpenCC 纯 Java 版，完全离线）。
 *
 * 约定：
 * - 库里永远存原文（导入时是什么就是什么），索引（FTS）也建在原文上；
 * - 只在"读出来"的那一刻转换：正文显示、朗读合成、搜索框提示；
 * - 搜索查询要转回原文脚本：因为不知道原文是哪种，两种都查一遍（毫秒级，无感）。
 */
object ScriptConverter {

    /** 不转换，看原文 */
    const val ORIG = "orig"

    /** 简体 */
    const val HANS = "hans"

    /** 繁体 */
    const val HANT = "hant"

    fun isValid(script: String): Boolean =
        script == ORIG || script == HANS || script == HANT

    fun label(script: String): String = when (script) {
        HANS -> "简体"
        HANT -> "繁体"
        else -> "原文"
    }

    /** 正文/朗读：原文 -> 目标脚本。失败（字典缺失等）直接返回原文，别炸阅读 */
    fun convert(text: String, script: String): String {
        if (script != HANS && script != HANT) return text
        if (text.isEmpty()) return text
        return runCatching {
            if (script == HANT) ZhConverterUtil.toTraditional(text)
            else ZhConverterUtil.toSimple(text)
        }.getOrElse { text }
    }

    /**
     * 搜索用：查询词 + 转成另一脚本的版本（去重）。
     * 索引建在原文上，但不知道原文是哪种脚本，两个都查，命中合并。
     */
    fun queryVariants(query: String, displayScript: String): List<String> {
        if (displayScript != HANT && displayScript != HANS) return listOf(query)
        val other = convert(query, if (displayScript == HANT) HANS else HANT)
        return if (other == query) listOf(query) else listOf(query, other)
    }
}
