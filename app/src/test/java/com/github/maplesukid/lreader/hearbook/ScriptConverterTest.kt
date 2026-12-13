package com.github.maplesukid.lreader.hearbook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.github.maplesukid.lreader.hearbook.data.ScriptConverter

/** 纯 JVM 测试：opencc4j 是纯 Java 库，不需要 Robolectric */
class ScriptConverterTest {

    @Test
    fun origPassesThrough() {
        val text = "第一章 夜谈。Hello 123。"
        assertEquals(text, ScriptConverter.convert(text, ScriptConverter.ORIG))
        assertEquals(text, ScriptConverter.convert(text, "unknown"))
    }

    @Test
    fun simplifiedToTraditional() {
        // 国/龙/发 都是简繁有别的常用字
        val out = ScriptConverter.convert("中国龙", ScriptConverter.HANT)
        assertEquals("中國龍", out)
    }

    @Test
    fun traditionalToSimplified() {
        val out = ScriptConverter.convert("中國龍", ScriptConverter.HANS)
        assertEquals("中国龙", out)
    }

    @Test
    fun asciiAndDigitsUnchanged() {
        // ASCII 与数字在两种脚本里写法一致，转完应该原样
        val text = "Chapter 12: test 123!?"
        assertEquals(text, ScriptConverter.convert(text, ScriptConverter.HANT))
        assertEquals(text, ScriptConverter.convert(text, ScriptConverter.HANS))
    }

    @Test
    fun queryVariantsCoverBothScripts() {
        // 原文模式：只查一次
        assertEquals(listOf("测试"), ScriptConverter.queryVariants("测试", ScriptConverter.ORIG))
        // 繁体显示：原文查询 + 简体查询各一次
        val variants = ScriptConverter.queryVariants("測試", ScriptConverter.HANT)
        assertEquals(2, variants.size)
        assertTrue(variants.contains("測試"))
        assertTrue(variants.contains("测试"))
        // ASCII 查询转完一样：只查一次，别浪费
        assertEquals(listOf("abc"), ScriptConverter.queryVariants("abc", ScriptConverter.HANT))
    }
}
