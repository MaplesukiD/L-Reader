package com.github.maplesukid.lreader.hearbook.data

import com.github.maplesukid.tts.local.TtsModels
import java.io.File

/**
 * 听书磁盘目录与音频分桶存储管理。
 *
 * 磁盘布局（保持兼容已生成音频）：
 *   hearbook/{bookId}/cover.jpg          用户自定义封面
 *   hearbook/{bookId}/a{i}/{bucket}/{g}.m4a(.wav)  第 i 章第 g 组音频
 *   hearbook/{bookId}/a{i}/{bucket}/{g}.starts     句起点采样
 */
internal class HearBookAudioStorage(private val filesDir: File) {

    fun root(): File = File(filesDir, "hearbook").apply { mkdirs() }

    fun bookDir(bookId: String): File = File(root(), bookId)

    /** 自定义封面（用户从相册选的） */
    fun coverFile(bookId: String): File = File(bookDir(bookId), "cover.jpg")

    fun audioDir(bookId: String, chapter: Int): File = File(bookDir(bookId), "a$chapter")

    /**
     * 签名分桶目录：同一章按签名分桶存放，多音色/多引擎共存，互不覆盖。
     * 例：a12/MpKokoro_v1_v0d1_g120_400_p4_s24000_b1/ 。
     */
    fun bucketDir(bookId: String, chapter: Int, bucket: String): File =
        File(audioDir(bookId, chapter), bucket)

    /** 组音频文件布局：优先 `.m4a`（AAC 压缩，约原 WAV 的 1/10 体积） */
    fun groupFile(bookId: String, chapter: Int, group: Int, bucket: String): File =
        File(bucketDir(bookId, chapter, bucket), "$group.m4a")

    /** 兼容读取：若磁盘已有新 `.m4a` 则优先用之，否则回退读取历史 `.wav` */
    fun resolvedGroupFile(bookId: String, chapter: Int, group: Int, bucket: String): File {
        val dir = bucketDir(bookId, chapter, bucket)
        val m4a = File(dir, "$group.m4a")
        if (m4a.isFile) return m4a
        val wav = File(dir, "$group.wav")
        if (wav.isFile) return wav
        return m4a
    }

    /** 句起点采样文件：每组一个，和组音频同桶 */
    fun sentenceStartsFile(bookId: String, chapter: Int, group: Int, bucket: String): File =
        File(bucketDir(bookId, chapter, bucket), "$group.starts")

    /** 读某组合成时量到的句起点；没有/损坏返回 null（调用方回退扫描或按字数插值） */
    fun readSentenceStarts(bookId: String, chapter: Int, group: Int, bucket: String): IntArray? {
        val f = sentenceStartsFile(bookId, chapter, group, bucket)
        if (!f.isFile) return null
        return runCatching {
            val text = f.readText().trim()
            if (text.isEmpty()) null else text.split(' ').map { it.toInt() }.toIntArray()
        }.getOrNull()
    }

    /** 合成完一组立刻落盘；写失败只影响高亮精度，不影响播放 */
    fun writeSentenceStarts(bookId: String, chapter: Int, group: Int, bucket: String, starts: IntArray) {
        if (starts.isEmpty()) return
        val f = sentenceStartsFile(bookId, chapter, group, bucket)
        val tmp = File(f.parentFile, "${f.name}.${System.nanoTime()}.tmp")
        runCatching {
            f.parentFile?.mkdirs()
            tmp.writeText(starts.joinToString(" "))
            if (!tmp.renameTo(f)) {
                f.delete()
                tmp.renameTo(f)
            }
        }.onFailure { runCatching { tmp.delete() } }
    }

    /** 该章各桶里真实存在的组音频文件（含 `.m4a` 与历史 `.wav`，不含整章合并文件） */
    fun bucketAudioFiles(bookId: String, chapter: Int): List<File> {
        val root = audioDir(bookId, chapter)
        if (!root.isDirectory) return emptyList()
        val out = ArrayList<File>()
        root.listFiles()?.forEach { bucket ->
            if (!bucket.isDirectory || !bucket.name.startsWith("Mp")) return@forEach
            bucket.listFiles()?.forEach { f ->
                val ext = f.extension.lowercase()
                if (f.isFile && (ext == "m4a" || ext == "wav") && f.nameWithoutExtension.toIntOrNull() != null) {
                    out.add(f)
                }
            }
        }
        return out.sortedBy { it.nameWithoutExtension.toIntOrNull() ?: 0 }
    }

    /** 该章最近用过的桶（按目录修改时间）；导出/管理页用它定位"当前"音色 */
    fun newestBucket(bookId: String, chapter: Int): String? {
        val root = audioDir(bookId, chapter)
        if (!root.isDirectory) return null
        return root.listFiles()
            ?.filter { it.isDirectory && it.name.startsWith("Mp") }
            ?.maxByOrNull { it.lastModified() }
            ?.name
    }

    fun deleteTree(f: File) {
        if (!f.exists()) return
        if (!f.deleteRecursively()) HearBookLog.warn("文件", "删除失败：${f.absolutePath}")
    }

    /** 递归统计（含各签名桶）；章节不多，stat 开销可忽略 */
    fun dirBytes(dir: File): Long {
        var total = 0L
        dir.listFiles()?.forEach {
            total += if (it.isDirectory) dirBytes(it) else it.length()
        }
        return total
    }

    /** 所有书音频占用的总字节数（设置页显示用）：按磁盘实际占用统计 */
    fun totalAudioBytes(): Long {
        var sum = 0L
        for (book in root().listFiles().orEmpty()) {
            for (d in book.listFiles().orEmpty()) {
                if (!d.isDirectory || !d.name.startsWith("a")) continue
                sum += dirBytes(d)
            }
        }
        return sum
    }

    fun clearAllAudioDirs() {
        for (book in root().listFiles().orEmpty()) {
            for (d in book.listFiles().orEmpty()) {
                if (d.name.startsWith("a")) deleteTree(d)
            }
        }
    }

    fun modelBucketPrefixes(modelId: String): List<String> {
        val norm = TtsModels.normalizeId(modelId)
        val ids = when (norm) {
            TtsModels.FEMALE_YOUNG -> listOf(
                TtsModels.FEMALE_YOUNG,
                "melo", "xiaoya_female", "matcha_female", "kokoro_female", "kokoro_v1_1", "kokoro"
            )
            TtsModels.MALE_YOUNG -> listOf(
                TtsModels.MALE_YOUNG,
                "wnj_male", "kokoro_male"
            )
            else -> listOf(norm)
        }
        return ids.map { "Mp${it}_" }
    }

    fun isModelBucket(bucketName: String, prefixes: List<String>): Boolean =
        prefixes.any { bucketName.startsWith(it) }

    /** 统计某个音色（modelId）在所有书下已生成的章节音频总字节数 */
    fun modelAudioBytes(modelId: String): Long {
        val norm = TtsModels.normalizeId(modelId)
        if (norm == TtsModels.SYSTEM) return 0L
        val prefixes = modelBucketPrefixes(norm)
        var sum = 0L
        for (book in root().listFiles().orEmpty()) {
            for (d in book.listFiles().orEmpty()) {
                if (!d.isDirectory || !d.name.startsWith("a")) continue
                for (bucket in d.listFiles().orEmpty()) {
                    if (bucket.isDirectory && isModelBucket(bucket.name, prefixes)) {
                        sum += dirBytes(bucket)
                    }
                }
            }
        }
        return sum
    }
}
