package com.github.maplesukid.lreader.hearbook.audio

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
        // 临时名带时间戳：同章的多个合成/导出可能并发写同一组，共用固定名会互相踩
        val tmp = File(file.parentFile, file.name + "." + System.nanoTime() + ".tmp")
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

    /** 读出的 PCM 数据：只认 44 字节标准头 + PCM16（合成器只写这种） */
    data class PcmData(
        val bytes: ByteArray,
        val sampleRate: Int,
        val channels: Int,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is PcmData) return false
            return bytes.contentEquals(other.bytes) &&
                sampleRate == other.sampleRate && channels == other.channels
        }

        override fun hashCode(): Int {
            var r = bytes.contentHashCode()
            r = 31 * r + sampleRate
            r = 31 * r + channels
            return r
        }
    }

    /**
     * 读一整个组文件的 PCM：头必须合法且是 44 字节标准头（data 紧跟 fmt），
     * 否则返回 null（调用方视为不可合并，保持分组播放）。
     * 组文件都是 [writeWav] 写的，天然满足；外来/损坏文件直接拒掉。
     */
    fun readPcmData(file: File): PcmData? {
        val info = audioInfo(file) ?: return null
        if (info.bitsPerSample != 16) return null
        if (info.channels !in 1..2) return null
        // 组文件就几 MB：64MB 上限防 pathological 大文件一次吃光内存
        if (info.dataBytes <= 0 || info.dataBytes > 64L * 1024 * 1024) return null
        try {
            file.inputStream().use { ins ->
                val head = ByteArray(44)
                if (readFully(ins, head) != 44) return null
                if (String(head, 0, 4) != "RIFF" || String(head, 8, 4) != "WAVE") return null
                if (String(head, 36, 4) != "data") return null
                val declared = ByteBuffer.wrap(head, 40, 4).order(ByteOrder.LITTLE_ENDIAN).int
                    .toLong() and 0xFFFFFFFFL
                if (declared != info.dataBytes) return null
                val pcm = ByteArray(info.dataBytes.toInt())
                if (readFully(ins, pcm) != pcm.size) return null
                return PcmData(pcm, info.sampleRate, info.channels)
            }
        } catch (_: Exception) {
            return null
        }
    }

    /**
     * 整章合并：把同桶的组 wav 按顺序拼成一个文件（PCM 首尾直连，无缝）。
     * 要求全部文件有效且采样率/声道一致，否则返回 0 且不动目标文件
     * （调用方继续用分组播放，下次打开再试）。
     * 流式写：不一次性吃掉整章内存；先写 .tmp 再 rename，和 [writeWav] 同一安全级别。
     * @return 合并后时长 ms，失败返回 0
     */
    fun concatWavs(files: List<File>, out: File): Int {
        if (files.isEmpty()) return 0
        out.parentFile?.mkdirs()
        val tmp = File(out.parentFile, out.name + ".tmp")
        try {
            var total = 0L
            // 第一遍只读头：格式有一个对不上就直接拒掉，不碰目标文件
            val infos = files.map { audioInfo(it) ?: return 0 }
            if (infos.any { it.bitsPerSample != 16 || it.channels !in 1..2 || it.dataBytes <= 0 }) return 0
            val rate = infos[0].sampleRate
            val channels = infos[0].channels
            if (infos.any { it.sampleRate != rate || it.channels != channels }) return 0
            // 第二遍流式拼 data（data 紧跟 44 字节头的才认，和 readPcmData 同一口径）
            java.io.RandomAccessFile(tmp, "rw").use { raf ->
                raf.setLength(0)
                raf.write(canonicalHeader(rate, channels, 0))
                for (f in files) {
                    f.inputStream().use { ins ->
                        val head = ByteArray(44)
                        if (readFully(ins, head) != 44) return 0
                        if (String(head, 0, 4) != "RIFF" || String(head, 36, 4) != "data") return 0
                        val buf = ByteArray(64 * 1024)
                        var left = (ByteBuffer.wrap(head, 40, 4).order(ByteOrder.LITTLE_ENDIAN).int
                            .toLong() and 0xFFFFFFFFL)
                        while (left > 0) {
                            val n = ins.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                            if (n < 0) return 0
                            raf.write(buf, 0, n)
                            left -= n
                        }
                        total += ByteBuffer.wrap(head, 40, 4).order(ByteOrder.LITTLE_ENDIAN).int
                            .toLong() and 0xFFFFFFFFL
                    }
                }
                if (total <= 0 || total > Int.MAX_VALUE) return 0
                raf.seek(0)
                raf.write(canonicalHeader(rate, channels, total.toInt()))
            }
            if (!tmp.renameTo(out)) {
                out.delete()
                if (!tmp.renameTo(out)) {
                    tmp.copyTo(out, overwrite = true)
                    tmp.delete()
                }
            }
            return durationMsOf(out)
        } catch (_: Exception) {
            tmp.delete()
            return 0
        } finally {
            tmp.delete()
        }
    }

    /**
     * 句边界采样：按音量包络找"说话段"，一句一段。
     * 线性插值（pos*字数/时长）假设语速均匀，标点停顿处会被拖偏；
     * 合成音频里句与句之间一般有停顿，直接从波形里量起点更准。
     *
     * 只认 16bit PCM（[readPcmData] 口径）：20ms 一帧，平均绝对幅度做能量；
     * 阈值 = max(固定底噪, 峰值*8%)；成段最短 80ms，小于 150ms 的间隙先并掉。
     * 段数比句子多就从最小的间隙开始合并（逗号停顿短、句号停顿长）；
     * 段数不够（两句连读没停顿）直接返回 null，调用方回退线性插值。
     * @return 每句起始毫秒（长度 = sentenceCount），对不上返回 null
     */
    fun sentenceStartMs(pcm: PcmData, sentenceCount: Int): IntArray? {
        if (sentenceCount <= 0 || pcm.bytes.isEmpty()) return null
        if (pcm.channels !in 1..2 || pcm.sampleRate !in 8000..96000) return null
        val frameBytes = (pcm.sampleRate / 50) * pcm.channels * 2
        if (frameBytes <= 0) return null
        val frames = pcm.bytes.size / frameBytes
        if (frames < sentenceCount) return null
        val energy = DoubleArray(frames)
        for (f in 0 until frames) {
            energy[f] = frameEnergy(pcm.bytes, f * frameBytes, frameBytes)
        }
        return startsFromEnergy(energy, sentenceCount)
    }

    /**
     * 流式句边界采样：和 [sentenceStartMs] 同一算法同一阈值，
     * 但只按 20ms 块读盘，内存 O(帧数) 而不是 O(整文件)。
     * 组文件几十 MB 时也不再整块进内存；开章重算只剩 DoubleArray 开销。
     * @return 每句起始毫秒（长度 = sentenceCount），对不上/文件非法返回 null
     */
    fun scanSentenceStarts(file: File, sentenceCount: Int): IntArray? {
        if (sentenceCount <= 0) return null
        val info = audioInfo(file) ?: return null
        if (info.bitsPerSample != 16 || info.channels !in 1..2) return null
        if (info.dataBytes <= 0 || info.dataBytes > 64L * 1024 * 1024) return null
        val frameBytes = (info.sampleRate / 50) * info.channels * 2
        if (frameBytes <= 0) return null
        val frames = (info.dataBytes / frameBytes).toInt()
        if (frames < sentenceCount) return null
        try {
            file.inputStream().use { ins ->
                // 只要 44 字节标准头：和 readPcmData 同一口径，保证块划分和内存版一致
                val head = ByteArray(44)
                if (readFully(ins, head) != 44) return null
                if (String(head, 0, 4) != "RIFF" || String(head, 8, 4) != "WAVE") return null
                if (String(head, 36, 4) != "data") return null
                val declared = ByteBuffer.wrap(head, 40, 4).order(ByteOrder.LITTLE_ENDIAN).int
                    .toLong() and 0xFFFFFFFFL
                if (declared != info.dataBytes) return null
                val energy = DoubleArray(frames)
                val buf = ByteArray(64 * 1024)
                var f = 0
                var carry = ByteArray(0)
                while (f < frames) {
                    val n = ins.read(buf)
                    if (n <= 0) break
                    var chunk = if (carry.isNotEmpty()) carry + buf.copyOfRange(0, n) else buf.copyOfRange(0, n)
                    carry = ByteArray(0)
                    var off = 0
                    // 整帧消费；尾巴不够一帧的留到下一块
                    while (f < frames && off + frameBytes <= chunk.size) {
                        energy[f] = frameEnergy(chunk, off, frameBytes)
                        off += frameBytes
                        f++
                    }
                    if (off < chunk.size) carry = chunk.copyOfRange(off, chunk.size)
                }
                if (f < frames) return null
                return startsFromEnergy(energy, sentenceCount)
            }
        } catch (_: Exception) {
            return null
        }
    }

    /** 一帧的平均绝对幅度（能量）：流式版和内存版共用，保证结果一致 */
    private fun frameEnergy(bytes: ByteArray, base: Int, frameBytes: Int): Double {
        var sum = 0L
        var i = 0
        while (i < frameBytes) {
            val lo = bytes[base + i].toInt() and 0xFF
            val hi = bytes[base + i + 1].toInt()
            val s = (hi shl 8) or lo
            sum += if (s >= 0) s else -s
            i += 2
        }
        return sum.toDouble() / (frameBytes / 2)
    }

    /**
     * 能量包络 → 每句起点：成段（≥80ms）、小间隙先并（<150ms）、
     * 段比句多就从最小间隙合到数对上；对不上返回 null。
     */
    private fun startsFromEnergy(energy: DoubleArray, sentenceCount: Int): IntArray? {
        if (sentenceCount <= 0 || energy.isEmpty()) return null
        var peak = 0.0
        for (e in energy) if (e > peak) peak = e
        if (peak <= 0) return null
        val thr = maxOf(300.0, peak * 0.08)
        // 成段：连续超阈值的帧；太碎的（<80ms）当毛刺丢掉
        data class Blob(var start: Int, var end: Int) // 帧区间 [start, end)
        val minLen = 4 // 80ms
        val blobs = ArrayList<Blob>()
        val frames = energy.size
        var run = -1
        for (f in 0 until frames) {
            if (energy[f] >= thr) {
                if (run < 0) run = f
            } else if (run >= 0) {
                if (f - run >= minLen) blobs.add(Blob(run, f))
                run = -1
            }
        }
        if (run >= 0 && frames - run >= minLen) blobs.add(Blob(run, frames))
        // 段间小间隙（<150ms）先并掉：一般是 burst 内的抖动，不是分句停顿
        var i = 0
        while (i + 1 < blobs.size) {
            if (blobs[i + 1].start - blobs[i].end < 8) {
                blobs[i].end = blobs[i + 1].end
                blobs.removeAt(i + 1)
            } else i++
        }
        if (blobs.isEmpty()) return null
        // 段比句多：从最小的间隙开始合（逗号停顿 < 句号停顿），直到数对上
        while (blobs.size > sentenceCount) {
            var best = 0
            var bestGap = Int.MAX_VALUE
            for (k in 0 until blobs.size - 1) {
                val gap = blobs[k + 1].start - blobs[k].end
                if (gap < bestGap) {
                    bestGap = gap
                    best = k
                }
            }
            blobs[best].end = blobs[best + 1].end
            blobs.removeAt(best + 1)
        }
        if (blobs.size != sentenceCount) return null
        // 帧号 → 毫秒：20ms 一帧
        return IntArray(sentenceCount) { k -> blobs[k].start * 20 }
    }

    private fun canonicalHeader(sampleRate: Int, channels: Int, dataLen: Int): ByteArray {
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray())
        header.putInt(36 + dataLen)
        header.put("WAVE".toByteArray())
        header.put("fmt ".toByteArray())
        header.putInt(16)
        header.putShort(1) // PCM
        header.putShort(channels.toShort())
        header.putInt(sampleRate)
        header.putInt(sampleRate * channels * 2)
        header.putShort((channels * 2).toShort())
        header.putShort(16)
        header.put("data".toByteArray())
        header.putInt(dataLen)
        return header.array()
    }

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
