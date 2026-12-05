package com.github.maplesukid.lreader.hearbook

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx
import java.io.File
import java.nio.charset.Charset

/**
 * 导入编码探测 + 预览：用真实字节（BOM/GBK/无 BOM UTF-16）走完整 detectCharset 链路。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImportEncodingTest {

    // 自给自足：别依赖别的测试类先注入 splitties 全局 appCtx。
    // record/verify 任务的执行顺序/分叉和普通单测不同，跨类全局状态靠不住。
    @Before
    fun setUp() {
        ApplicationProvider.getApplicationContext<android.content.Context>().injectAsAppCtx()
    }

    private val repo by lazy {
        HearBookRepository(ApplicationProvider.getApplicationContext())
    }

    private fun tmpFile(bytes: ByteArray): File {
        val f = File.createTempFile("import-enc", ".txt")
        f.deleteOnExit()
        f.writeBytes(bytes)
        return f
    }

    @Test
    fun utf8BomIsDetected() = runBlocking {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "第一章 引子\n正文。\n".toByteArray(Charsets.UTF_8)
        val preview = repo.previewImport(tmpFile(bytes))
        assertEquals(Charsets.UTF_8, preview.encoding)
        assertEquals(listOf("第一章 引子"), preview.chapters.map { it.title })
        assertTrue(preview.encodingConfident)
    }

    @Test
    fun gbkBytesAreReadable() = runBlocking {
        val text = "第一章 引子\n这里是正文内容测试。\n第二章 展开\n更多正文内容。\n"
        val preview = repo.previewImport(tmpFile(text.toByteArray(Charset.forName("GBK"))))
        // GBK 还是 GB18030 都能正确解码；关键是标题不断、字不乱
        assertEquals(listOf("第一章 引子", "第二章 展开"), preview.chapters.map { it.title })
    }

    @Test
    fun utf16LeBomIsDetected() = runBlocking {
        val body = "第一章 引子\n正文内容。\n".toByteArray(Charsets.UTF_16LE)
        val bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + body
        val preview = repo.previewImport(tmpFile(bytes))
        assertEquals(Charsets.UTF_16LE, preview.encoding)
        assertEquals(listOf("第一章 引子"), preview.chapters.map { it.title })
    }

    @Test
    fun utf16LeWithoutBomIsGuessed() = runBlocking {
        val text = "第一章 Chapter One\nThis is ascii body 12345 test test.\n" +
            "第二章 第二部分\nMore ascii here 67890.\n"
        val preview = repo.previewImport(tmpFile(text.toByteArray(Charsets.UTF_16LE)))
        assertEquals(Charsets.UTF_16LE, preview.encoding)
        assertEquals(listOf("第一章 Chapter One", "第二章 第二部分"), preview.chapters.map { it.title })
    }

    @Test
    fun manualEncodingOverridesAutoDetect() = runBlocking {
        val text = "第一章 引子\n正文。\n"
        val file = tmpFile(text.toByteArray(Charsets.UTF_8))
        // 手动指定 GBK 读 UTF-8 文件：标题解析必然失败（乱码行不是标题）
        val forced = repo.previewImport(file, encoding = Charset.forName("GBK"))
        assertEquals(Charset.forName("GBK"), forced.encoding)
        // 自动探测能正确读出来
        val auto = repo.previewImport(file)
        assertEquals(listOf("第一章 引子"), auto.chapters.map { it.title })
    }
}
