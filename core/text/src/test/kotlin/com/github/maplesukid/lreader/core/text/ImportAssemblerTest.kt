package com.github.maplesukid.lreader.core.text

import com.github.maplesukid.lreader.core.model.imports.ImportPlanChapter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class ImportAssemblerTest {

    private class Recorder {
        val written = mutableListOf<Triple<String, String, String>>()
    }

    @Test
    fun `drop 的章节被跳过但序号继续对齐`() = runBlocking {
        val recorder = Recorder()
        val plans = listOf(
            ImportPlanChapter(title = "一"),
            ImportPlanChapter(title = "二", drop = true),
            ImportPlanChapter(title = "三"),
        )
        val assembler = ImportAssembler(plans) { title, text, volume ->
            recorder.written += Triple(title, text, volume)
        }

        assembler.accept("一", "正文一")
        assembler.accept("二", "正文二")
        assembler.accept("三", "正文三")
        assembler.flush()

        assertEquals(listOf("一", "三"), recorder.written.map { it.first })
        assertEquals(listOf("正文一", "正文三"), recorder.written.map { it.second })
    }

    @Test
    fun `改名与卷名透传`() = runBlocking {
        val recorder = Recorder()
        val plans = listOf(ImportPlanChapter(title = "新标题"))
        val assembler = ImportAssembler(plans) { title, text, volume ->
            recorder.written += Triple(title, text, volume)
        }

        assembler.accept("旧标题", "正文", "第一卷")
        assembler.flush()

        assertEquals(listOf(Triple("新标题", "正文", "第一卷")), recorder.written)
    }

    @Test
    fun `关键词拆分把命中行作为新章标题`() = runBlocking {
        val recorder = Recorder()
        val plans = listOf(ImportPlanChapter(title = "一", splitKeyword = "第2章"))
        val assembler = ImportAssembler(plans) { title, text, volume ->
            recorder.written += Triple(title, text, volume)
        }

        assembler.accept("一", "前文\n第2章 起点\n后文")
        assembler.flush()

        assertEquals(2, recorder.written.size)
        assertEquals("一", recorder.written[0].first)
        assertEquals("前文", recorder.written[0].second)
        assertEquals("第2章 起点", recorder.written[1].first)
        assertEquals("后文", recorder.written[1].second)
    }

    @Test
    fun `空正文被忽略`() = runBlocking {
        val recorder = Recorder()
        val assembler = ImportAssembler(emptyList()) { title, text, volume ->
            recorder.written += Triple(title, text, volume)
        }

        assembler.accept("空章", "")
        assembler.flush()

        assertEquals(0, recorder.written.size)
    }
}
