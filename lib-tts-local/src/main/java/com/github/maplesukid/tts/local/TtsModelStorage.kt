package com.github.maplesukid.tts.local

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * 离线语音包私有存储与国内镜像下载管理（方案 A）：
 * - 模型存放在应用私有目录 `filesDir/tts/<modelId>/`，互不混用；
 * - 女青（`baker_female`，标贝 22kHz Matcha + Vocos，约 140 MB）与男青（`chaowen_male`，约 65 MB）各自独立下载与进度条；
 * - 主镜像走阿里云 ModelScope / HF-Mirror 国内高速线路，支持 HTTP Range 断点续传与精确字节进度。
 */
object TtsModelStorage {

    private const val DIR_ROOT = "tts"
    private const val READY_MARKER = ".ready"

    /** 同一目标文件只允许一个写入者：取消后旧 writer 还没退出时又点续传，会抢同一个 .part */
    private val fileLocks = ConcurrentHashMap<String, Mutex>()

    /** 应用级下载作用域：离开语音包页面/转屏不再把 140MB 的下载连带取消 */
    private val downloadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val downloadJobs = ConcurrentHashMap<String, Job>()

    /** 启动（或复用）某音色包的下载；返回的 Job 只用于页面观察，取消请调 [cancelDownload] */
    fun startDownload(context: Context, modelId: String, mirrorBase: String = MIRROR_MODELSCOPE): Job {
        val pack = TtsModels.sharedPackId(modelId)
        val alive = downloadJobs[pack]
        if (alive != null && alive.isActive) return alive
        val job = downloadScope.launch {
            runCatching { downloadModel(context.applicationContext, pack, mirrorBase) }
        }
        downloadJobs[pack] = job
        job.invokeOnCompletion {
            if (downloadJobs[pack] === job) downloadJobs.remove(pack)
        }
        return job
    }

    /** 取消下载：进度立刻退出"下载中"，半截 .part 留着可续传 */
    fun cancelDownload(modelId: String) {
        val pack = TtsModels.sharedPackId(modelId)
        downloadJobs.remove(pack)?.cancel()
        _progress.value = _progress.value + (
            pack to DownloadProgress(pack, downloading = false, currentFile = "已取消")
            )
    }

    fun isDownloading(modelId: String): Boolean =
        downloadJobs[TtsModels.sharedPackId(modelId)]?.isActive == true

    const val MIRROR_MODELSCOPE = "https://modelscope.cn"
    const val MIRROR_HF = "https://hf-mirror.com"
    const val MIRROR_OFFICIAL = "https://huggingface.co"

    private const val MS_SHERPA_REPO = "gomodels/sherpa"
    private const val MS_BAKER_SUBDIR = "matcha-icefall-zh-baker"

    private const val HF_BAKER_REPO = "csukuangfj/matcha-icefall-zh-baker"
    private const val HF_CHAOWEN_REPO = "csukuangfj2/vits-piper-zh_CN-chaowen-medium"

    data class ModelFile(
        val relPath: String,
        val minBytes: Long,
        val expectedBytes: Long = minBytes,
        /** 当某文件来自特定镜像路径时显式给出候选源顺序（按首选 mirrorBase 排序） */
        val msUrls: List<String> = emptyList(),
        val hfRepo: String = "",
        val hfPath: String = relPath,
        val extraUrls: List<String> = emptyList(),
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
        return coreFilesFor(pack).all { spec ->
            val f = File(dir, spec.relPath)
            f.isFile && f.length() >= spec.minBytes
        }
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
        // 一并清理不再使用的历史版本模型目录，释放冗余缓存
        cleanupLegacyDirs(context)
        _progress.value = _progress.value - pack
        _generation.value += 1
    }

    fun deleteAllModels(context: Context) {
        runCatching { rootDir(context).deleteRecursively() }
        _progress.value = emptyMap()
        _generation.value += 1
    }

    private fun cleanupLegacyDirs(context: Context) {
        val root = rootDir(context)
        listOf("kokoro_v1_1", "xiaoya_female", "matcha_female").forEach { old ->
            runCatching { File(root, old).deleteRecursively() }
        }
    }

    private fun dirSize(f: File): Long {
        if (!f.exists()) return 0L
        if (f.isFile) return f.length()
        var sum = 0L
        f.listFiles()?.forEach { sum += dirSize(it) }
        return sum
    }

    private fun piperZhFiles(onnxName: String, hfRepo: String): List<ModelFile> = listOf(
        ModelFile(
            relPath = onnxName,
            minBytes = 58_000_000L,
            expectedBytes = 63_222_141L,
            hfRepo = hfRepo,
        ),
        ModelFile(
            relPath = "tokens.txt",
            minBytes = 300L,
            expectedBytes = 485L,
            hfRepo = hfRepo,
        ),
        ModelFile(
            relPath = "lexicon.txt",
            minBytes = 1_600_000L,
            expectedBytes = 2_064_505L,
            hfRepo = hfRepo,
        ),
        ModelFile(
            relPath = "date.fst",
            minBytes = 40_000L,
            expectedBytes = 59_154L,
            msUrls = listOf("$MIRROR_MODELSCOPE/models/$MS_SHERPA_REPO/resolve/master/$MS_BAKER_SUBDIR/date.fst"),
            hfRepo = hfRepo,
        ),
        ModelFile(
            relPath = "number.fst",
            minBytes = 40_000L,
            expectedBytes = 64_482L,
            msUrls = listOf("$MIRROR_MODELSCOPE/models/$MS_SHERPA_REPO/resolve/master/$MS_BAKER_SUBDIR/number.fst"),
            hfRepo = hfRepo,
        ),
        ModelFile(
            relPath = "phone.fst",
            minBytes = 60_000L,
            expectedBytes = 88_630L,
            msUrls = listOf("$MIRROR_MODELSCOPE/models/$MS_SHERPA_REPO/resolve/master/$MS_BAKER_SUBDIR/phone.fst"),
            hfRepo = hfRepo,
        ),
    )

    private fun bakerDictFile(relPath: String, minBytes: Long, expectedBytes: Long): ModelFile = ModelFile(
        relPath = relPath,
        minBytes = minBytes,
        expectedBytes = expectedBytes,
        msUrls = listOf("$MIRROR_MODELSCOPE/models/$MS_SHERPA_REPO/resolve/master/$MS_BAKER_SUBDIR/$relPath"),
        hfRepo = HF_BAKER_REPO,
    )

    private fun bakerFiles(): List<ModelFile> = listOf(
        ModelFile(
            relPath = "model-steps-3.onnx",
            minBytes = 70_000_000L,
            expectedBytes = 75_624_611L,
            msUrls = listOf("$MIRROR_MODELSCOPE/models/$MS_SHERPA_REPO/resolve/master/$MS_BAKER_SUBDIR/model-steps-3.onnx"),
            hfRepo = HF_BAKER_REPO,
        ),
        ModelFile(
            relPath = "vocos-22khz-univ.onnx",
            minBytes = 50_000_000L,
            expectedBytes = 53_884_024L,
            msUrls = listOf("$MIRROR_MODELSCOPE/models/$MS_SHERPA_REPO/resolve/master/$MS_BAKER_SUBDIR/vocos-22khz-univ.onnx"),
            extraUrls = listOf(
                "https://github.com/k2-fsa/sherpa-onnx/releases/download/vocoder-models/vocos-22khz-univ.onnx",
            ),
        ),
        ModelFile(
            relPath = "tokens.txt",
            minBytes = 15_000L,
            expectedBytes = 19_591L,
            msUrls = listOf("$MIRROR_MODELSCOPE/models/$MS_SHERPA_REPO/resolve/master/$MS_BAKER_SUBDIR/tokens.txt"),
            hfRepo = HF_BAKER_REPO,
        ),
        ModelFile(
            relPath = "lexicon.txt",
            minBytes = 1_100_000L,
            expectedBytes = 1_363_705L,
            msUrls = listOf("$MIRROR_MODELSCOPE/models/$MS_SHERPA_REPO/resolve/master/$MS_BAKER_SUBDIR/lexicon.txt"),
            hfRepo = HF_BAKER_REPO,
        ),
        ModelFile(
            relPath = "date.fst",
            minBytes = 40_000L,
            expectedBytes = 59_154L,
            msUrls = listOf("$MIRROR_MODELSCOPE/models/$MS_SHERPA_REPO/resolve/master/$MS_BAKER_SUBDIR/date.fst"),
            hfRepo = HF_BAKER_REPO,
        ),
        ModelFile(
            relPath = "number.fst",
            minBytes = 40_000L,
            expectedBytes = 64_482L,
            msUrls = listOf("$MIRROR_MODELSCOPE/models/$MS_SHERPA_REPO/resolve/master/$MS_BAKER_SUBDIR/number.fst"),
            hfRepo = HF_BAKER_REPO,
        ),
        ModelFile(
            relPath = "phone.fst",
            minBytes = 60_000L,
            expectedBytes = 88_630L,
            msUrls = listOf("$MIRROR_MODELSCOPE/models/$MS_SHERPA_REPO/resolve/master/$MS_BAKER_SUBDIR/phone.fst"),
            hfRepo = HF_BAKER_REPO,
        ),
        // 结巴中文分词词典：用于多音字与词组切分，消除生硬错读
        bakerDictFile("dict/hmm_model.utf8", 400_000L, 519_739L),
        bakerDictFile("dict/idf.utf8", 4_500_000L, 5_998_717L),
        bakerDictFile("dict/jieba.dict.utf8", 4_000_000L, 5_071_204L),
        bakerDictFile("dict/stop_words.utf8", 5_000L, 8_974L),
        bakerDictFile("dict/user.dict.utf8", 600_000L, 829_194L),
        bakerDictFile("dict/pos_dict/char_state_tab.utf8", 200_000L, 327_139L),
        bakerDictFile("dict/pos_dict/prob_emit.utf8", 1_200_000L, 1_687_686L),
        bakerDictFile("dict/pos_dict/prob_start.utf8", 2_000L, 4_347L),
        bakerDictFile("dict/pos_dict/prob_trans.utf8", 80_000L, 124_159L),
    )

    private fun wnjMaleFiles(): List<ModelFile> {
        val repo = "csukuangfj/vits-zh-hf-fanchen-wnj"
        return listOf(
            ModelFile(
                relPath = "vits-zh-hf-fanchen-wnj.onnx",
                minBytes = 100_000_000L,
                expectedBytes = 121_000_000L,
                hfRepo = repo,
            ),
            ModelFile(
                relPath = "tokens.txt",
                minBytes = 300L,
                expectedBytes = 1_500L,
                hfRepo = repo,
            ),
            ModelFile(
                relPath = "lexicon.txt",
                minBytes = 1_000_000L,
                expectedBytes = 2_000_000L,
                hfRepo = repo,
            ),
            ModelFile(
                relPath = "rule.fst",
                minBytes = 10_000L,
                expectedBytes = 50_000L,
                hfRepo = repo,
            ),
        )
    }

    private fun coreFilesFor(packId: String): List<ModelFile> = when (packId) {
        TtsModels.MALE_EMOTION -> wnjMaleFiles()
        TtsModels.FEMALE_YOUNG -> bakerFiles()
        TtsModels.MALE_YOUNG -> piperZhFiles("zh_CN-chaowen-medium.onnx", HF_CHAOWEN_REPO)
        else -> emptyList()
    }

    /**
     * 按 [modelId] 独立下载到应用私有目录，支持 HTTP Range 断点续传。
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
        cleanupLegacyDirs(context)

        fun emit(p: DownloadProgress) {
            _progress.value = _progress.value + (pack to p)
        }

        try {
            val initMb = TtsModels.byId(pack).sizeMb.coerceAtLeast(50) * 1_048_576L
            emit(DownloadProgress(pack, true, 0L, initMb, "准备文件清单…"))
            val files = coreFilesFor(pack)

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

            val sem = Semaphore(if (pending.size > 12) 8 else 4)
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

    private fun candidateUrls(spec: ModelFile, mirrorBase: String): List<String> {
        val hfMirrors = buildList {
            if (spec.hfRepo.isNotEmpty()) {
                val bases = listOf(mirrorBase, MIRROR_HF, MIRROR_OFFICIAL)
                    .filter { it != MIRROR_MODELSCOPE }
                    .distinct()
                for (b in bases) add("${b.trimEnd('/')}/${spec.hfRepo}/resolve/main/${spec.hfPath}")
            }
        }
        val ordered = ArrayList<String>(8)
        if (mirrorBase == MIRROR_MODELSCOPE) {
            ordered.addAll(spec.msUrls)
            ordered.addAll(hfMirrors)
        } else {
            ordered.addAll(hfMirrors)
            ordered.addAll(spec.msUrls)
        }
        ordered.addAll(spec.extraUrls)
        return ordered.distinct()
    }

    private suspend fun downloadOneWithRetry(
        spec: ModelFile,
        dest: File,
        mirrorBase: String,
        onDelta: (Long) -> Unit,
    ) {
        dest.parentFile?.mkdirs()
        val lock = synchronized(fileLocks) { fileLocks.getOrPut(dest.absolutePath) { Mutex() } }
        lock.withLock {
            val urls = candidateUrls(spec, mirrorBase)
            var lastErr: Throwable? = null
            for (url in urls) {
                repeat(2) {
                    try {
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
    }

    private suspend fun downloadResumable(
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
                if (existing > 0L) onDelta(-existing)
                existing = 0L
            }
            val buf = ByteArray(64 * 1024)
            var sinceEmit = 0L
            conn.inputStream.use { ins ->
                FileOutputStream(part, append).use { out ->
                    while (true) {
                        // 阻塞 read 循环必须自己查取消：否则点"取消"后写盘还在跑，
                        // 再点"断点续传"就会有两个 writer 写同一个 .part
                        currentCoroutineContext().ensureActive()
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
