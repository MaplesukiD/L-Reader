package com.github.maplesukid.tts.local

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicLong

/**
 * 离线语音包私有存储与镜像下载管理（方案 A）：
 * - 模型全部存放在应用私有目录 `filesDir/tts/<modelId>/`，不污染手机外部存储；
 * - 统一视为软件缓存：删除与清理缓存时明确说明，支持单包删除与全清；
 * - 下载默认走国内镜像（`hf-mirror.com`），支持按文件 HTTP Range 断点续传，失败自动重连。
 */
object TtsModelStorage {

    private const val DIR_ROOT = "tts"
    private const val READY_MARKER = ".ready"

    const val MIRROR_HF = "https://hf-mirror.com"
    const val MIRROR_OFFICIAL = "https://huggingface.co"

    data class ModelFile(
        val relPath: String,
        val repo: String,
        val remotePath: String,
        val minBytes: Long,
    )

    data class DownloadProgress(
        val modelId: String,
        val downloading: Boolean,
        val downloadedBytes: Long = 0L,
        val totalBytes: Long = 0L,
        val currentFile: String = "",
        val error: String? = null,
    ) {
        val fraction: Float
            get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
    }

    private val _progress = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
    val progress: StateFlow<Map<String, DownloadProgress>> = _progress.asStateFlow()

    /** 清单更新计数，UI 可收集它或手动触发刷新 */
    private val _generation = MutableStateFlow(0)
    val generation: StateFlow<Int> = _generation.asStateFlow()

    private fun rootDir(context: Context): File =
        File(context.applicationContext.filesDir, DIR_ROOT)

    fun modelDir(context: Context, modelId: String): File =
        File(rootDir(context), TtsModels.normalizeId(modelId))

    fun isModelReady(context: Context, modelId: String): Boolean {
        val norm = TtsModels.normalizeId(modelId)
        if (norm == TtsModels.SYSTEM) return true
        val dir = modelDir(context, norm)
        if (!File(dir, READY_MARKER).isFile) return false
        return coreFiles(norm).all { spec ->
            val f = File(dir, spec.relPath)
            f.isFile && f.length() >= spec.minBytes
        }
    }

    fun modelBytes(context: Context, modelId: String): Long {
        val norm = TtsModels.normalizeId(modelId)
        if (norm == TtsModels.SYSTEM) return 0L
        return dirSize(modelDir(context, norm))
    }

    fun totalModelsBytes(context: Context): Long = dirSize(rootDir(context))

    fun deleteModel(context: Context, modelId: String) {
        val norm = TtsModels.normalizeId(modelId)
        if (norm == TtsModels.SYSTEM) return
        runCatching { modelDir(context, norm).deleteRecursively() }
        _progress.value = _progress.value - norm
        _generation.value += 1
    }

    fun deleteAllModels(context: Context) {
        runCatching { rootDir(context).deleteRecursively() }
        _progress.value = emptyMap()
        _generation.value += 1
    }

    private fun dirSize(f: File): Long {
        if (!f.exists()) return 0L
        if (f.isFile) return f.length()
        var sum = 0L
        f.listFiles()?.forEach { sum += dirSize(it) }
        return sum
    }

    private fun coreFiles(modelId: String): List<ModelFile> = when (TtsModels.normalizeId(modelId)) {
        TtsModels.FEMALE_YOUNG -> listOf(
            ModelFile("model-steps-3.onnx", "csukuangfj/matcha-icefall-zh-baker", "model-steps-3.onnx", 70_000_000L),
            ModelFile("vocos-22khz-univ.onnx", "k2-fsa/sherpa-onnx-models", "vocoder-models/vocos-22khz-univ.onnx", 50_000_000L),
            ModelFile("lexicon.txt", "csukuangfj/matcha-icefall-zh-baker", "lexicon.txt", 1_000_000L),
            ModelFile("tokens.txt", "csukuangfj/matcha-icefall-zh-baker", "tokens.txt", 10_000L),
            ModelFile("date.fst", "csukuangfj/matcha-icefall-zh-baker", "date.fst", 40_000L),
            ModelFile("number.fst", "csukuangfj/matcha-icefall-zh-baker", "number.fst", 40_000L),
            ModelFile("phone.fst", "csukuangfj/matcha-icefall-zh-baker", "phone.fst", 40_000L),
        )
        TtsModels.MALE_YOUNG -> listOf(
            ModelFile("vits-zh-hf-fanchen-wnj.onnx", "csukuangfj/vits-zh-hf-fanchen-wnj", "vits-zh-hf-fanchen-wnj.onnx", 110_000_000L),
            ModelFile("lexicon.txt", "csukuangfj/vits-zh-hf-fanchen-wnj", "lexicon.txt", 2_000_000L),
            ModelFile("tokens.txt", "csukuangfj/vits-zh-hf-fanchen-wnj", "tokens.txt", 200L),
            ModelFile("date.fst", "csukuangfj/vits-zh-hf-fanchen-wnj", "date.fst", 40_000L),
            ModelFile("number.fst", "csukuangfj/vits-zh-hf-fanchen-wnj", "number.fst", 40_000L),
            ModelFile("phone.fst", "csukuangfj/vits-zh-hf-fanchen-wnj", "phone.fst", 40_000L),
            ModelFile("new_heteronym.fst", "csukuangfj/vits-zh-hf-fanchen-wnj", "new_heteronym.fst", 10_000L),
        )
        TtsModels.MULTI_ROLE -> listOf(
            ModelFile("model.int8.onnx", "csukuangfj/kokoro-int8-multi-lang-v1_1", "model.int8.onnx", 100_000_000L),
            ModelFile("voices.bin", "csukuangfj/kokoro-int8-multi-lang-v1_1", "voices.bin", 50_000_000L),
            ModelFile("tokens.txt", "csukuangfj/kokoro-int8-multi-lang-v1_1", "tokens.txt", 500L),
            ModelFile("lexicon-zh.txt", "csukuangfj/kokoro-int8-multi-lang-v1_1", "lexicon-zh.txt", 1_500_000L),
            ModelFile("lexicon-us-en.txt", "csukuangfj/kokoro-int8-multi-lang-v1_1", "lexicon-us-en.txt", 4_000_000L),
            ModelFile("date-zh.fst", "csukuangfj/kokoro-int8-multi-lang-v1_1", "date-zh.fst", 40_000L),
            ModelFile("number-zh.fst", "csukuangfj/kokoro-int8-multi-lang-v1_1", "number-zh.fst", 40_000L),
            ModelFile("phone-zh.fst", "csukuangfj/kokoro-int8-multi-lang-v1_1", "phone-zh.fst", 40_000L),
        )
        else -> emptyList()
    }

    /**
     * 从镜像下载离线语音包到应用私有目录，支持 HTTP Range 断点续传。
     * 主镜像失败时自动切换备选镜像重试。
     */
    suspend fun downloadModel(
        context: Context,
        modelId: String,
        mirrorBase: String = MIRROR_HF,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val norm = TtsModels.normalizeId(modelId)
        if (norm == TtsModels.SYSTEM) return@withContext Result.success(Unit)
        val dir = modelDir(context, norm).apply { mkdirs() }
        val marker = File(dir, READY_MARKER)
        runCatching { marker.delete() }

        fun emit(p: DownloadProgress) {
            _progress.value = _progress.value + (norm to p)
        }

        try {
            emit(DownloadProgress(norm, true, 0L, 0L, "获取文件清单…"))
            val files = coreFiles(norm).toMutableList()
            if (norm == TtsModels.MULTI_ROLE) {
                val espeakFiles = fetchEspeakTree(mirrorBase, "csukuangfj/kokoro-int8-multi-lang-v1_1")
                files.addAll(espeakFiles)
            }
            val expectedTotal = files.sumOf { it.minBytes.coerceAtLeast(1024L) }
            val completedBytes = AtomicLong(0L)
            // 先统计已经存在并达标的文件，实现跳过与续传进度对齐
            val pending = files.filter { spec ->
                val target = File(dir, spec.relPath)
                if (target.isFile && target.length() >= spec.minBytes) {
                    completedBytes.addAndGet(target.length())
                    false
                } else {
                    true
                }
            }

            val sem = Semaphore(if (norm == TtsModels.MULTI_ROLE) 4 else 2)
            coroutineScope {
                pending.map { spec ->
                    async {
                        sem.withPermit {
                            downloadOneWithRetry(
                                spec = spec,
                                dest = File(dir, spec.relPath),
                                mirrorBase = mirrorBase,
                                onDelta = { delta ->
                                    val now = completedBytes.addAndGet(delta)
                                    emit(
                                        DownloadProgress(
                                            modelId = norm,
                                            downloading = true,
                                            downloadedBytes = now,
                                            totalBytes = maxOf(expectedTotal, now),
                                            currentFile = spec.relPath,
                                        )
                                    )
                                },
                            )
                        }
                    }
                }.awaitAll()
            }

            marker.writeText("ok:${System.currentTimeMillis()}")
            _progress.value = _progress.value - norm
            _generation.value += 1
            Result.success(Unit)
        } catch (e: CancellationException) {
            emit(DownloadProgress(norm, false, error = "已取消下载"))
            throw e
        } catch (e: Throwable) {
            emit(DownloadProgress(norm, false, error = e.message ?: "下载失败，请检查网络或切换镜像"))
            Result.failure(e)
        }
    }

    private fun fetchEspeakTree(mirrorBase: String, repo: String): List<ModelFile> {
        val bases = listOf(mirrorBase, MIRROR_HF, MIRROR_OFFICIAL).distinct()
        for (base in bases) {
            val out = runCatching {
                val conn = (URL("${base.trimEnd('/')}/api/models/$repo/tree/main?recursive=true").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 20_000
                    instanceFollowRedirects = true
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                val arr = JSONArray(body)
                val list = ArrayList<ModelFile>(400)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    if (obj.optString("type") != "file") continue
                    val p = obj.optString("path")
                    val sz = obj.optLong("size", 1L)
                    if (p.startsWith("espeak-ng-data/") && sz > 0) {
                        list.add(ModelFile(p, repo, p, 1L))
                    }
                }
                list
            }.getOrNull()
            if (!out.isNullOrEmpty()) return out
        }
        error("无法获取 espeak-ng-data 文件列表，请稍后重试")
    }

    private fun downloadOneWithRetry(
        spec: ModelFile,
        dest: File,
        mirrorBase: String,
        onDelta: (Long) -> Unit,
    ) {
        dest.parentFile?.mkdirs()
        val bases = listOf(mirrorBase, MIRROR_HF, MIRROR_OFFICIAL).distinct()
        var lastErr: Throwable? = null
        for (base in bases) {
            repeat(2) {
                try {
                    val url = "${base.trimEnd('/')}/${spec.repo}/resolve/main/${spec.remotePath}"
                    downloadResumable(url, dest, spec.minBytes, onDelta)
                    return
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    lastErr = e
                }
            }
        }
        throw lastErr ?: IllegalStateException("下载 ${spec.relPath} 失败")
    }

    private fun downloadResumable(
        urlStr: String,
        dest: File,
        minBytes: Long,
        onDelta: (Long) -> Unit,
    ) {
        val part = File(dest.parentFile, "${dest.name}.part")
        var existing = if (part.isFile) part.length() else 0L
        var conn = openFollowRedirects(urlStr, existing)
        try {
            val code = conn.responseCode
            val append = code == HttpURLConnection.HTTP_PARTIAL && existing > 0L
            if (!append) {
                existing = 0L
                if (code !in 200..299) {
                    error("HTTP $code: $urlStr")
                }
            }
            val buf = ByteArray(64 * 1024)
            var sinceEmit = 0L
            conn.inputStream.use { ins ->
                FileOutputStream(part, append).use { out ->
                    while (true) {
                        val n = ins.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        sinceEmit += n
                        if (sinceEmit >= 128 * 1024) {
                            onDelta(sinceEmit)
                            sinceEmit = 0L
                        }
                    }
                    if (sinceEmit > 0L) onDelta(sinceEmit)
                }
            }
        } finally {
            conn.disconnect()
        }
        if (part.length() < minBytes) {
            runCatching { part.delete() }
            error("文件校验不完整：${dest.name} (${part.length()} B)")
        }
        if (dest.exists()) dest.delete()
        if (!part.renameTo(dest)) {
            part.copyTo(dest, overwrite = true)
            part.delete()
        }
    }

    private fun openFollowRedirects(urlStr: String, rangeFrom: Long): HttpURLConnection {
        var curUrl = urlStr
        repeat(6) {
            val conn = (URL(curUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "L-Reader/1.0")
                if (rangeFrom > 0L) setRequestProperty("Range", "bytes=$rangeFrom-")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location") ?: return conn
                conn.disconnect()
                curUrl = URL(URL(curUrl), loc).toString()
            } else {
                return conn
            }
        }
        error("重定向次数过多：$urlStr")
    }
}
