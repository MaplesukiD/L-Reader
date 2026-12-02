package com.github.maplesukid.lreader.hearbook

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * PCM(16bit mono) -> WAV 文件头写入。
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

    /** 时长估算：16bit 单声道 */
    fun durationMsOf(file: File, sampleRate: Int): Int {
        val sr = if (sampleRate <= 0) 16000 else sampleRate
        val dataLen = (file.length() - 44L).coerceAtLeast(0L)
        return (dataLen * 1000L / (sr * 2L)).toInt()
    }
}
