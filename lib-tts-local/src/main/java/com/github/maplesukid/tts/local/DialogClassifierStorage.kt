package com.github.maplesukid.tts.local

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * 端侧离线角色识别模型包（ner / gender / speaker / vocab）的存储与按需下载器。
 * 托管于用户公开 ModelScope 仓库：MaplesukiD/lreader-role-models
 */
object DialogClassifierStorage {

    const val MODEL_REPO = "MaplesukiD/lreader-role-models"
    private const val DIR_NAME = "dialog_gender_onnx"

    const val NER_FILE = "ner.int8.onnx"
    const val NER_BYTES = 10_619_731L
    const val NER_SHA256 = "d8219e54958b3ac98357247dbfe2ac87b5b73cc35b921805fba9c65cad89aeb7"

    const val GENDER_FILE = "gender.int8.onnx"
    const val GENDER_BYTES = 10_694_881L
    const val GENDER_SHA256 = "362e2ee6c417d248c57f9509b4f88d9cd1ee8cd675b2e38eb14926f31e8c3e37"

    const val SPEAKER_FILE = "speaker.int8.onnx"
    const val SPEAKER_BYTES = 10_626_603L
    const val SPEAKER_SHA256 = "aca3159a323bbd45230ba4323837583d37d4332edf70f59d9efc46f0ac8755d6"

    const val VOCAB_FILE = "vocab.txt"
    const val VOCAB_BYTES = 109_540L
    const val VOCAB_SHA256 = "45bbac6b341c319adc98a532532882e91a9cefc0329aa57bac9ae761c27b291c"

    const val TOTAL_PACK_BYTES = NER_BYTES + GENDER_BYTES + SPEAKER_BYTES + VOCAB_BYTES

    private const val MS_BASE = "https://modelscope.cn/models/$MODEL_REPO/resolve/master"

    data class ModelFileSpec(
        val name: String,
        val bytes: Long,
        val sha256: String,
    )

    val PACK_FILES: List<ModelFileSpec> = listOf(
        ModelFileSpec(VOCAB_FILE, VOCAB_BYTES, VOCAB_SHA256),
        ModelFileSpec(NER_FILE, NER_BYTES, NER_SHA256),
        ModelFileSpec(GENDER_FILE, GENDER_BYTES, GENDER_SHA256),
        ModelFileSpec(SPEAKER_FILE, SPEAKER_BYTES, SPEAKER_SHA256),
    )

    fun modelDir(context: Context): File =
        File(File(context.filesDir, "tts_models"), DIR_NAME)

    fun nerFile(context: Context): File = File(modelDir(context), NER_FILE)

    fun genderFile(context: Context): File = File(modelDir(context), GENDER_FILE)

    fun speakerFile(context: Context): File = File(modelDir(context), SPEAKER_FILE)

    fun vocabFile(context: Context): File = File(modelDir(context), VOCAB_FILE)

    /** 计算文件小写 SHA-256（供下载完整性校验与单测复用） */
    fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** 校验文件字节长度与 SHA-256 是否严格匹配 */
    fun verifyFile(file: File, expectedBytes: Long, expectedSha256: String): Boolean {
        if (!file.isFile || file.length() != expectedBytes) return false
        return runCatching {
            sha256Hex(file).equals(expectedSha256, ignoreCase = true)
        }.getOrDefault(false)
    }

    /** 仅当整套 4 个发布文件均存在且字节大小精确匹配时返回 true（下载期已完成 SHA-256 严格校验） */
    fun isReady(context: Context): Boolean {
        val dir = modelDir(context)
        return PACK_FILES.all { spec ->
            val f = File(dir, spec.name)
            f.isFile && f.length() == spec.bytes
        }
    }

    fun delete(context: Context) {
        runCatching { modelDir(context).deleteRecursively() }
    }

    private fun downloadSingleFile(
        dir: File,
        spec: ModelFileSpec,
        onBytesDelta: (Long) -> Unit,
    ) {
        val target = File(dir, spec.name)
        val part = File(dir, "${spec.name}.part")
        val conn = (URL("$MS_BASE/${spec.name}").openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
        }
        try {
            val code = conn.responseCode
            require(code in 200..299) { "下载 ${spec.name} 失败：HTTP $code" }
            var reported = 0L
            conn.inputStream.use { input ->
                FileOutputStream(part).use { out ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        reported += n
                        onBytesDelta(n.toLong())
                    }
                }
            }
            if (part.length() != spec.bytes) {
                part.delete()
                error("校验 ${spec.name} 失败：大小不符（实际 ${part.length()}，预期 ${spec.bytes}）")
            }
            val actualSha = sha256Hex(part)
            if (!actualSha.equals(spec.sha256, ignoreCase = true)) {
                part.delete()
                error("校验 ${spec.name} 失败：SHA-256 不匹配")
            }
            if (target.exists()) target.delete()
            require(part.renameTo(target)) { "保存 ${spec.name} 失败" }
        } catch (t: Throwable) {
            runCatching { part.delete() }
            throw t
        } finally {
            conn.disconnect()
        }
    }

    /** 整包下载并严格校验 4 个正式模型文件，完成后自动清理目录内遗留的旧文件 */
    suspend fun download(
        context: Context,
        onProgress: (Float) -> Unit = {},
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = modelDir(context).apply { mkdirs() }
            val keepNames = PACK_FILES.map { it.name }.toSet()
            var doneBytes = 0L
            PACK_FILES.forEach { spec ->
                val existing = File(dir, spec.name)
                if (verifyFile(existing, spec.bytes, spec.sha256)) {
                    doneBytes += spec.bytes
                    onProgress((doneBytes.toFloat() / TOTAL_PACK_BYTES.toFloat()).coerceIn(0f, 1f))
                } else {
                    downloadSingleFile(dir, spec) { delta ->
                        doneBytes += delta
                        onProgress((doneBytes.toFloat() / TOTAL_PACK_BYTES.toFloat()).coerceIn(0f, 1f))
                    }
                }
            }
            // 清理同目录遗留的旧模型文件或残余 .part
            dir.listFiles()?.forEach { f ->
                if (f.name !in keepNames) runCatching { f.delete() }
            }
            onProgress(1f)
        }
    }
}
