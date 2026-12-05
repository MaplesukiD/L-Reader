package com.github.maplesukid.tts.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 系统 TTS 落盘 wav 解析：部分 ROM 会在 fmt 与 data 之间塞多余 chunk，
 * 硬套"data 在 36 字节处"会在最需要兜底时返回 null。
 */
class SystemTtsEngineTest {

    /** 按 chunk 拼一个 wav：fmt 固定 16 字节 PCM16，后面可跟任意多余块，再 data */
    private fun wavBytes(
        sampleRate: Int = 16000,
        channels: Int = 1,
        bits: Int = 16,
        samples: ShortArray = shortArrayOf(0, 1000, -1000, 32767),
        extraChunks: List<Pair<String, ByteArray>> = emptyList(),
        fmtSize: Int = 16,
    ): ByteArray {
        val pcm = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { pcm.putShort(it) }
        val fmtBody = ByteBuffer.allocate(fmtSize).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(1).putShort(channels.toShort()).putInt(sampleRate)
            .putInt(sampleRate * channels * bits / 8).putShort((channels * bits / 8).toShort())
            .putShort(bits.toShort())
        if (fmtSize > 16) repeat(fmtSize - 16) { fmtBody.put(0) }
        val chunks = ArrayList<ByteArray>()
        chunks.add(chunk("fmt ".toByteArray(), fmtBody.array()))
        extraChunks.forEach { (id, body) -> chunks.add(chunk(id.toByteArray(), body)) }
        chunks.add(chunk("data".toByteArray(), pcm.array()))
        val body = chunks.fold(ByteArray(0)) { acc, c -> acc + c }
        val riff = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(4 + body.size).put("WAVE".toByteArray())
        return riff.array() + body
    }

    private fun chunk(id: ByteArray, body: ByteArray): ByteArray {
        val h = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .put(id).putInt(body.size)
        // 奇数长度补齐到偶数（wav 规范），解析侧也要跳过这个 pad
        return if (body.size % 2 == 1) h.array() + body + byteArrayOf(0)
        else h.array() + body
    }

    private fun tmpWav(bytes: ByteArray): File {
        val f = File.createTempFile("sys-${System.nanoTime()}", ".wav")
        f.deleteOnExit()
        f.writeBytes(bytes)
        return f
    }

    @Test
    fun standardHeaderParses() {
        val pcm = SystemTtsEngine.readMonoFloat(tmpWav(wavBytes()))!!
        assertEquals(4, pcm.size)
        assertEquals(0f, pcm[0], 1e-6f)
        assertEquals(1000 / 32768f, pcm[1], 1e-6f)
        assertEquals(-1000 / 32768f, pcm[2], 1e-6f)
        assertTrue(pcm[3] > 0.999f && pcm[3] <= 1f)
    }

    @Test
    fun stereoDownmixesToMono() {
        // L=1000, R=3000 → (1000+3000)/2/32768
        val bytes = wavBytes(
            channels = 2,
            samples = shortArrayOf(1000, 3000, -1000, -3000),
        )
        val pcm = SystemTtsEngine.readMonoFloat(tmpWav(bytes))!!
        assertEquals(2, pcm.size)
        assertEquals(2000 / 32768f, pcm[0], 1e-6f)
        assertEquals(-2000 / 32768f, pcm[1], 1e-6f)
    }

    @Test
    fun extraChunkBetweenFmtAndDataParses() {
        // 某些 ROM 在 fmt 后塞 JUNK/LIST：老代码认 36 字节处是 data，直接 null
        val bytes = wavBytes(
            extraChunks = listOf(
                "JUNK" to ByteArray(12) { it.toByte() },
                "LIST" to "INFOISFT".toByteArray(),
            ),
        )
        val pcm = SystemTtsEngine.readMonoFloat(tmpWav(bytes))!!
        assertEquals(4, pcm.size)
        assertEquals(1000 / 32768f, pcm[1], 1e-6f)
    }

    @Test
    fun oddSizedChunkWithPadParses() {
        val bytes = wavBytes(extraChunks = listOf("cue " to byteArrayOf(1, 2, 3)))
        val pcm = SystemTtsEngine.readMonoFloat(tmpWav(bytes))!!
        assertEquals(4, pcm.size)
    }

    @Test
    fun missingDataReturnsNull() {
        val full = wavBytes()
        // 把 data 标识改掉，模拟只有头没有数据块
        val broken = full.copyOf()
        val idx = String(broken).indexOf("data")
        broken[idx] = 'd'.code.toByte()
        broken[idx + 1] = 'a'.code.toByte()
        broken[idx + 2] = 't'.code.toByte()
        broken[idx + 3] = 'x'.code.toByte()
        assertNull(SystemTtsEngine.readMonoFloat(tmpWav(broken)))
    }

    @Test
    fun truncatedFileReturnsNull() {
        val full = wavBytes()
        assertNull(SystemTtsEngine.readMonoFloat(tmpWav(full.copyOfRange(0, 30))))
    }

    @Test
    fun eightBitReturnsNull() {
        // 8bit 无符号 PCM：本解析器只认 16bit
        val bytes = wavBytes(bits = 8)
        assertNull(SystemTtsEngine.readMonoFloat(tmpWav(bytes)))
    }

    @Test
    fun nonRiffReturnsNull() {
        val bytes = wavBytes()
        bytes[0] = 'R'.code.toByte()
        bytes[1] = 'I'.code.toByte()
        bytes[2] = 'F'.code.toByte()
        bytes[3] = 'X'.code.toByte()
        assertNull(SystemTtsEngine.readMonoFloat(tmpWav(bytes)))
    }
}
