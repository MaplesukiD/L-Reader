package com.github.maplesukid.tts.local

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong

/**
 * 端侧离线角色识别模型包（ner / gender / speaker / vocab）的存储与按需下载器。
 * 统一托管于单一正式发布仓 `MaplesukiD/lreader-role-models`（总计 263.6 MB）：
 * - `speaker.int8.onnx`：Speaker v5.4 B-Lite 100M（108.26 MiB / 113,520,114 bytes，7 输入 / 4 输出）；
 * - `ner.int8.onnx`：`ner-6L` 角色/称谓 5 类 BIO NER（59,823,160 bytes）；
 * - `gender.int8.onnx`：`A1-Clean-Drop` 叙述句实体 3 类性别分类（102,992,402 bytes，配套 `GenderScorer.TEMPERATURE = 1.2f`）；
 * - `vocab.txt`：冻结 WordPiece 词表（109,540 bytes，含 `[unused1/2/3/4/5/8/9]`）。
 *
 * 支持应用级后台下载（离开页面/转屏不中断）、HTTP Range 断点续传、取消保留 `.part`、
 * 自动重试与 SHA-256 严格完整性校验。
 */
object DialogClassifierStorage {

    const val MODEL_REPO = "MaplesukiD/lreader-role-models"
    private const val DIR_NAME = "dialog_gender_onnx"

    const val NER_FILE = "ner.int8.onnx"
    const val NER_BYTES = 59_823_160L
    const val NER_SHA256 = "5dfacc6b230380476a22142c4c5f96ed251c9a5458b8f8b8f81de6dfb168a8c8"

    const val GENDER_FILE = "gender.int8.onnx"
    const val GENDER_BYTES = 102_992_402L
    const val GENDER_SHA256 = "3a06e567bc9261c6a5da43d648b37e169041e16cb2fdcdf583ea47b6d8f1fdad"

    const val SPEAKER_FILE = "speaker.int8.onnx"
    const val SPEAKER_BYTES = 113_520_114L
    const val SPEAKER_SHA256 = "b394fd4d4d0ddac3e351cc6ed7ac0d2ca9f08a1c365c6db30e3a586ea606b788"

    const val VOCAB_FILE = "vocab.txt"
    const val VOCAB_BYTES = 109_540L
    const val VOCAB_SHA256 = "45bbac6b341c319adc98a532532882e91a9cefc0329aa57bac9ae761c27b291c"

    const val TOTAL_PACK_BYTES = NER_BYTES + GENDER_BYTES + SPEAKER_BYTES + VOCAB_BYTES

    /** 当前 4 文件模型包指纹（任一模型升级后角色表自动清理旧自动证据，严格保留手动项） */
    val MODEL_PACK_ID: String = "${NER_SHA256.take(8)}_${GENDER_SHA256.take(8)}_${SPEAKER_SHA256.take(8)}"

    data class ModelFileSpec(
        val name: String,
        val bytes: Long,
        val sha256: String,
    )

    data class DownloadProgress(
        val downloading: Boolean = false,
        val downloadedBytes: Long = 0L,
        val totalBytes: Long = TOTAL_PACK_BYTES,
        val currentFile: String = "",
        val error: String? = null,
    ) {
        val fraction: Float
            get() = if (totalBytes > 0L) {
                (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 0.999f)
            } else {
                0f
            }
    }

    val PACK_FILES: List<ModelFileSpec> = listOf(
        ModelFileSpec(VOCAB_FILE, VOCAB_BYTES, VOCAB_SHA256),
        ModelFileSpec(NER_FILE, NER_BYTES, NER_SHA256),
        ModelFileSpec(GENDER_FILE, GENDER_BYTES, GENDER_SHA256),
        ModelFileSpec(SPEAKER_FILE, SPEAKER_BYTES, SPEAKER_SHA256),
    )

    /** 应用级下载作用域：离开角色识别模型页面或转屏不中断 263MB 下载 */
    private val downloadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val downloadLock = Any()

    @Volatile
    private var activeJob: Job? = null

    @Volatile
    private var activeConnection: HttpURLConnection? = null

    /** 每次删除清理递增，防止已取消的在途下载协程反手把 `_progress` 写回或继续往被删目录写 `.part` */
    private val deleteEpoch = AtomicLong(0L)

    private val _progress = MutableStateFlow(DownloadProgress())
    val progress: StateFlow<DownloadProgress> = _progress.asStateFlow()

    private val _generation = MutableStateFlow(0)
    val generation: StateFlow<Int> = _generation.asStateFlow()

    fun isDownloading(): Boolean = activeJob?.isActive == true

    /** 启动（或复用）角色识别模型包后台下载；取消请调 [cancelDownload] */
    fun startDownload(
        context: Context,
        onCompleted: (suspend (Boolean) -> Unit)? = null,
    ): Job = synchronized(downloadLock) {
        val alive = activeJob
        if (alive != null && alive.isActive) return alive
        val appCtx = context.applicationContext
        val job = downloadScope.launch {
            val res = try {
                download(appCtx)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Result.failure(t)
            }
            if (res.isSuccess) {
                runCatching { onCompleted?.invoke(true) }
            } else {
                runCatching { onCompleted?.invoke(false) }
            }
        }
        activeJob = job
        job.invokeOnCompletion {
            synchronized(downloadLock) {
                if (activeJob === job) activeJob = null
            }
        }
        job
    }

    /** 取消下载：立刻中断阻塞连接并退出下载态，保留半截 `.part` 文件以便下次断点续传 */
    fun cancelDownload() {
        cancelDownloadInternal(emitCancelState = true)
    }

    private fun cancelDownloadInternal(emitCancelState: Boolean) {
        val job: Job?
        val conn: HttpURLConnection?
        synchronized(downloadLock) {
            job = activeJob
            activeJob = null
            conn = activeConnection
            activeConnection = null
        }
        job?.cancel()
        runCatching { conn?.disconnect() }
        if (emitCancelState) {
            val cur = _progress.value
            _progress.value = cur.copy(
                downloading = false,
                currentFile = "已取消",
                error = null,
            )
            _generation.value += 1
        }
    }

    fun downloadUrl(fileName: String): String =
        "https://modelscope.cn/models/$MODEL_REPO/resolve/master/$fileName"

    fun downloadUrl(spec: ModelFileSpec): String = downloadUrl(spec.name)

    fun modelDir(context: Context): File =
        File(File(context.filesDir, "tts_models"), DIR_NAME)

    fun nerFile(context: Context): File = File(modelDir(context), NER_FILE)

    fun genderFile(context: Context): File = File(modelDir(context), GENDER_FILE)

    fun speakerFile(context: Context): File = File(modelDir(context), SPEAKER_FILE)

    fun vocabFile(context: Context): File = File(modelDir(context), VOCAB_FILE)

    fun totalBytes(context: Context): Long = dirSize(modelDir(context))

    fun hasPartialDownload(context: Context): Boolean {
        if (isReady(context)) return false
        val dir = modelDir(context)
        if (!dir.isDirectory) return false
        return dir.listFiles()?.any { it.isFile && it.length() > 0L } == true
    }

    private fun dirSize(f: File): Long {
        if (!f.exists()) return 0L
        if (f.isFile) return f.length()
        var sum = 0L
        f.listFiles()?.forEach { sum += dirSize(it) }
        return sum
    }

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
        deleteDirAndReset(modelDir(context))
    }

    /** 原子递增删除代次、断开在途下载并清理目标目录与状态（兼供纯 JVM 单测复现取消/删除竞态） */
    internal fun deleteDirAndReset(dir: File) {
        deleteEpoch.incrementAndGet()
        cancelDownloadInternal(emitCancelState = false)
        runCatching { dir.deleteRecursively() }
        _progress.value = DownloadProgress()
        _generation.value += 1
    }

    private fun promotePartFile(part: File, target: File) {
        if (target.exists()) target.delete()
        if (!part.renameTo(target)) {
            part.copyTo(target, overwrite = true)
            part.delete()
        }
    }

    private suspend fun openFollowRedirects(
        urlStr: String,
        rangeFrom: Long,
        checkNotDeleted: () -> Unit,
    ): HttpURLConnection {
        val ctx = currentCoroutineContext()
        var curUrl = urlStr
        repeat(6) {
            ctx.ensureActive()
            checkNotDeleted()
            val conn = (URL(curUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "Mozilla/5.0 L-Reader/1.0")
                if (rangeFrom > 0L) setRequestProperty("Range", "bytes=$rangeFrom-")
            }
            activeConnection = conn
            val code = try {
                conn.responseCode
            } catch (t: Throwable) {
                if (activeConnection === conn) activeConnection = null
                runCatching { conn.disconnect() }
                ctx.ensureActive()
                checkNotDeleted()
                throw t
            }
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location") ?: return conn
                if (activeConnection === conn) activeConnection = null
                runCatching { conn.disconnect() }
                curUrl = URL(URL(curUrl), loc).toString()
            } else {
                return conn
            }
        }
        error("重定向次数过多：$urlStr")
    }

    private suspend fun downloadResumableFile(
        dir: File,
        spec: ModelFileSpec,
        urlStr: String,
        isDeleted: () -> Boolean,
        checkNotDeleted: () -> Unit,
        onBytesDelta: (Long) -> Unit,
    ) {
        val ctx = currentCoroutineContext()
        checkNotDeleted()
        val target = File(dir, spec.name)
        val part = File(dir, "${spec.name}.part")
        var existing = if (part.isFile) part.length() else 0L

        if (existing > spec.bytes) {
            runCatching { part.delete() }
            onBytesDelta(-existing)
            existing = 0L
        } else if (existing == spec.bytes) {
            if (verifyFile(part, spec.bytes, spec.sha256)) {
                checkNotDeleted()
                promotePartFile(part, target)
                return
            }
            runCatching { part.delete() }
            onBytesDelta(-existing)
            existing = 0L
        }

        val conn = openFollowRedirects(urlStr, existing, checkNotDeleted)
        try {
            ctx.ensureActive()
            checkNotDeleted()
            val code = conn.responseCode
            if (code == 416) {
                if (existing == spec.bytes && verifyFile(part, spec.bytes, spec.sha256)) {
                    checkNotDeleted()
                    promotePartFile(part, target)
                    return
                }
                if (existing > 0L) {
                    runCatching { part.delete() }
                    onBytesDelta(-existing)
                }
                error("HTTP 416：断点偏移越界，已重置重下")
            }
            val append = code == HttpURLConnection.HTTP_PARTIAL && existing > 0L
            if (!append) {
                require(code in 200..299) { "下载 ${spec.name} 失败：HTTP $code" }
                if (existing > 0L) {
                    onBytesDelta(-existing)
                    existing = 0L
                }
            }
            val buf = ByteArray(64 * 1024)
            var sinceEmit = 0L
            conn.inputStream.use { input ->
                checkNotDeleted()
                FileOutputStream(part, append).use { out ->
                    while (true) {
                        ctx.ensureActive()
                        checkNotDeleted()
                        val n = input.read(buf)
                        if (n <= 0) break
                        ctx.ensureActive()
                        checkNotDeleted()
                        out.write(buf, 0, n)
                        sinceEmit += n
                        if (sinceEmit >= 64 * 1024) {
                            onBytesDelta(sinceEmit)
                            sinceEmit = 0L
                        }
                    }
                    if (sinceEmit > 0L) onBytesDelta(sinceEmit)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            // 若是 cancelDownload()/delete() 主动 disconnect() 打断了阻塞 read，立刻按取消传播而非当成网络异常重试
            ctx.ensureActive()
            checkNotDeleted()
            throw t
        } finally {
            if (activeConnection === conn) activeConnection = null
            runCatching { conn.disconnect() }
            // 若在 FileOutputStream 打开期间触发了 delete()，关闭句柄后立即补删半截 .part（兼容 Windows 文件锁与 Android 竞态）
            if (isDeleted()) {
                runCatching { part.delete() }
                runCatching { if (dir.listFiles().isNullOrEmpty()) dir.delete() }
            }
        }

        checkNotDeleted()
        val actualLen = part.length()
        if (actualLen < spec.bytes) {
            // 连接提前中断：保留 .part 以便下一次重试或断点续传继续拉剩余字节
            error("下载未完成：${spec.name} ($actualLen / ${spec.bytes} B)")
        }
        if (actualLen > spec.bytes) {
            runCatching { part.delete() }
            onBytesDelta(-actualLen)
            error("校验 ${spec.name} 失败：大小超限（实际 $actualLen，预期 ${spec.bytes}）")
        }
        val actualSha = sha256Hex(part)
        if (!actualSha.equals(spec.sha256, ignoreCase = true)) {
            runCatching { part.delete() }
            onBytesDelta(-actualLen)
            error("校验 ${spec.name} 失败：SHA-256 不匹配")
        }
        checkNotDeleted()
        promotePartFile(part, target)
    }

    /**
     * 核心可测下载管线：将 [files] 断点续传下载到 [dir] 并执行严格 SHA-256 校验，
     * 完成后自动清理同目录遗留旧文件。
     */
    internal suspend fun downloadPackToDir(
        dir: File,
        files: List<ModelFileSpec> = PACK_FILES,
        urlProvider: (ModelFileSpec) -> String = ::downloadUrl,
        maxRetries: Int = 2,
        emitState: Boolean = true,
        onProgress: (Float) -> Unit = {},
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val ctx = currentCoroutineContext()
        val myDeleteEpoch = deleteEpoch.get()
        fun isDeleted(): Boolean = deleteEpoch.get() != myDeleteEpoch
        fun ensureNotDeleted() {
            if (isDeleted()) throw CancellationException("下载目录已被清理")
        }
        fun canEmit(): Boolean = emitState && !isDeleted()

        val totalBytes = files.sumOf { it.bytes }.coerceAtLeast(1L)
        val completedBytes = AtomicLong(0L)

        fun report(currentFile: String, downloading: Boolean = true, error: String? = null) {
            val done = completedBytes.get().coerceIn(0L, totalBytes)
            if (canEmit()) {
                _progress.value = DownloadProgress(
                    downloading = downloading,
                    downloadedBytes = done,
                    totalBytes = totalBytes,
                    currentFile = currentFile,
                    error = error,
                )
            }
            if (downloading) {
                onProgress((done.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f))
            }
        }

        try {
            ensureNotDeleted()
            dir.mkdirs()
            val keepNames = files.map { it.name }.toSet()
            val pending = ArrayList<ModelFileSpec>(files.size)

            for (spec in files) {
                ctx.ensureActive()
                ensureNotDeleted()
                val existing = File(dir, spec.name)
                if (verifyFile(existing, spec.bytes, spec.sha256)) {
                    completedBytes.addAndGet(spec.bytes)
                    continue
                }
                val part = File(dir, "${spec.name}.part")
                if (part.isFile) {
                    val len = part.length()
                    when {
                        len > spec.bytes -> runCatching { part.delete() }
                        len == spec.bytes && verifyFile(part, spec.bytes, spec.sha256) -> {
                            promotePartFile(part, existing)
                            completedBytes.addAndGet(spec.bytes)
                            continue
                        }
                        len == spec.bytes -> runCatching { part.delete() }
                        len > 0L -> completedBytes.addAndGet(len)
                    }
                }
                pending.add(spec)
            }

            report(if (pending.isEmpty()) "校验完整性…" else "准备下载…")

            for (spec in pending) {
                ctx.ensureActive()
                ensureNotDeleted()
                report(spec.name)
                var lastErr: Throwable? = null
                var ok = false
                val attempts = maxRetries.coerceAtLeast(1)
                for (attempt in 1..attempts) {
                    ctx.ensureActive()
                    ensureNotDeleted()
                    try {
                        downloadResumableFile(
                            dir = dir,
                            spec = spec,
                            urlStr = urlProvider(spec),
                            isDeleted = { isDeleted() },
                            checkNotDeleted = { ensureNotDeleted() },
                        ) { delta ->
                            completedBytes.addAndGet(delta)
                            report(spec.name)
                        }
                        ok = true
                        break
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        ctx.ensureActive()
                        ensureNotDeleted()
                        lastErr = t
                    }
                }
                if (!ok) {
                    throw lastErr ?: IllegalStateException("下载 ${spec.name} 失败")
                }
            }

            ensureNotDeleted()
            // 清理同目录遗留的旧模型文件或残余 .part
            dir.listFiles()?.forEach { f ->
                if (f.name !in keepNames) runCatching { f.delete() }
            }
            completedBytes.set(totalBytes)
            if (canEmit()) {
                _progress.value = DownloadProgress(
                    downloading = false,
                    downloadedBytes = totalBytes,
                    totalBytes = totalBytes,
                )
                _generation.value += 1
            }
            onProgress(1f)
            Result.success(Unit)
        } catch (ce: CancellationException) {
            if (canEmit()) {
                val done = completedBytes.get().coerceIn(0L, totalBytes)
                _progress.value = DownloadProgress(
                    downloading = false,
                    downloadedBytes = done,
                    totalBytes = totalBytes,
                    currentFile = "已取消",
                    error = null,
                )
                _generation.value += 1
            }
            throw ce
        } catch (t: Throwable) {
            if (canEmit()) {
                val done = completedBytes.get().coerceIn(0L, totalBytes)
                _progress.value = DownloadProgress(
                    downloading = false,
                    downloadedBytes = done,
                    totalBytes = totalBytes,
                    currentFile = "",
                    error = t.message ?: "下载失败，请检查网络",
                )
                _generation.value += 1
            }
            Result.failure(t)
        }
    }

    /** 整包下载并严格校验 4 个正式模型文件（支持 HTTP Range 断点续传与自动重试），完成后自动清理目录内遗留的旧文件 */
    suspend fun download(
        context: Context,
        onProgress: (Float) -> Unit = {},
    ): Result<Unit> = downloadPackToDir(
        dir = modelDir(context),
        files = PACK_FILES,
        urlProvider = ::downloadUrl,
        maxRetries = 2,
        emitState = true,
        onProgress = onProgress,
    )
}
