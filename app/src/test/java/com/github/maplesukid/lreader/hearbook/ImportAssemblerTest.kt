package com.github.maplesukid.lreader.hearbook

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import com.github.maplesukid.lreader.hearbook.data.ImportAssembler
import com.github.maplesukid.lreader.hearbook.data.ImportPlanChapter

class ImportAssemblerTest {

    private fun plan(
        title: String,
        drop: Boolean = false,
        splitKeyword: String? = null,
    ) = ImportPlanChapter(title, drop, splitKeyword)

    private fun run(plans: List<ImportPlanChapter>, inputs: List<Pair<String, String>>): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        val asm = ImportAssembler(plans) { t, x, _ -> out.add(t to x) }
        runBlocking {
            for ((t, x) in inputs) asm.accept(t, x)
            asm.flush()
        }
        return out
    }

    private fun runVolumed(plans: List<ImportPlanChapter>, inputs: List<Triple<String, String, String>>): List<Triple<String, String, String>> {
        val out = mutableListOf<Triple<String, String, String>>()
        val asm = ImportAssembler(plans) { t, x, v -> out.add(Triple(t, x, v)) }
        runBlocking {
            for ((t, x, v) in inputs) asm.accept(t, x, v)
            asm.flush()
        }
        return out
    }

    @Test
    fun plainPassthroughKeepsOrder() {
        val out = run(
            listOf(plan("第一章"), plan("第二章")),
            listOf("第一章" to "aaa", "第二章" to "bbb"),
        )
        assertEquals(listOf("第一章" to "aaa", "第二章" to "bbb"), out)
    }

    @Test
    fun renameAndDrop() {
        val out = run(
            listOf(
                plan("第一章").apply { title = "开篇" },
                plan("第二章").apply { drop = true },
                plan("第三章"),
            ),
            listOf("第一章" to "aaa", "第二章" to "bbb", "第三章" to "ccc"),
        )
        assertEquals(listOf("开篇" to "aaa", "第三章" to "ccc"), out)
    }

    @Test
    fun splitAtKeywordLine() {
        val out = run(
            listOf(plan("第一章").apply { splitKeyword = "分界" }),
            listOf("第一章" to "aaa\n分界在此\nbbb"),
        )
        assertEquals(
            listOf("第一章" to "aaa", "分界在此" to "bbb"),
            out,
        )
    }

    @Test
    fun splitInLaterChapterKeepsPrevious() {
        val out = run(
            listOf(
                plan("第一章"),
                plan("第二章").apply { splitKeyword = "分界" },
            ),
            listOf("第一章" to "aaa", "第二章" to "bbb\n分界在此\nccc"),
        )
        // 拆分：前半独立成章，后半另起一章
        assertEquals(
            listOf("第一章" to "aaa", "第二章" to "bbb", "分界在此" to "ccc"),
            out,
        )
    }

    @Test
    fun volumeFollowsChapter() {
        val out = runVolumed(
            listOf(plan("第一卷"), plan("第一章"), plan("第二章")),
            listOf(
                Triple("第一卷", "卷首语", "第一卷"),
                Triple("第一章", "aaa", "第一卷"),
                Triple("第二章", "bbb", "第一卷"),
            ),
        )
        assertEquals(
            listOf(
                Triple("第一卷", "卷首语", "第一卷"),
                Triple("第一章", "aaa", "第一卷"),
                Triple("第二章", "bbb", "第一卷"),
            ),
            out,
        )
    }

    @Test
    fun splitKeywordNotFoundKeepsWholeChapter() {
        val out = run(
            listOf(plan("第一章").apply { splitKeyword = "不存在" }),
            listOf("第一章" to "aaa\nbbb"),
        )
        assertEquals(listOf("第一章" to "aaa\nbbb"), out)
    }
}
