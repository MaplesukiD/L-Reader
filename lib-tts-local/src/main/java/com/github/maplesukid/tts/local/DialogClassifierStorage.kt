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
 * 端侧对白性别分类小模型（ONNX）的独立存储与按需下载器。
 * 托管于用户公开 ModelScope 仓库：MaplesukiD/lreader-dialog-gender-onnx
 */
object DialogClassifierStorage {

    const val MODEL_REPO = "MaplesukiD/lreader-dialog-gender-onnx"
    private const val DIR_NAME = "dialog_gender_onnx"
    const val ONNX_FILE = "stage1_span.int8.onnx"
    const val STAGE1_V2_FILE = "stage1_span_v2.int8.onnx"
    const val STAGE1_V2_BYTES = 10_626_603L
    const val STAGE1_V2_SHA256 = "125f168e726515b8a298b0da2773ae2de58f5b6bc6cf9fc3c8ad5008bebe6642"
    const val M1_NER_FILE = "m1_ner.int8.onnx"
    const val M1_NER_BYTES = 10_619_211L
    const val M1_NER_SHA256 = "6edacf1ce598f89f33499c095c3c5993a8f63dd14a1d778d6702a19743495b70"
    private const val LEGACY_ONNX_FILE = "dialog_gender_int8.onnx"
    const val VOCAB_FILE = "vocab.txt"
    const val VOCAB_BYTES = 109_540L
    const val VOCAB_SHA256 = "45bbac6b341c319adc98a532532882e91a9cefc0329aa57bac9ae761c27b291c"

    private const val MS_BASE = "https://modelscope.cn/models/$MODEL_REPO/resolve/master"

    fun modelDir(context: Context): File =
        File(File(context.filesDir, "tts_models"), DIR_NAME)

    fun onnxFile(context: Context): File = File(modelDir(context), ONNX_FILE)

    fun stage1V2File(context: Context): File = File(modelDir(context), STAGE1_V2_FILE)

    fun m1NerFile(context: Context): File = File(modelDir(context), M1_NER_FILE)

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

    /** 仅当 Stage 1.0 ONNX 模型与词表均完整就绪时返回 true，未下载时自动走规则策略 */
    fun isReady(context: Context): Boolean {
        val onnx = onnxFile(context)
        val vocab = vocabFile(context)
        return onnx.isFile && onnx.length() > 100_000L && vocab.isFile && vocab.length() > 1_000L
    }

    /** Stage 1 v2 灰度版是否就绪（快速文件存在性与大小校验，下载期已做 SHA-256 严格校验） */
    fun isStage1V2Ready(context: Context): Boolean {
        val onnx = stage1V2File(context)
        val vocab = vocabFile(context)
        return onnx.isFile && onnx.length() == STAGE1_V2_BYTES && vocab.isFile && vocab.length() > 1_000L
    }

    /** M1 角色发现模型（6L BIO NER）是否就绪（快速文件存在性与大小校验，下载期已做 SHA-256 严格校验） */
    fun isM1NerReady(context: Context): Boolean {
        val onnx = m1NerFile(context)
        val vocab = vocabFile(context)
        return onnx.isFile && onnx.length() == M1_NER_BYTES && vocab.isFile && vocab.length() > 1_000L
    }

    fun delete(context: Context) {
        runCatching { modelDir(context).deleteRecursively() }
    }

    /** 仅删除标准版对白模型，不影响实验版与角色名增强模型 */
    fun deleteStage1V1(context: Context) {
        deleteOnlyFile(onnxFile(context))
    }

    fun deleteStage1V2(context: Context) {
        deleteOnlyFile(stage1V2File(context))
    }

    fun deleteM1Ner(context: Context) {
        deleteOnlyFile(m1NerFile(context))
    }

    /** 在指定模型目录下物理隔离删除单一模型文件（绝不误删同目录其他模型与词表） */
    fun deleteOnlyFile(target: File): Boolean = runCatching {
        !target.exists() || target.delete()
    }.getOrDefault(false)

    private fun downloadSingleFile(
        dir: File,
        name: String,
        expectedBytes: Long?,
        expectedSha256: String?,
        onFileProgress: (Float) -> Unit,
    ) {
        val target = File(dir, name)
        val part = File(dir, "$name.part")
        val conn = (URL("$MS_BASE/$name").openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
        }
        try {
            val code = conn.responseCode
            require(code in 200..299) { "下载 $name 失败：HTTP $code" }
            val total = conn.contentLengthLong.coerceAtLeast(1L)
            var readBytes = 0L
            conn.inputStream.use { input ->
                FileOutputStream(part).use { out ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        readBytes += n
                        onFileProgress((readBytes.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
            if (expectedBytes != null) {
                if (part.length() != expectedBytes) {
                    part.delete()
                    error("校验 $name 失败：大小不符（实际 ${part.length()}，预期 $expectedBytes）")
                }
            }
            if (expectedSha256 != null) {
                val actualSha = sha256Hex(part)
                if (!actualSha.equals(expectedSha256, ignoreCase = true)) {
                    part.delete()
                    error("校验 $name 失败：SHA-256 不匹配")
                }
            }
            if (target.exists()) target.delete()
            require(part.renameTo(target)) { "保存 $name 失败" }
        } finally {
            conn.disconnect()
        }
    }

    suspend fun download(
        context: Context,
        onProgress: (Float) -> Unit = {},
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = modelDir(context).apply { mkdirs() }
            runCatching { File(dir, LEGACY_ONNX_FILE).delete() }
            val files = listOf(
                Triple(VOCAB_FILE, VOCAB_BYTES, VOCAB_SHA256),
                Triple(ONNX_FILE, null, null),
            )
            files.forEachIndexed { idx, (name, bytes, sha) ->
                downloadSingleFile(dir, name, bytes, sha) { f ->
                    onProgress(((idx + f) / files.size).coerceIn(0f, 1f))
                }
            }
            onProgress(1f)
        }
    }

    /** 按需下载 M1 角色发现模型（若缺少 vocab.txt 会一并补齐并校验 SHA-256） */
    suspend fun downloadM1Ner(
        context: Context,
        onProgress: (Float) -> Unit = {},
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = modelDir(context).apply { mkdirs() }
            val files = buildList {
                if (!vocabFile(context).isFile || vocabFile(context).length() != VOCAB_BYTES) {
                    add(Triple(VOCAB_FILE, VOCAB_BYTES, VOCAB_SHA256))
                }
                add(Triple(M1_NER_FILE, M1_NER_BYTES, M1_NER_SHA256))
            }
            files.forEachIndexed { idx, (name, bytes, sha) ->
                downloadSingleFile(dir, name, bytes, sha) { f ->
                    onProgress(((idx + f) / files.size).coerceIn(0f, 1f))
                }
            }
            onProgress(1f)
        }
    }

    /** 按需下载 Stage 1 v2 灰度模型（若缺少 vocab.txt 会一并补齐并校验 SHA-256） */
    suspend fun downloadStage1V2(
        context: Context,
        onProgress: (Float) -> Unit = {},
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = modelDir(context).apply { mkdirs() }
            val files = buildList {
                if (!vocabFile(context).isFile || vocabFile(context).length() != VOCAB_BYTES) {
                    add(Triple(VOCAB_FILE, VOCAB_BYTES, VOCAB_SHA256))
                }
                add(Triple(STAGE1_V2_FILE, STAGE1_V2_BYTES, STAGE1_V2_SHA256))
            }
            files.forEachIndexed { idx, (name, bytes, sha) ->
                downloadSingleFile(dir, name, bytes, sha) { f ->
                    onProgress(((idx + f) / files.size).coerceIn(0f, 1f))
                }
            }
            onProgress(1f)
        }
    }
}
