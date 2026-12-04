package com.github.maplesukid.lreader.hearbook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavUtilsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun writeWavProducesReadableHeaderAndDuration() {
        val file = File(tmp.root, "out.wav")
        val sampleRate = 16_000
        val pcm = ByteArray(sampleRate * 2) // 1 秒 16bit 单声道

        WavUtils.writeWav(file, pcm, sampleRate)

        assertTrue(file.exists())
        assertTrue("应先写 tmp 再改名", !File(tmp.root, "out.wav.tmp").exists())

        val head = file.inputStream().use { it.readNBytes(12) }
        assertEquals("RIFF", String(head, 0, 4))
        assertEquals("WAVE", String(head, 8, 4))
        assertEquals(1000, WavUtils.durationMsOf(file))
    }

    @Test
    fun writeSilenceWritesRequestedDuration() {
        val file = File(tmp.root, "silence.wav")
        WavUtils.writeSilence(file, 16_000, 250)
        assertTrue(file.length() > 44)
        assertEquals(250, WavUtils.durationMsOf(file))
    }

    @Test
    fun durationOfBrokenFileIsZero() {
        val file = File(tmp.root, "broken.wav")
        file.writeBytes(ByteArray(10))
        assertEquals(0, WavUtils.durationMsOf(file))
        assertNull(WavUtils.audioInfo(file))
    }

    @Test
    fun emptyPcmStillWritesValidFile() {
        val file = File(tmp.root, "empty.wav")
        WavUtils.writeWav(file, ByteArray(0), 16_000)
        assertTrue(file.length() >= 44)
        // data 长度为 0：按无效处理，时长 0
        assertEquals(0, WavUtils.durationMsOf(file))
        assertNull(WavUtils.audioInfo(file))
    }

    @Test
    fun truncatedBodyIsInvalid() {
        // 头声明 1 秒，实际只有 100ms：截断文件，必须判坏（播到一半会炸）
        val file = File(tmp.root, "trunc.wav")
        WavUtils.writeWav(file, ByteArray(16_000 * 2), 16_000)
        val all = file.readBytes()
        file.writeBytes(all.copyOf(44 + 16_000 * 2 / 10))
        assertNull(WavUtils.audioInfo(file))
        assertEquals(0, WavUtils.durationMsOf(file))
        assertTrue(!WavUtils.isWavReadable(file))
    }

    @Test
    fun wrongMagicIsInvalid() {
        val file = File(tmp.root, "fake.wav")
        val buf = ByteArray(1000) { 0x41 }
        // "RIFF....WAVE" 骨架对，但 fmt 不是 PCM(1)
        buf[0] = 'R'.code.toByte()
        buf[1] = 'I'.code.toByte()
        buf[2] = 'F'.code.toByte()
        buf[3] = 'F'.code.toByte()
        buf[8] = 'W'.code.toByte()
        buf[9] = 'A'.code.toByte()
        buf[10] = 'V'.code.toByte()
        buf[11] = 'E'.code.toByte()
        file.writeBytes(buf)
        assertNull(WavUtils.audioInfo(file))
    }

    @Test
    fun extraChunkBeforeDataStillParses() {
        // fmt 与 data 之间插一个 LIST 块：必须跳过，不能按 44 字节固定头硬读
        val file = File(tmp.root, "extra.wav")
        val sr = 16_000
        val pcm = ByteArray(sr * 2) // 1 秒
        val out = ByteBuffer.allocate(44 + 12 + pcm.size).order(ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".toByteArray())
        out.putInt(36 + 12 + pcm.size)
        out.put("WAVE".toByteArray())
        out.put("fmt ".toByteArray())
        out.putInt(16)
        out.putShort(1)
        out.putShort(1)
        out.putInt(sr)
        out.putInt(sr * 2)
        out.putShort(2)
        out.putShort(16)
        out.put("LIST".toByteArray())
        out.putInt(4)
        out.putInt(0x12345678)
        out.put("data".toByteArray())
        out.putInt(pcm.size)
        out.put(pcm)
        file.writeBytes(out.array())
        val info = WavUtils.audioInfo(file)
        assertNotNull(info)
        assertEquals(sr, info!!.sampleRate)
        assertEquals(1000, WavUtils.durationMsOf(file))
    }

    @Test
    fun resolveDurationsKeepsMeasured() {
        val out = WavUtils.resolveDurations(
            listOf(100, 100, 100),
            listOf(1000, 2000, 3000),
        )
        assertEquals(listOf(1000, 2000, 3000), out)
    }

    @Test
    fun resolveDurationsInterpolatesMissing() {
        // 第 2 组缺失：已测量组共 4000ms/200字 = 20ms/字，100 字 → 2000ms
        val out = WavUtils.resolveDurations(
            listOf(100, 100, 100),
            listOf(1000, 0, 3000),
        )
        assertEquals(1000, out[0])
        assertEquals(2000, out[1])
        assertEquals(3000, out[2])
    }

    @Test
    fun resolveDurationsWithNothingMeasuredUsesDefault() {
        val out = WavUtils.resolveDurations(
            listOf(100, 0),
            listOf(0, 0),
        )
        assertEquals(100 * WavUtils.DEFAULT_MS_PER_CHAR, out[0])
        // 0 字组保持 0，不估出奇怪的值
        assertEquals(0, out[1])
    }

    @Test
    fun resolveDurationsTreatsNegativeAsMissing() {
        val out = WavUtils.resolveDurations(
            listOf(100, 100),
            listOf(1000, -5),
        )
        assertEquals(1000, out[0])
        assertEquals(1000, out[1])
    }

    @Test
    fun resolveDurationsLengthMismatchPassesThrough() {
        val durs = listOf(1000)
        assertEquals(durs, WavUtils.resolveDurations(listOf(100, 100), durs))
    }
}
