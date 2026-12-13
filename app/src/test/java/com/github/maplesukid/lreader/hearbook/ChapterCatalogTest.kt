package com.github.maplesukid.lreader.hearbook

import com.github.maplesukid.lreader.hearbook.data.BookMeta
import com.github.maplesukid.lreader.hearbook.data.ChapterCatalog
import com.github.maplesukid.lreader.hearbook.data.ChapterKind
import com.github.maplesukid.lreader.hearbook.data.ChapterMeta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 章节目录规范化：三态分类 + 正文自编号 + 标题清洗 + 简繁。
 *
 * 纯函数，不依赖 Android/数据库，直接喂标题列表断言显示结果。
 * 重点盯住曾经踩过的坑：全角空格、括号包章号、卷首杂项、繁体、作者跳号。
 */
class ChapterCatalogTest {

    private fun displays(vararg titles: String): List<String> =
        ChapterCatalog.build(titles.toList()).items.map { it.displayTitle }

    @Test
    fun bodyIsNumberedByItsOwnOrder() {
        assertEquals(
            listOf("第1章 启程", "第2章 夜谈", "第3章 收网"),
            displays("第一章 启程", "第二章 夜谈", "第三章 收网"),
        )
        // 作者自己的编号一律不采信：跳号/补章都按 BODY 出现顺序重排
        assertEquals(
            listOf("第1章 A", "第2章 B", "第3章 C"),
            displays("第1章 A", "第2章 B", "第5章 C"),
        )
    }

    @Test
    fun fullWidthSpaceSeparatorIsStripped() {
        // 中文 TXT 里 "第一章　风起"（U+3000）极常见，而 \s 在 JVM/Android 都只认 ASCII
        assertEquals(
            listOf("第1章 风起", "第2章 云涌"),
            displays("第一章\u3000风起", "第二章\u3000云涌"),
        )
        assertEquals(
            listOf("第1章 起", "番外一"),
            displays("第一章 起", "番外\u3000日常"),
        )
    }

    @Test
    fun bracketWrappedChapterNumberIsNormalized() {
        assertEquals(
            listOf("楔子", "第1章 风起青萍", "第2章 大战"),
            displays("《序章》世界线", "【第一章】风起青萍", "【第二章】大战"),
        )
        assertEquals(
            listOf("第1章 开端", "第2章 深入"),
            displays("（第一章）开端", "（第二章）深入"),
        )
    }

    @Test
    fun frontAndBackMatterAreClassified() {
        val cat = ChapterCatalog.build(
            listOf(
                "内容简介", "楔子", "第一章 起", "第二章 承",
                "番外 日常", "番外 旅行", "后记", "尾声", "完本感言",
            ),
        )
        assertEquals(
            listOf("简介", "楔子", "第1章 起", "第2章 承", "番外一", "番外二", "后记", "尾声", "感言"),
            cat.items.map { it.displayTitle },
        )
        assertEquals(2, cat.bodyCount)
        assertEquals(ChapterKind.FRONT, cat.items[0].kind)
        assertEquals(ChapterKind.BACK, cat.items[4].kind)
    }

    @Test
    fun unknownFrontMatterKeepsItsTitleAndDoesNotShiftBody() {
        // 认不出来的卷首杂项：显示自己的标题，不占正文编号，也不冒充"简介"
        assertEquals(
            listOf("版权声明", "公告", "第1章 起点"),
            displays("版权声明", "公告", "第一章 起点"),
        )
        // 正文中途的上架感言同理：前后正文编号保持连续
        assertEquals(
            listOf("第1章 起", "感言", "第2章 承"),
            displays("第一章 起", "上架感言", "第二章 承"),
        )
    }

    @Test
    fun traditionalTitlesAreClassifiedToo() {
        assertEquals(
            listOf("简介", "第1章 風起", "后记", "尾声"),
            displays("簡介", "第一章 風起", "後記", "尾聲"),
        )
    }

    @Test
    fun finalChapterIsAlwaysBody() {
        assertEquals(
            listOf("第1章 起", "第2章 终章 告别"),
            displays("第一章 起", "终章 告别"),
        )
    }

    @Test
    fun bookWithOnlyBackMatterFallsBackToBody() {
        val cat = ChapterCatalog.build(listOf("番外一 日常", "番外二 旅行"))
        assertEquals(
            listOf("第1章 番外一 日常", "第2章 番外二 旅行"),
            cat.items.map { it.displayTitle },
        )
        assertEquals(2, cat.bodyCount)
    }

    @Test
    fun sameFixedLabelGetsSequenceSuffix() {
        assertEquals(
            listOf("简介一", "简介二", "第1章 起"),
            displays("书名：某书", "内容简介", "第一章 起"),
        )
    }

    @Test
    fun cleanTitleDropsChapterNumberAndTruncates() {
        assertEquals("第九场", ChapterCatalog.cleanTitle("第909章第九场"))
        assertEquals("标题没有空格", ChapterCatalog.cleanTitle("第一章标题没有空格"))
        assertEquals("风起", ChapterCatalog.cleanTitle("（第一章 风起）"))

        val long = ChapterCatalog.cleanTitle("第一章 " + "很长的标题".repeat(8))
        assertTrue("超 24 字应截断并加省略号，实际:$long", long.length == 25 && long.endsWith("…"))
    }

    @Test
    fun bodyProgressAndBodyNoLookup() {
        val cat = ChapterCatalog.build(listOf("简介", "第一章 起", "第二章 承", "番外 日常"))
        assertEquals(0 to 2, cat.bodyProgress(0))   // FRONT 还没进正文
        assertEquals(1 to 2, cat.bodyProgress(1))
        assertEquals(2 to 2, cat.bodyProgress(2))
        assertEquals(2 to 2, cat.bodyProgress(3))   // BACK 视作正文已走完
        assertEquals(2, cat.indexForBodyNo(2))
        assertNull(cat.indexForBodyNo(3))

        // FRONT 占存储下标但不占正文号：第 1 个正文章在下标 2
        val cat2 = ChapterCatalog.build(listOf("简介", "序言", "第一章 起"))
        assertEquals(2, cat2.indexForBodyNo(1))
    }

    @Test
    fun forBookSharesOneCatalog() {
        val book = BookMeta(
            id = "b1",
            name = "测试书",
            chapters = listOf(
                ChapterMeta(index = 0, title = "简介", chars = 0, groupCount = 0),
                ChapterMeta(index = 1, title = "第一章 起", chars = 100, groupCount = 1),
            ),
        )
        val cat = ChapterCatalog.forBook(book)
        assertEquals("简介", cat.displayTitle(0))
        assertEquals("第1章 起", cat.displayTitle(1))
        // 同一本书走缓存，不重复扫描
        assertTrue(cat === ChapterCatalog.forBook(book))
    }
}
