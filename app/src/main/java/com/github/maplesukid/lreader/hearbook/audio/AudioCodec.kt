package com.github.maplesukid.lreader.hearbook.audio

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/**
 * 音频编解码与规格检查：
 * - 将 TTS 合成的 16-bit PCM 压缩为 AAC/M4A（96kbps 透明语音频响，无低码率沙哑感）；
 * - 统一校验与读取时长，兼容 `.m4a` 新缓存与历史 `.wav` 文件；
 * - 对浮点 PCM 做软限幅峰值归一化，消除峰值超 1.0 时的削波底噪。
 */
object AudioCodec {

    private const val BITRATE = 96_000
    private const val TIMEOUT_US = 10_000L

    /**
     * FloatArray 列表转 16-bit 小端单声道 PCM；
     * 若峰值超过 0.94f 则按全局比例柔和衰减至 0.92f，避免硬截断削波产生刺耳杂音。
     */
    fun pcm16Normalized(chunks: List<FloatArray>, totalSamples: Int): ByteArray {
        var peak = 0f
        for (chunk in chunks) {
            for (f in chunk) {
                val a = kotlin.math.abs(f)
                if (a > peak) peak = a
            }
        }
        val gain = if (peak > 0.94f) 0.92f / peak else 1f
        val out = ByteArray(totalSamples * 2)
        var k = 0
        for (chunk in chunks) {
            for (f in chunk) {
                val v = ((f * gain).coerceIn(-1f, 1f) * 32767f).toInt()
                out[k++] = (v and 0xFF).toByte()
                out[k++] = ((v shr 8) and 0xFF).toByte()
            }
        }
        return out
    }

    /**
     * 将 16-bit 单声道 PCM 编码写为 M4A（AAC-LC）。
     * 先写入 `.tmp` 再原子重命名；临时名带时间戳——同章前后台合成/导出可能并发跑同一组，
     * 共用固定 `.tmp` 会交错写坏。
     * 设备/单测环境不支持 MediaCodec、超时或取消时返回 false 由调用方降级写 WAV。
     */
    fun encodeM4a(
        pcm: ByteArray,
        sampleRate: Int,
        outFile: File,
        isCancelled: () -> Boolean = { false },
    ): Boolean {
        if (pcm.isEmpty()) return false
        val sr = if (sampleRate <= 0) 22050 else sampleRate
        val expectedAudioMs = ((pcm.size / 2L) * 1_000L / sr).coerceAtLeast(1_000L)
        val deadlineNs = System.nanoTime() + maxOf(15_000L, expectedAudioMs * 3L) * 1_000_000L
        outFile.parentFile?.mkdirs()
        val tmp = File(outFile.parentFile, "${outFile.name}.${System.nanoTime()}.tmp")
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sr, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
            }
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            muxer = MediaMuxer(tmp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var trackIndex = -1
            var offset = 0
            var inputDone = false
            var outputDone = false
            val bytesPerSample = 2L
            val info = MediaCodec.BufferInfo()

            while (!outputDone) {
                if (isCancelled() || Thread.currentThread().isInterrupted || System.nanoTime() > deadlineNs) {
                    throw IllegalStateException("encodeM4a aborted or timed out")
                }
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (inIdx >= 0) {
                        val buf: ByteBuffer? = codec.getInputBuffer(inIdx)
                        if (buf != null) {
                            buf.clear()
                            if (offset >= pcm.size) {
                                codec.queueInputBuffer(
                                    inIdx,
                                    0,
                                    0,
                                    (offset / bytesPerSample) * 1_000_000L / sr,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                                )
                                inputDone = true
                            } else {
                                val chunk = minOf(buf.remaining(), pcm.size - offset)
                                buf.put(pcm, offset, chunk)
                                val ptsUs = (offset / bytesPerSample) * 1_000_000L / sr
                                codec.queueInputBuffer(inIdx, 0, chunk, ptsUs, 0)
                                offset += chunk
                            }
                        }
                    }
                }

                while (true) {
                    val outIdx = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> break
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (!muxerStarted) {
                                trackIndex = muxer.addTrack(codec.outputFormat)
                                muxer.start()
                                muxerStarted = true
                            }
                        }
                        outIdx >= 0 -> {
                            val outBuf = codec.getOutputBuffer(outIdx)
                            if (outBuf != null && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0 && muxerStarted) {
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                muxer.writeSampleData(trackIndex, outBuf, info)
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                outputDone = true
                                break
                            }
                        }
                    }
                }
            }

            if (muxerStarted) muxer.stop()
            muxer.release()
            muxer = null
            codec.stop()
            codec.release()
            codec = null

            if (!tmp.isFile || tmp.length() < 64) {
                runCatching { tmp.delete() }
                return false
            }
            if (!tmp.renameTo(outFile)) {
                outFile.delete()
                if (!tmp.renameTo(outFile)) {
                    tmp.copyTo(outFile, overwrite = true)
                    tmp.delete()
                }
            }
            return outFile.isFile && outFile.length() > 64
        } catch (_: Throwable) {
            runCatching { if (muxerStarted) muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { tmp.delete() }
            return false
        }
    }

    fun isReadable(file: File): Boolean {
        if (!file.isFile || file.length() <= 64) return false
        return if (file.extension.equals("wav", ignoreCase = true)) {
            WavUtils.isWavReadable(file)
        } else {
            // M4A 文件通过前几字节 ftyp box 快速判定（原子落盘后再重命名，出现即完整）
            runCatching {
                val head = ByteArray(12)
                val n = file.inputStream().use { it.read(head) }
                n >= 8 && head[4] == 'f'.code.toByte() && head[5] == 't'.code.toByte() &&
                    head[6] == 'y'.code.toByte() && head[7] == 'p'.code.toByte()
            }.getOrDefault(false)
        }
    }

    fun durationMsOf(file: File): Int {
        if (!file.isFile) return 0
        if (file.extension.equals("wav", ignoreCase = true)) {
            return WavUtils.durationMsOf(file)
        }
        return runCatching {
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(file.absolutePath)
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toIntOrNull() ?: 0
            } finally {
                mmr.release()
            }
        }.getOrDefault(0)
    }

    /**
     * 将同编码参数的多个 M4A(AAC) 分段无缝拼接为单个 `.m4a` 文件（免重新解码重编码）。
     */
    fun concatM4a(files: List<File>, outFile: File): Boolean {
        if (files.isEmpty()) return false
        outFile.parentFile?.mkdirs()
        val tmp = File(outFile.parentFile, "${outFile.name}.${System.nanoTime()}.tmp")
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            muxer = MediaMuxer(tmp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var muxTrack = -1
            var offsetUs = 0L
            val buf = ByteBuffer.allocateDirect(64 * 1024)
            val info = MediaCodec.BufferInfo()

            for (file in files) {
                val extractor = MediaExtractor()
                try {
                    extractor.setDataSource(file.absolutePath)
                    var trackIdx = -1
                    var fmt: MediaFormat? = null
                    for (i in 0 until extractor.trackCount) {
                        val f = extractor.getTrackFormat(i)
                        val mime = f.getString(MediaFormat.KEY_MIME)
                        if (mime?.startsWith("audio/") == true) {
                            trackIdx = i
                            fmt = f
                            break
                        }
                    }
                    if (trackIdx < 0 || fmt == null) continue
                    extractor.selectTrack(trackIdx)
                    if (!muxerStarted) {
                        muxTrack = muxer.addTrack(fmt)
                        muxer.start()
                        muxerStarted = true
                    }
                    val sr = if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
                    } else 24_000
                    val fallbackFrameUs = 1024L * 1_000_000L / sr
                    var fileMaxPtsUs = 0L
                    while (true) {
                        buf.clear()
                        val sampleSize = extractor.readSampleData(buf, 0)
                        if (sampleSize < 0) break
                        val flags = extractor.sampleFlags
                        val samplePtsUs = extractor.sampleTime.coerceAtLeast(0L)
                        // MediaExtractor 与 MediaCodec 的标志位数值含义不同，按位翻译后再交给 muxer
                        val codecFlags =
                            (if (flags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_SYNC_FRAME else 0) or
                                (if (flags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME != 0) MediaCodec.BUFFER_FLAG_PARTIAL_FRAME else 0)
                        if (sampleSize > 0) {
                            buf.position(0)
                            buf.limit(sampleSize)
                            info.set(0, sampleSize, offsetUs + samplePtsUs, codecFlags)
                            muxer.writeSampleData(muxTrack, buf, info)
                            if (samplePtsUs > fileMaxPtsUs) fileMaxPtsUs = samplePtsUs
                        }
                        extractor.advance()
                    }
                    val metaDurUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) {
                        fmt.getLong(MediaFormat.KEY_DURATION)
                    } else 0L
                    offsetUs += maxOf(metaDurUs, fileMaxPtsUs + fallbackFrameUs)
                } finally {
                    extractor.release()
                }
            }
            if (!muxerStarted) {
                runCatching { muxer.release() }
                runCatching { tmp.delete() }
                return false
            }
            muxer.stop()
            muxer.release()
            muxer = null
            if (!tmp.isFile || tmp.length() < 64) {
                runCatching { tmp.delete() }
                return false
            }
            if (!tmp.renameTo(outFile)) {
                outFile.delete()
                if (!tmp.renameTo(outFile)) {
                    tmp.copyTo(outFile, overwrite = true)
                    tmp.delete()
                }
            }
            return outFile.isFile && outFile.length() > 64
        } catch (_: Throwable) {
            runCatching { if (muxerStarted) muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { tmp.delete() }
            return false
        }
    }
}
