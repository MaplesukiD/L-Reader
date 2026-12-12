package com.github.maplesukid.lreader.core.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PaginationTest {

    @Test
    fun `空正文返回单页空列表`() {
        assertEquals(listOf(emptyList<Int>()), Pagination.pages(emptyList()))
    }

    @Test
    fun `按目标字数切页且不重复段落`() {
        val paragraphs = listOf("一".repeat(50), "二".repeat(50), "三".repeat(50))
        val pages = Pagination.pages(paragraphs, targetChars = 60)

        assertEquals(listOf(listOf(0), listOf(1), listOf(2)), pages)
    }

    @Test
    fun `单段超长时独占一页`() {
        val paragraphs = listOf("一".repeat(500), "二")
        val pages = Pagination.pages(paragraphs, targetChars = 100)

        assertEquals(listOf(listOf(0), listOf(1)), pages)
    }

    @Test
    fun `页文本按段落拼接`() {
        val pages = Pagination.pageTexts(listOf("甲", "乙"), targetChars = 1)

        assertEquals(listOf("甲", "乙"), pages)
    }

    @Test
    fun `字号越大每页字数越少且被限幅`() {
        val small = Pagination.targetCharsFor(fontSizeSp = 12, lineHeightSp = 20)
        val large = Pagination.targetCharsFor(fontSizeSp = 32, lineHeightSp = 48)

        assertTrue(large < small)
        assertTrue(small in 200..3000)
        assertTrue(large in 200..3000)
    }
}
