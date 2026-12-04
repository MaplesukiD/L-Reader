package com.github.maplesukid.lreader.hearbook

import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * PCM(16bit 单声道) -> WAV 文件头写入。
 * MixSynthesizer 回调给的是裸 PCM，包一层头才能被 ExoPlayer 播。
 */
object WavUtils {

    fun writeWav(file: File, pcm: ByteArray, sampleRate: Int, channels: Int = 1) {
        file.parentFile?.mkdirs()
        val sr = if (sampleRate <= 0) 16000 else sampleRate
        // 先写 .tmp 再 rename：进程被杀不会留下半截 wav 被当成有效缓存
        val tmp = File(file.parentFile, file.name + ".tmp")
        try {
            writeTo(tmp, pcm, sr, channels)
            if (!tmp.renameTo(file)) {
                file.delete()
                if (!tmp.renameTo(file)) {
                    tmp.copyTo(file, overwrite = true)
                    tmp.delete()
                }
            }
        } catch (e: Throwable) {
            tmp.delete()
            throw e
        }
    }

    private fun writeTo(file: File, pcm: ByteArray, sr: Int, channels: Int) {
        file.outputStream().use { out ->
            val dataLen = pcm.size
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray())
            header.putInt(36 + dataLen)
            header.put("WAVE".toByteArray())
            header.put("fmt ".toByteArray())
            header.putInt(16)
            header.putShort(1) // PCM
            header.putShort(channels.toShort())
            header.putInt(sr)
            header.putInt(sr * channels * 2)
            header.putShort((channels * 2).toShort())
            header.putShort(16)
            header.put("data".toByteArray())
            header.putInt(dataLen)
            out.write(header.array())
            out.write(pcm)
        }
    }

    /** 整段被替换规则清空 / 引擎返回空音频时，写一小段静音占位，保证组序号不断档 */
    fun writeSilence(file: File, sampleRate: Int, durationMs: Int) {
        val sr = if (sampleRate <= 0) 16000 else sampleRate
        val ms = if (durationMs <= 0) 200 else durationMs
        val bytes = ByteArray(sr * 2 * ms / 1000)
        writeWav(file, bytes, sr)
    }

    /** 有效音频头的解析结果：给时长换算和文件校验共用 */
    data class AudioInfo(
        val dataBytes: Long,
        val sampleRate: Int,
        val channels: Int,
        val bitsPerSample: Int,
    )

    /**
     * 解析 WAV 头，返回有效音频信息；以下情况返回 null（调用方视为文件损坏）：
     * - 文件不存在/太小/读失败
     * - 缺 RIFF/WAVE/data 标记，或 fmt 不是 PCM(1)
     * - 声道数/采样率/位深超出合理范围
     * - data 块超出文件实际长度（被截断）
     * - data 长度为 0
     * fmt 与 data 之间允许有多余 chunk（按块跳过，不假设 44 字节固定头）。
     */
    fun audioInfo(file: File): AudioInfo? {
        if (!file.isFile || file.length() < 44) return null
        try {
            file.inputStream().use { ins ->
                val riff = ByteArray(12)
                if (readFully(ins, riff) != 12) return null
                if (String(riff, 0, 4) != "RIFF" || String(riff, 8, 4) != "WAVE") return null
                var rate = 0
                var channels = 0
                var bits = 0
                var fmtOk = false
                var pos = 12L
                repeat(16) {
                    val h = ByteArray(8)
                    if (readFully(ins, h) != 8) return null
                    val id = String(h, 0, 4)
                    val size = ByteBuffer.wrap(h, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                    if (size < 0 || size > file.length()) return null
                    when (id) {
                        "fmt " -> {
                            if (size < 16) return null
                            val f = ByteArray(16)
                            if (readFully(ins, f) != 16) return null
                            val buf = ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN)
                            val format = buf.short.toInt() and 0xFFFF
                            channels = buf.short.toInt() and 0xFFFF
                            rate = buf.int
                            buf.int // byteRate，不用
                            buf.short // blockAlign，不用
                            bits = buf.short.toInt() and 0xFFFF
                            skipFully(ins, size - 16 + (size and 1L))
                            if (format != 1) return null
                            if (channels !in 1..2) return null
                            if (rate !in 8000..96000) return null
                            if (bits != 8 && bits != 16 && bits != 24 && bits != 32) return null
                            fmtOk = true
                        }
                        "data" -> {
                            if (!fmtOk) return null
                            val dataStart = pos + 8
                            if (size <= 0 || dataStart + size > file.length()) return null
                            return AudioInfo(size, rate, channels, bits)
                        }
                        else -> skipFully(ins, size + (size and 1L))
                    }
                    pos += 8 + size + (size and 1L)
                }
                return null
            }
        } catch (_: Exception) {
            return null
        }
    }

    /** 时长（ms）：用头里声明的 PCM 长度算，不是"文件长度-44"。头非法返回 0 */
    fun durationMsOf(file: File): Int {
        val info = audioInfo(file) ?: return 0
        val bytesPerSec = info.sampleRate.toLong() * info.channels * (info.bitsPerSample / 8)
        if (bytesPerSec <= 0) return 0
        return (info.dataBytes * 1000L / bytesPerSec).toInt()
    }

    /** 无效 wav（含截断/无头）一律 false：调用方删了重合成，别等播到才炸 */
    fun isWavReadable(file: File): Boolean = audioInfo(file) != null

    /** 整章都没实测值时的兜底语速：展示用，会被实测值替换，别拿它做业务判断 */
    const val DEFAULT_MS_PER_CHAR = 300

    /**
     * 补齐缺失时长：>0 的保留（已测量），<=0 的按字数比例估算。
     * 估算率取同章已测量组的"毫秒/字"；整章都没测量就按 [DEFAULT_MS_PER_CHAR]。
     * 只影响展示（高亮/总时长），落盘的还是实测值。
     * 长度对不上就原样返回，宁可不补也不错补。
     */
    fun resolveDurations(chars: List<Int>, durs: List<Int>): List<Int> {
        if (chars.size != durs.size) return durs
        var measuredMs = 0L
        var measuredChars = 0L
        for (i in chars.indices) {
            val d = durs[i]
            val c = chars[i]
            if (d > 0 && c > 0) {
                measuredMs += d
                measuredChars += c
            }
        }
        val rate: Double = if (measuredChars > 0) measuredMs.toDouble() / measuredChars
        else DEFAULT_MS_PER_CHAR.toDouble()
        return List(chars.size) { i ->
            val d = durs[i]
            if (d > 0) d else (chars[i] * rate).toInt().coerceAtLeast(0)
        }
    }

    private fun readFully(ins: InputStream, buf: ByteArray): Int {
        var off = 0
        while (off < buf.size) {
            val n = ins.read(buf, off, buf.size - off)
            if (n < 0) break
            off += n
        }
        return off
    }

    private fun skipFully(ins: InputStream, n: Long) {
        var left = n
        while (left > 0) {
            val skipped = ins.skip(left)
            if (skipped <= 0) {
                // skip 耍赖（返回 0）：读一字节扔掉，保证进度
                if (ins.read() < 0) break
                left--
            } else {
                left -= skipped
            }
        }
    }
}
