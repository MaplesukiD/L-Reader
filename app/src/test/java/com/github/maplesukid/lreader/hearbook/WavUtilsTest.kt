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
import com.github.maplesukid.lreader.hearbook.audio.WavUtils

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

    private fun tonePcm(seed: Int, len: Int): ByteArray =
        ByteArray(len) { i -> ((i + seed) % 256 - 128).toByte() }

    @Test
    fun concatTwoGroupsIsSeamless() {
        val sr = 16_000
        val a = File(tmp.root, "0.wav")
        val b = File(tmp.root, "1.wav")
        val pcmA = tonePcm(0, sr * 2 / 2) // 0.5 秒
        val pcmB = tonePcm(7, sr * 2) // 1 秒
        WavUtils.writeWav(a, pcmA, sr)
        WavUtils.writeWav(b, pcmB, sr)

        val out = File(tmp.root, "chapter.wav")
        assertEquals(1500, WavUtils.concatWavs(listOf(a, b), out))

        // 内容就是两段 PCM 首尾直连
        val pcm = WavUtils.readPcmData(out)!!
        assertEquals(sr, pcm.sampleRate)
        assertEquals(pcmA.size + pcmB.size, pcm.bytes.size)
        assertTrue(pcm.bytes.copyOfRange(0, pcmA.size).contentEquals(pcmA))
        assertTrue(pcm.bytes.copyOfRange(pcmA.size, pcm.bytes.size).contentEquals(pcmB))
        assertTrue("合并产物自己也要合法", WavUtils.isWavReadable(out))
    }

    @Test
    fun concatRefusesBrokenFileAndLeavesTargetAlone() {
        val sr = 16_000
        val good = File(tmp.root, "0.wav")
        WavUtils.writeWav(good, tonePcm(0, sr), sr)
        val bad = File(tmp.root, "1.wav")
        bad.writeBytes(ByteArray(10))

        val out = File(tmp.root, "chapter.wav")
        assertEquals(0, WavUtils.concatWavs(listOf(good, bad), out))
        assertTrue("失败不能留下半成品", !out.exists())
    }

    @Test
    fun concatRefusesMixedSampleRates() {
        val a = File(tmp.root, "0.wav")
        val b = File(tmp.root, "1.wav")
        WavUtils.writeWav(a, tonePcm(0, 1000), 16_000)
        WavUtils.writeWav(b, tonePcm(0, 1000), 24_000)

        val out = File(tmp.root, "chapter.wav")
        assertEquals(0, WavUtils.concatWavs(listOf(a, b), out))
        assertTrue(!out.exists())
    }

    @Test
    fun concatEmptyListIsZero() {
        assertEquals(0, WavUtils.concatWavs(emptyList(), File(tmp.root, "x.wav")))
    }

    /** 合成 16k 单声道测试音：tone 秒有声 + silence 秒静音，拼成若干段 */
    private fun burstPcm(vararg parts: Pair<Double, Boolean>): ByteArray {
        val sr = 16_000
        val out = mutableListOf<Byte>()
        for ((sec, voiced) in parts) {
            val n = (sr * sec).toInt()
            for (i in 0 until n) {
                val v = if (voiced) (10_000 * Math.sin(2 * Math.PI * 440 * i / sr)).toInt() else 0
                out.add((v and 0xFF).toByte())
                out.add(((v shr 8) and 0xFF).toByte())
            }
        }
        return out.toByteArray()
    }

    private fun pcmOf(vararg parts: Pair<Double, Boolean>): WavUtils.PcmData =
        WavUtils.PcmData(burstPcm(*parts), 16_000, 1)

    @Test
    fun sentenceStartsFollowSpeechOnsets() {
        // 3 句：0.3s 话 + 0.4s 停顿 ×3 → 起点 ≈ 0 / 700 / 1400ms
        val pcm = pcmOf(0.3 to true, 0.4 to false, 0.3 to true, 0.4 to false, 0.3 to true)
        val starts = WavUtils.sentenceStartMs(pcm, 3)!!
        assertEquals(3, starts.size)
        assertTrue("s0=${starts[0]}", starts[0] in -40..40)
        assertTrue("s1=${starts[1]}", starts[1] in 660..740)
        assertTrue("s2=${starts[2]}", starts[2] in 1360..1440)
    }

    @Test
    fun smallCommaGapMergesFirst() {
        // 2 句：句内逗号停 0.1s，句间停 0.5s → 先合掉小间隙，还是 2 段
        val pcm = pcmOf(
            0.3 to true, 0.1 to false, 0.3 to true,
            0.5 to false,
            0.3 to true,
        )
        val starts = WavUtils.sentenceStartMs(pcm, 2)!!
        assertEquals(2, starts.size)
        assertTrue("s0=${starts[0]}", starts[0] in -40..40)
        assertTrue("s1=${starts[1]}", starts[1] in 1180..1260)
    }

    @Test
    fun continuousSpeechFallsBackToNull() {
        // 一口气 1 秒没停顿：1 段对 3 句，对不上 → null（调用方用线性）
        val pcm = pcmOf(1.0 to true)
        assertNull(WavUtils.sentenceStartMs(pcm, 3))
    }

    @Test
    fun pureSilenceIsNull() {
        assertNull(WavUtils.sentenceStartMs(pcmOf(1.0 to false), 2))
        assertNull(WavUtils.sentenceStartMs(pcmOf(0.5 to true), 0))
    }

    private fun assertStartsEqual(pcm: ByteArray, sentenceCount: Int) {
        val file = File(tmp.root, "scan_${sentenceCount}_${pcm.size}.wav")
        WavUtils.writeWav(file, pcm, 16_000)
        val mem = WavUtils.readPcmData(file)?.let { WavUtils.sentenceStartMs(it, sentenceCount) }
        val streamed = WavUtils.scanSentenceStarts(file, sentenceCount)
        if (mem == null) {
            assertNull("流式结果应同样对不上", streamed)
        } else {
            assertNotNull("流式不应丢结果", streamed)
            assertTrue(
                "流式与内存结果必须逐项一致：${mem.toList()} vs ${streamed!!.toList()}",
                mem.contentEquals(streamed),
            )
        }
    }

    @Test
    fun scanMatchesInMemory() {
        // 和 sentenceStartMs 同一批用例：对上/对不上都要一致
        assertStartsEqual(burstPcm(0.3 to true, 0.4 to false, 0.3 to true, 0.4 to false, 0.3 to true), 3)
        assertStartsEqual(
            burstPcm(0.3 to true, 0.1 to false, 0.3 to true, 0.5 to false, 0.3 to true),
            2,
        )
        assertStartsEqual(burstPcm(1.0 to true), 3)
        assertStartsEqual(burstPcm(1.0 to false), 2)
        assertStartsEqual(burstPcm(0.05 to true, 0.05 to false, 0.05 to true), 2)
    }

    @Test
    fun scanHandlesMultiChunkFile() {
        // 60 秒 ≈ 1.9MB PCM：64KB 块要读 30 次，跨块帧必须拼对
        val many = mutableListOf<Pair<Double, Boolean>>()
        repeat(20) { many += (0.5 to true); many += (0.5 to false) }
        val file = File(tmp.root, "long.wav")
        WavUtils.writeWav(file, burstPcm(*many.toTypedArray()), 16_000)
        val mem = WavUtils.readPcmData(file)?.let { WavUtils.sentenceStartMs(it, 20) }
        val streamed = WavUtils.scanSentenceStarts(file, 20)
        assertNotNull(mem)
        assertNotNull(streamed)
        assertTrue(mem!!.contentEquals(streamed!!))
    }

    @Test
    fun scanRejectsBrokenFile() {
        val file = File(tmp.root, "broken.wav")
        file.writeBytes(ByteArray(10))
        assertNull(WavUtils.scanSentenceStarts(file, 2))
    }

    @Test
    fun readPcmDataRejectsNonCanonicalHeader() {
        // fmt 与 data 之间有 LIST 块：audioInfo 认，但合并口径只认 44 字节标准头
        val file = File(tmp.root, "extra.wav")
        val sr = 16_000
        val pcm = ByteArray(sr)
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
        assertNotNull(WavUtils.audioInfo(file))
        assertNull(WavUtils.readPcmData(file))
    }
}
