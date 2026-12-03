package com.github.maplesukid.lreader.hearbook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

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
        assertEquals(1000, WavUtils.durationMsOf(file, sampleRate))
    }

    @Test
    fun writeSilenceWritesRequestedDuration() {
        val file = File(tmp.root, "silence.wav")
        WavUtils.writeSilence(file, 16_000, 250)
        assertTrue(file.length() > 44)
        assertEquals(250, WavUtils.durationMsOf(file, 16_000))
    }

    @Test
    fun durationOfBrokenFileIsZero() {
        val file = File(tmp.root, "broken.wav")
        file.writeBytes(ByteArray(10))
        assertEquals(0, WavUtils.durationMsOf(file, 16_000))
    }

    @Test
    fun emptyPcmStillWritesValidFile() {
        val file = File(tmp.root, "empty.wav")
        WavUtils.writeWav(file, ByteArray(0), 16_000)
        assertTrue(file.length() >= 44)
        assertEquals(0, WavUtils.durationMsOf(file, 16_000))
    }
}
