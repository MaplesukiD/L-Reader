package com.github.maplesukid.lreader.hearbook.data

import org.mozilla.universalchardet.UniversalDetector
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * 文本文件编码自动探测。
 * 中文 txt 绝大多数是 UTF-8 / GBK / UTF-16 三种，兜底 GB18030 至少不会把 GBK 判成乱码。
 */
internal object CharsetDetector {

    fun detect(src: File): DetectedEncoding {
        val want = minOf(src.length(), 32768L).toInt()
        if (want <= 0) return DetectedEncoding(Charsets.UTF_8, "空文件", true)
        val head = ByteArray(want)
        var read = 0
        src.inputStream().use { ins ->
            while (read < want) {
                val n = ins.read(head, read, want - read)
                if (n <= 0) break
                read += n
            }
        }
        val n = read
        if (n <= 0) return DetectedEncoding(Charsets.UTF_8, "空文件", true)
        if (n >= 3 && head[0] == 0xEF.toByte() && head[1] == 0xBB.toByte() && head[2] == 0xBF.toByte()) {
            return DetectedEncoding(Charsets.UTF_8, "UTF-8（BOM）", true)
        }
        if (n >= 4 && head[0] == 0xFF.toByte() && head[1] == 0xFE.toByte() &&
            head[2] == 0x00.toByte() && head[3] == 0x00.toByte()
        ) {
            return DetectedEncoding(Charset.forName("UTF-32LE"), "UTF-32LE（BOM）", true)
        }
        if (n >= 4 && head[0] == 0x00.toByte() && head[1] == 0x00.toByte() &&
            head[2] == 0xFE.toByte() && head[3] == 0xFF.toByte()
        ) {
            return DetectedEncoding(Charset.forName("UTF-32BE"), "UTF-32BE（BOM）", true)
        }
        if (n >= 2 && head[0] == 0xFE.toByte() && head[1] == 0xFF.toByte()) {
            return DetectedEncoding(Charsets.UTF_16BE, "UTF-16BE（BOM）", true)
        }
        if (n >= 2 && head[0] == 0xFF.toByte() && head[1] == 0xFE.toByte()) {
            return DetectedEncoding(Charsets.UTF_16LE, "UTF-16LE（BOM）", true)
        }
        // juniversalchardet：样本越大越准，32KB 够了
        runCatching {
            val detector = UniversalDetector(null)
            detector.handleData(head, 0, n)
            detector.dataEnd()
            when (detector.detectedCharset) {
                "UTF-8" -> return DetectedEncoding(Charsets.UTF_8, "UTF-8", true)
                "GB18030" -> return DetectedEncoding(Charset.forName("GB18030"), "GB18030", true)
                "GBK", "GB2312" -> return DetectedEncoding(Charset.forName("GBK"), "GBK", true)
                "BIG5", "Big5" -> return DetectedEncoding(Charset.forName("Big5"), "Big5", true)
                "UTF-16LE" -> return DetectedEncoding(Charsets.UTF_16LE, "UTF-16LE", true)
                "UTF-16BE" -> return DetectedEncoding(Charsets.UTF_16BE, "UTF-16BE", true)
                // WINDOWS-1252/ISO-8859 之类：要么是纯英文（UTF-8 也能读），
                // 要么是探测器没认出来的 GBK，继续往下用启发式判断
                else -> Unit
            }
        }
        // 无 BOM 的 UTF-16：中文区字符高位全是 0，看 0 字节扎堆在哪一侧
        detectUtf16NoBom(head, n)?.let { return it }
        // 严格 UTF-8 采样：是就是，不是就 GBK（中文 txt 里 GBK 占大头）
        if (isValidUtf8(head.copyOf(n))) {
            return DetectedEncoding(Charsets.UTF_8, "UTF-8（启发式）", false)
        }
        return DetectedEncoding(Charset.forName("GB18030"), "GB18030（兜底）", false)
    }

    /**
     * 无 BOM 的 UTF-16：看前 4KB 里 0 字节的分布。
     * 中文字符低位有值、高位为 0：LE 是奇数位全 0，BE 是偶数位全 0。
     */
    private fun detectUtf16NoBom(head: ByteArray, n: Int): DetectedEncoding? {
        if (n < 4 || n % 2 != 0) return null
        val m = minOf(n, 4096) / 2 * 2
        if (m < 4) return null
        var oddZero = 0
        var evenZero = 0
        val pairs = m / 2
        for (i in 0 until pairs) {
            if (head[i * 2] == 0.toByte()) evenZero++
            if (head[i * 2 + 1] == 0.toByte()) oddZero++
        }
        val oddRatio = oddZero.toDouble() / pairs
        val evenRatio = evenZero.toDouble() / pairs
        return when {
            oddRatio > 0.3 && evenRatio < 0.05 ->
                DetectedEncoding(Charsets.UTF_16LE, "UTF-16LE（无 BOM 推测）", false)
            evenRatio > 0.3 && oddRatio < 0.05 ->
                DetectedEncoding(Charsets.UTF_16BE, "UTF-16BE（无 BOM 推测）", false)
            else -> null
        }
    }

    private fun isValidUtf8(bytes: ByteArray): Boolean {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        // 采样末尾可能截断多字节字符：最多回退 3 字节再试
        for (cut in 0..minOf(3, bytes.size)) {
            try {
                decoder.reset()
                decoder.decode(ByteBuffer.wrap(bytes, 0, bytes.size - cut))
                return true
            } catch (_: Exception) {
            }
        }
        return false
    }
}
