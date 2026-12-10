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
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicLong

/**
 * 离线语音包私有存储与国内镜像下载管理（方案 A）：
 * - 模型全部存放在应用私有目录 `filesDir/tts/<packId>/`，不污染手机外部存储；
 * - 女青全文 / 男青全文 / 多角色自动共用一份高清 Kokoro v1.1 权重，下载一次即全部就绪；
 * - 主镜像优先走阿里云 ModelScope (`modelscope.cn`) 直连加速，备选官方/HF 镜像，支持 HTTP Range 断点续传；
 * - 总大小按各文件精确字节计算，修复进度卡在 100% 假满的问题。
 */
object TtsModelStorage {

    private const val DIR_ROOT = "tts"
    private const val READY_MARKER = ".ready"

    const val MIRROR_MODELSCOPE = "https://modelscope.cn"
    const val MIRROR_HF = "https://hf-mirror.com"
    const val MIRROR_OFFICIAL = "https://huggingface.co"

    private const val MS_REPO = "gomodels/sherpa"
    private const val MS_SUBDIR = "kokoro-int8-multi-lang-v1_1"
    private const val HF_REPO = "csukuangfj/kokoro-int8-multi-lang-v1_1"

    data class ModelFile(
        val relPath: String,
        val minBytes: Long,
        val expectedBytes: Long = minBytes,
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
            get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 0.999f) else 0f
    }

    private val _progress = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
    val progress: StateFlow<Map<String, DownloadProgress>> = _progress.asStateFlow()

    /** 清单更新计数，UI 可收集它或手动触发刷新 */
    private val _generation = MutableStateFlow(0)
    val generation: StateFlow<Int> = _generation.asStateFlow()

    fun progressFor(map: Map<String, DownloadProgress>, modelId: String): DownloadProgress? =
        map[TtsModels.sharedPackId(modelId)]

    private fun rootDir(context: Context): File =
        File(context.applicationContext.filesDir, DIR_ROOT)

    fun modelDir(context: Context, modelId: String): File =
        File(rootDir(context), TtsModels.sharedPackId(modelId))

    fun isModelReady(context: Context, modelId: String): Boolean {
        val pack = TtsModels.sharedPackId(modelId)
        if (pack == TtsModels.SYSTEM) return true
        val dir = modelDir(context, pack)
        if (!File(dir, READY_MARKER).isFile) return false
        val espeakDir = File(dir, "espeak-ng-data")
        if (!espeakDir.isDirectory || (espeakDir.list()?.size ?: 0) < 50) return false
        val dictDir = File(dir, "dict")
        if (!File(dictDir, "jieba.dict.utf8").isFile ||
            !File(dictDir, "hmm_model.utf8").isFile ||
            !File(dictDir, "pos_dict/prob_emit.utf8").isFile
        ) return false
        return coreFiles().all { spec ->
            val f = File(dir, spec.relPath)
            f.isFile && f.length() >= spec.minBytes
        }
    }

    /** 仅缺中文分词 dict/ 词典等补丁文件（老包升级时可一键增量补齐） */
    fun hasCoreWeightsOnly(context: Context, modelId: String): Boolean {
        val pack = TtsModels.sharedPackId(modelId)
        if (pack == TtsModels.SYSTEM) return false
        val dir = modelDir(context, pack)
        return File(dir, "model.int8.onnx").let { it.isFile && it.length() >= 100_000_000L } &&
            File(dir, "voices.bin").let { it.isFile && it.length() >= 50_000_000L }
    }

    fun modelBytes(context: Context, modelId: String): Long {
        val pack = TtsModels.sharedPackId(modelId)
        if (pack == TtsModels.SYSTEM) return 0L
        return dirSize(modelDir(context, pack))
    }

    fun totalModelsBytes(context: Context): Long = dirSize(rootDir(context))

    fun deleteModel(context: Context, modelId: String) {
        val pack = TtsModels.sharedPackId(modelId)
        if (pack == TtsModels.SYSTEM) return
        runCatching { modelDir(context, pack).deleteRecursively() }
        // 一并清理旧版独立模型目录，释放冗余空间
        runCatching { File(rootDir(context), "baker_female").deleteRecursively() }
        runCatching { File(rootDir(context), "wnj_male").deleteRecursively() }
        _progress.value = _progress.value - pack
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

    private fun coreFiles(): List<ModelFile> = listOf(
        ModelFile("model.int8.onnx", 100_000_000L, 114_299_010L),
        ModelFile("voices.bin", 50_000_000L, 53_790_720L),
        ModelFile("tokens.txt", 500L, 1_111L),
        ModelFile("lexicon-zh.txt", 1_500_000L, 2_119_465L),
        ModelFile("lexicon-us-en.txt", 4_000_000L, 5_956_885L),
        ModelFile("date-zh.fst", 40_000L, 59_154L),
        ModelFile("number-zh.fst", 40_000L, 64_482L),
        ModelFile("phone-zh.fst", 40_000L, 88_630L),
    )

    /**
     * 从国内镜像下载高清语音包到应用私有目录，支持 HTTP Range 断点续传。
     */
    suspend fun downloadModel(
        context: Context,
        modelId: String,
        mirrorBase: String = MIRROR_MODELSCOPE,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val pack = TtsModels.sharedPackId(modelId)
        if (pack == TtsModels.SYSTEM) return@withContext Result.success(Unit)
        val dir = modelDir(context, pack).apply { mkdirs() }
        val marker = File(dir, READY_MARKER)
        runCatching { marker.delete() }

        // 顺手移除不再使用的老目录
        runCatching { File(rootDir(context), "baker_female").deleteRecursively() }
        runCatching { File(rootDir(context), "wnj_male").deleteRecursively() }

        fun emit(p: DownloadProgress) {
            _progress.value = _progress.value + (pack to p)
        }

        try {
            emit(DownloadProgress(pack, true, 0L, 209_000_000L, "获取文件清单…"))
            val files = coreFiles().toMutableList()
            val treeFiles = fetchExtraTree(mirrorBase)
            files.addAll(treeFiles)

            // 使用每个文件真实字节数相加作为精确总大小，绝不会提前到 100%
            val expectedTotal = files.sumOf { it.expectedBytes.coerceAtLeast(1L) }
            val completedBytes = AtomicLong(0L)
            val pending = files.filter { spec ->
                val target = File(dir, spec.relPath)
                if (target.isFile && target.length() >= spec.minBytes) {
                    completedBytes.addAndGet(target.length())
                    false
                } else {
                    val part = File(dir, "${spec.relPath}.part")
                    if (part.isFile && part.length() > 0L) {
                        completedBytes.addAndGet(part.length())
                    }
                    true
                }
            }

            emit(
                DownloadProgress(
                    modelId = pack,
                    downloading = true,
                    downloadedBytes = completedBytes.get(),
                    totalBytes = expectedTotal,
                    currentFile = if (pending.isEmpty()) "校验完整性…" else "准备下载 (${pending.size} 个文件)…",
                )
            )

            // 8 并发加速 espeak-ng-data 355 个小文件拉取
            val sem = Semaphore(8)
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
                                            modelId = pack,
                                            downloading = true,
                                            downloadedBytes = now.coerceAtMost(expectedTotal),
                                            totalBytes = expectedTotal,
                                            currentFile = spec.relPath.substringAfterLast('/'),
                                        )
                                    )
                                },
                            )
                        }
                    }
                }.awaitAll()
            }

            marker.writeText("ok:${System.currentTimeMillis()}")
            _progress.value = _progress.value - pack
            _generation.value += 1
            Result.success(Unit)
        } catch (e: CancellationException) {
            emit(DownloadProgress(pack, false, error = "已取消下载"))
            throw e
        } catch (e: Throwable) {
            emit(DownloadProgress(pack, false, error = e.message ?: "下载失败，请检查网络或切换镜像"))
            Result.failure(e)
        }
    }

    private fun fetchExtraTree(mirrorBase: String): List<ModelFile> {
        val bases = listOf(mirrorBase, MIRROR_MODELSCOPE, MIRROR_HF, MIRROR_OFFICIAL).distinct()
        var lastErr: Throwable? = null
        val wantTree = { rel: String ->
            rel.startsWith("espeak-ng-data/") ||
                (rel.startsWith("dict/") && (rel.endsWith(".utf8") || rel.endsWith(".txt")))
        }
        for (base in bases) {
            try {
                if (base == MIRROR_MODELSCOPE) {
                    val url = "${MIRROR_MODELSCOPE}/api/v1/models/$MS_REPO/repo/files?Recursive=True"
                    val conn = openFollowRedirects(url, 0L)
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        conn.disconnect()
                        lastErr = IllegalStateException("ModelScope HTTP $code")
                        continue
                    }
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    conn.disconnect()
                    val files = JSONObject(body).optJSONObject("Data")?.optJSONArray("Files")
                    val list = ArrayList<ModelFile>(420)
                    val msPrefix = "$MS_SUBDIR/"
                    if (files != null) {
                        for (i in 0 until files.length()) {
                            val obj = files.getJSONObject(i)
                            if (obj.optString("Type") != "blob") continue
                            val p = obj.optString("Path")
                            if (!p.startsWith(msPrefix)) continue
                            val rel = p.removePrefix(msPrefix)
                            if (!wantTree(rel)) continue
                            val sz = obj.optLong("Size", 1L).coerceAtLeast(1L)
                            list.add(ModelFile(rel, sz, sz))
                        }
                    }
                    if (list.any { it.relPath.startsWith("espeak-ng-data/") } &&
                        list.any { it.relPath.startsWith("dict/") }
                    ) return list
                    lastErr = IllegalStateException("ModelScope 词典清单不完整")
                } else {
                    val url = "${base.trimEnd('/')}/api/models/$HF_REPO/tree/main?recursive=true"
                    val conn = openFollowRedirects(url, 0L)
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        conn.disconnect()
                        lastErr = IllegalStateException("HTTP $code (${base.substringAfter("://")})")
                        continue
                    }
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    conn.disconnect()
                    val arr = JSONArray(body)
                    val list = ArrayList<ModelFile>(420)
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        if (obj.optString("type") != "file") continue
                        val p = obj.optString("path")
                        if (!wantTree(p)) continue
                        val sz = obj.optLong("size", 1L).coerceAtLeast(1L)
                        list.add(ModelFile(p, sz, sz))
                    }
                    if (list.any { it.relPath.startsWith("espeak-ng-data/") } &&
                        list.any { it.relPath.startsWith("dict/") }
                    ) return list
                    lastErr = IllegalStateException("文件列表为空 (${base.substringAfter("://")})")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                lastErr = e
            }
        }
        val reason = lastErr?.message?.takeIf { it.isNotBlank() } ?: lastErr?.javaClass?.simpleName ?: "网络不可达"
        error("无法获取分词与音素词典列表：$reason")
    }

    private fun downloadUrl(base: String, relPath: String): String =
        if (base == MIRROR_MODELSCOPE) {
            "$MIRROR_MODELSCOPE/models/$MS_REPO/resolve/master/$MS_SUBDIR/$relPath"
        } else {
            "${base.trimEnd('/')}/$HF_REPO/resolve/main/$relPath"
        }

    private fun downloadOneWithRetry(
        spec: ModelFile,
        dest: File,
        mirrorBase: String,
        onDelta: (Long) -> Unit,
    ) {
        dest.parentFile?.mkdirs()
        val bases = listOf(mirrorBase, MIRROR_MODELSCOPE, MIRROR_HF, MIRROR_OFFICIAL).distinct()
        var lastErr: Throwable? = null
        for (base in bases) {
            repeat(2) {
                try {
                    downloadResumable(downloadUrl(base, spec.relPath), dest, spec.minBytes, onDelta)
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
        val conn = openFollowRedirects(urlStr, existing)
        try {
            val code = conn.responseCode
            // 部分服务器针对末尾已满的 Range 返回 416，此时视为可校验成文件
            if (code == 416 && existing >= minBytes) {
                conn.disconnect()
                if (dest.exists()) dest.delete()
                if (!part.renameTo(dest)) {
                    part.copyTo(dest, overwrite = true)
                    part.delete()
                }
                return
            }
            val append = code == HttpURLConnection.HTTP_PARTIAL && existing > 0L
            if (!append) {
                if (code !in 200..299) {
                    error("HTTP $code: $urlStr")
                }
                // 服务器不支持 Range 从头下时，把先前虚记的 part 字节扣回并重写
                if (existing > 0L) onDelta(-existing)
                existing = 0L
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
                        if (sinceEmit >= 64 * 1024) {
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
            val len = part.length()
            runCatching { part.delete() }
            if (len > 0L) onDelta(-len)
            error("文件校验不完整：${dest.name} ($len B)")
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
                connectTimeout = 12_000
                readTimeout = 25_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "Mozilla/5.0 L-Reader/1.0")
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
