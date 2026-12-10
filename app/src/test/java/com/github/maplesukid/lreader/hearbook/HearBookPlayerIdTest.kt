package com.github.maplesukid.lreader.hearbook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import com.github.maplesukid.lreader.hearbook.audio.HearBookPlayer

/**
 * 播放列表条目 id：纯函数单测，不需要 Robolectric。
 * 格式 "B{bookId}C{chapter}G{group}"：
 * - 同一章共享 "B{bid}C{ch}G" 前缀，可按章查找/删除；
 * - bookId 是小写 UUID（无大写 C），反解无歧义。
 */
class HearBookPlayerIdTest {

    @Test
    fun mediaIdRoundTrip() {
        val bid = "123e4567-e89b-12d3-a456-426614174000"
        val id = HearBookPlayer.mediaIdFor(bid, 12, 34)
        val parsed = HearBookPlayer.parseMediaId(id)
        assertEquals(Triple(bid, 12, 34), parsed)
    }

    @Test
    fun keyIsPrefixOfItsItems() {
        val key = HearBookPlayer.keyOf("abc", 3)
        assertEquals("BabcC3G", key)
        assert(HearBookPlayer.mediaIdFor("abc", 3, 7).startsWith(key))
        // 章号 3 的前缀不能匹配到第 30 章
        assert(!HearBookPlayer.mediaIdFor("abc", 30, 0).startsWith(key))
    }

    @Test
    fun parseRejectsGarbage() {
        assertNull(HearBookPlayer.parseMediaId(""))
        assertNull(HearBookPlayer.parseMediaId("BabcC3")) // 缺组号
        assertNull(HearBookPlayer.parseMediaId("xyz"))
    }

    @Test
    fun mergedIdSharesChapterPrefix() {
        val key = HearBookPlayer.keyOf("abc", 3)
        val merged = HearBookPlayer.mergedIdFor("abc", 3)
        // 按章查找/删除走前缀匹配，合并条目同样命中
        assert(merged.startsWith(key))
        assertEquals(Triple("abc", 3, HearBookPlayer.GROUP_MERGED), HearBookPlayer.parseMediaId(merged))
    }

    @Test
    fun mergedIdDoesNotCollideWithGroups() {
        // 章号 3 的合并条目不能被误判成第 30 章的组
        val key30 = HearBookPlayer.keyOf("abc", 30)
        assert(!HearBookPlayer.mergedIdFor("abc", 3).startsWith(key30))
        // 普通组 id 照旧解出数字组号，不受 M 分支影响
        assertEquals(Triple("abc", 3, 7), HearBookPlayer.parseMediaId("BabcC3G7"))
    }
}
