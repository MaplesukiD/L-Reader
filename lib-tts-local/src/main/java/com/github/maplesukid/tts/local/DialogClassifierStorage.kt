package com.github.maplesukid.tts.local

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * 端侧对白性别分类小模型（ONNX）的独立存储与按需下载器。
 * 托管于用户公开 ModelScope 仓库：MaplesukiD/lreader-dialog-gender-onnx
 */
object DialogClassifierStorage {

    const val MODEL_REPO = "MaplesukiD/lreader-dialog-gender-onnx"
    private const val DIR_NAME = "dialog_gender_onnx"
    const val ONNX_FILE = "stage1_span.int8.onnx"
    private const val LEGACY_ONNX_FILE = "dialog_gender_int8.onnx"
    const val VOCAB_FILE = "vocab.txt"

    private const val MS_BASE = "https://modelscope.cn/models/$MODEL_REPO/resolve/master"

    fun modelDir(context: Context): File =
        File(File(context.filesDir, "tts_models"), DIR_NAME)

    fun onnxFile(context: Context): File = File(modelDir(context), ONNX_FILE)

    fun vocabFile(context: Context): File = File(modelDir(context), VOCAB_FILE)

    /** 仅当 ONNX 模型与词表均完整就绪时返回 true，未下载时自动走规则策略 */
    fun isReady(context: Context): Boolean {
        val onnx = onnxFile(context)
        val vocab = vocabFile(context)
        return onnx.isFile && onnx.length() > 100_000L && vocab.isFile && vocab.length() > 1_000L
    }

    fun delete(context: Context) {
        runCatching { modelDir(context).deleteRecursively() }
    }

    suspend fun download(
        context: Context,
        onProgress: (Float) -> Unit = {},
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = modelDir(context).apply { mkdirs() }
            runCatching { File(dir, LEGACY_ONNX_FILE).delete() }
            val files = listOf(VOCAB_FILE, ONNX_FILE)
            files.forEachIndexed { idx, name ->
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
                                val fileFrac = (readBytes.toFloat() / total).coerceIn(0f, 1f)
                                onProgress(((idx + fileFrac) / files.size).coerceIn(0f, 1f))
                            }
                        }
                    }
                    if (target.exists()) target.delete()
                    require(part.renameTo(target)) { "保存 $name 失败" }
                } finally {
                    conn.disconnect()
                }
            }
            onProgress(1f)
        }
    }
}
