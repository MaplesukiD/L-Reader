package com.github.maplesukid.lreader.update

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.FileProvider
import com.github.maplesukid.lreader.BuildConfig
import com.github.maplesukid.lreader.hearbook.data.HearBookLog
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
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * 应用内自更新管理器：
 * 1. 每次冷启动若检测到网络可用，则静默检查 GitHub Release 最新版本（优先国内镜像 update.json，兜底 GitHub Releases API）；
 * 2. 支持 HTTP Range 断点续传下载 APK 到私有 cache/app_update 目录，校验 ZIP 魔数与 SHA-256；
 * 3. 检查 Android 8.0+「未知应用安装」权限并引导开启，返回后自动通过 FileProvider 调起系统覆盖安装。
 */
object AppUpdateManager {

    private const val REPO = "MaplesukiD/L-Reader"
    private const val GITHUB_RELEASE_LATEST = "https://github.com/$REPO/releases/latest/download/update.json"
    private const val GITHUB_API_LATEST = "https://api.github.com/repos/$REPO/releases/latest"
    private val MIRROR_PREFIXES = listOf(
        "https://ghfast.top/",
        "https://gh-proxy.com/",
    )

    data class UpdateInfo(
        val versionName: String,
        val versionCode: Int,
        val tagName: String,
        val apkUrl: String,
        val sizeBytes: Long,
        val sha256: String,
        val changelog: String,
    )

    enum class Phase {
        Idle,
        Checking,
        UpToDate,
        Available,
        Downloading,
        ReadyToInstall,
        Error,
    }

    data class UpdateState(
        val phase: Phase = Phase.Idle,
        val info: UpdateInfo? = null,
        val downloadedBytes: Long = 0L,
        val totalBytes: Long = 0L,
        val error: String? = null,
        val showDialog: Boolean = false,
        val needsInstallPermission: Boolean = false,
    ) {
        val progress: Float
            get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    @Volatile
    private var startupChecked = false

    @Volatile
    private var checkJob: Job? = null

    @Volatile
    private var downloadJob: Job? = null

    private fun updateDir(context: Context): File =
        File(context.applicationContext.cacheDir, "app_update")

    private fun apkFileFor(context: Context, info: UpdateInfo): File {
        val safeTag = info.tagName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(updateDir(context), "L-Reader-$safeTag.apk")
    }

    /** 清理已完成覆盖安装的旧版本安装包与过期临时文件，释放存储空间 */
    fun cleanupStaleApks(context: Context) {
        val dir = updateDir(context)
        if (!dir.isDirectory) return
        val curName = "L-Reader-v${cleanVersionCore(BuildConfig.VERSION_NAME)}"
        dir.listFiles()?.forEach { f ->
            val name = f.name
            if (name.endsWith(".apk") || name.endsWith(".apk.part")) {
                val verPart = name.removePrefix("L-Reader-")
                    .removeSuffix(".apk.part")
                    .removeSuffix(".apk")
                if (!isRemoteVersionNewer(verPart, 0, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE) &&
                    !name.startsWith(curName)
                ) {
                    runCatching { f.delete() }
                }
            }
        }
    }

    /** 启动静默检查：每次冷启动若当前有网络即查一次更新，离线静默跳过 */
    fun checkOnStartup(context: Context) {
        if (startupChecked) return
        startupChecked = true
        val appCtx = context.applicationContext
        scope.launch {
            cleanupStaleApks(appCtx)
            if (!isNetworkAvailable(appCtx)) return@launch
            runCheck(appCtx, manual = false)
        }
    }

    /** 设置页手动检查更新 */
    fun checkManually(context: Context, onResult: ((Phase, UpdateInfo?, String?) -> Unit)? = null) {
        val appCtx = context.applicationContext
        if (downloadJob?.isActive == true) {
            _state.value = _state.value.copy(showDialog = true)
            return
        }
        checkJob?.cancel()
        checkJob = scope.launch {
            if (!isNetworkAvailable(appCtx)) {
                val errState = _state.value.copy(phase = Phase.Error, error = "当前无网络连接，请连网后再试")
                _state.value = errState
                if (onResult != null) {
                    withContext(Dispatchers.Main) {
                        onResult(errState.phase, errState.info, errState.error)
                    }
                }
                return@launch
            }
            val res = runCheck(appCtx, manual = true)
            if (onResult != null) {
                withContext(Dispatchers.Main) {
                    onResult(res.phase, res.info, res.error)
                }
            }
        }
    }

    fun openDialog() {
        if (_state.value.info != null) {
            _state.value = _state.value.copy(showDialog = true)
        }
    }

    fun dismissDialog() {
        _state.value = _state.value.copy(showDialog = false, needsInstallPermission = false)
    }

    fun startDownload(context: Context) {
        val appCtx = context.applicationContext
        val info = _state.value.info ?: return
        if (downloadJob?.isActive == true) return
        downloadJob = scope.launch {
            performDownload(appCtx, info)
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        val cur = _state.value
        _state.value = cur.copy(
            phase = if (cur.info != null) Phase.Available else Phase.Idle,
            error = null,
        )
    }

    /** 从系统「允许安装未知应用」权限页返回后自动继续调起安装 */
    fun onHostResumed(context: Context) {
        val cur = _state.value
        if (!cur.needsInstallPermission) return
        val appCtx = context.applicationContext
        if (canInstallPackages(appCtx)) {
            _state.value = cur.copy(needsInstallPermission = false)
            installDownloadedApk(appCtx)
        }
    }

    fun openInstallPermissionSettings(context: Context) {
        val appCtx = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${appCtx.packageName}"),
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { appCtx.startActivity(intent) }
        }
    }

    fun installDownloadedApk(context: Context) {
        val appCtx = context.applicationContext
        val info = _state.value.info ?: return
        val apk = apkFileFor(appCtx, info)
        if (!apk.isFile || apk.length() < 1024L) {
            _state.value = _state.value.copy(
                phase = Phase.Error,
                error = "安装包文件不存在或已损坏，请重新下载",
                showDialog = true,
            )
            return
        }
        if (!canInstallPackages(appCtx)) {
            _state.value = _state.value.copy(
                phase = Phase.ReadyToInstall,
                needsInstallPermission = true,
                showDialog = true,
            )
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(appCtx, "${appCtx.packageName}.fileprovider", apk)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            appCtx.startActivity(intent)
            _state.value = _state.value.copy(showDialog = false, needsInstallPermission = false)
        }.onFailure { e ->
            HearBookLog.warn("更新", "调起安装器失败：${e.message}")
            _state.value = _state.value.copy(
                phase = Phase.Error,
                error = "调起系统安装器失败：${e.message ?: "未知错误"}",
                showDialog = true,
            )
        }
    }

    // ------------------------------------------------------------------

    private fun canInstallPackages(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    private fun isNetworkAvailable(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private suspend fun runCheck(appCtx: Context, manual: Boolean): UpdateState {
        if (manual) {
            _state.value = _state.value.copy(phase = Phase.Checking, error = null)
        }
        return try {
            val remote = fetchLatestRelease()
            if (remote == null) {
                val next = if (manual) {
                    UpdateState(phase = Phase.Error, error = "未能获取最新版本信息，请稍后重试")
                } else {
                    _state.value
                }
                _state.value = next
                return next
            }
            val hasNew = isRemoteVersionNewer(
                remoteName = remote.versionName,
                remoteCode = remote.versionCode,
                localName = BuildConfig.VERSION_NAME,
                localCode = BuildConfig.VERSION_CODE,
            )
            if (!hasNew) {
                val next = UpdateState(phase = Phase.UpToDate, showDialog = false)
                _state.value = next
                return next
            }
            val readyFile = apkFileFor(appCtx, remote)
            val alreadyDownloaded = isValidApkFile(readyFile, remote.sizeBytes, remote.sha256)
            val next = if (alreadyDownloaded) {
                UpdateState(
                    phase = Phase.ReadyToInstall,
                    info = remote,
                    downloadedBytes = readyFile.length(),
                    totalBytes = readyFile.length(),
                    showDialog = true,
                )
            } else {
                UpdateState(
                    phase = Phase.Available,
                    info = remote,
                    totalBytes = remote.sizeBytes,
                    showDialog = true,
                )
            }
            HearBookLog.info("更新", "检测到新版本 ${remote.tagName}（当前 v${BuildConfig.VERSION_NAME}）")
            _state.value = next
            next
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            HearBookLog.warn("更新", "检查更新失败：${t.message}")
            val next = if (manual) {
                UpdateState(phase = Phase.Error, error = t.message ?: "检查更新失败")
            } else {
                _state.value
            }
            _state.value = next
            next
        }
    }

    private fun fetchLatestRelease(): UpdateInfo? {
        val manifestUrls = MIRROR_PREFIXES.map { "$it$GITHUB_RELEASE_LATEST" } + GITHUB_RELEASE_LATEST
        for (url in manifestUrls) {
            val body = httpGetText(url) ?: continue
            parseUpdateJson(body)?.let { return it }
        }
        val apiBody = httpGetText(GITHUB_API_LATEST, accept = "application/vnd.github+json")
        if (apiBody != null) {
            parseGithubReleaseApi(apiBody)?.let { return it }
        }
        return null
    }

    private fun httpGetText(urlStr: String, accept: String = "application/json"): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 6_000
                readTimeout = 8_000
                setRequestProperty("Accept", accept)
                setRequestProperty("User-Agent", "L-Reader/${BuildConfig.VERSION_NAME}")
            }
            if (conn.responseCode != 200) return null
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun parseUpdateJson(raw: String): UpdateInfo? = runCatching {
        val t = raw.trim()
        if (!t.startsWith("{")) return@runCatching null
        val obj = JSONObject(t)
        val tagName = obj.optString("tagName").trim()
        val versionName = obj.optString("versionName").trim()
            .ifEmpty { tagName.removePrefix("v").removePrefix("V") }
        val apkName = obj.optString("apkName").trim().ifEmpty { "L-Reader.apk" }
        val explicitUrl = obj.optString("apkUrl").trim()
        val apkUrl = explicitUrl.ifEmpty {
            if (tagName.isNotEmpty()) {
                "https://github.com/$REPO/releases/download/$tagName/$apkName"
            } else {
                "https://github.com/$REPO/releases/latest/download/$apkName"
            }
        }
        if (versionName.isEmpty()) return@runCatching null
        UpdateInfo(
            versionName = versionName,
            versionCode = obj.optInt("versionCode", 0),
            tagName = tagName.ifEmpty { "v$versionName" },
            apkUrl = apkUrl,
            sizeBytes = obj.optLong("sizeBytes", 0L),
            sha256 = obj.optString("sha256").trim(),
            changelog = obj.optString("changelog").trim(),
        )
    }.getOrNull()

    private fun parseGithubReleaseApi(raw: String): UpdateInfo? = runCatching {
        val obj = JSONObject(raw.trim())
        if (obj.optBoolean("draft", false)) return@runCatching null
        val tag = obj.optString("tag_name").trim()
        if (tag.isEmpty()) return@runCatching null
        val assets = obj.optJSONArray("assets") ?: return@runCatching null
        var downloadUrl = ""
        var size = 0L
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            val name = a.optString("name")
            if (name.endsWith(".apk", ignoreCase = true)) {
                downloadUrl = a.optString("browser_download_url")
                size = a.optLong("size", 0L)
                if (name.equals("L-Reader.apk", ignoreCase = true)) break
            }
        }
        if (downloadUrl.isEmpty()) return@runCatching null
        UpdateInfo(
            versionName = tag.removePrefix("v").removePrefix("V"),
            versionCode = 0,
            tagName = tag,
            apkUrl = downloadUrl,
            sizeBytes = size,
            sha256 = "",
            changelog = obj.optString("body").trim(),
        )
    }.getOrNull()

    private suspend fun performDownload(appCtx: Context, info: UpdateInfo) {
        val dir = updateDir(appCtx).apply { mkdirs() }
        val finalApk = apkFileFor(appCtx, info)
        if (isValidApkFile(finalApk, info.sizeBytes, info.sha256)) {
            _state.value = _state.value.copy(
                phase = Phase.ReadyToInstall,
                downloadedBytes = finalApk.length(),
                totalBytes = finalApk.length(),
                error = null,
            )
            withContext(Dispatchers.Main) { installDownloadedApk(appCtx) }
            return
        }

        val partFile = File(dir, "${finalApk.name}.part")
        _state.value = _state.value.copy(
            phase = Phase.Downloading,
            downloadedBytes = partFile.takeIf { it.isFile }?.length() ?: 0L,
            totalBytes = info.sizeBytes,
            error = null,
            showDialog = true,
        )

        val candidates = MIRROR_PREFIXES.map { "$it${info.apkUrl}" } + info.apkUrl
        var lastError: String? = null
        var ok = false
        for (url in candidates) {
            currentCoroutineContext().ensureActive()
            val err = try {
                downloadFromUrl(url, partFile, info)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                t.message ?: "下载失败"
            }
            if (err == null) {
                ok = true
                break
            }
            lastError = err
            HearBookLog.warn("更新", "更新镜像 $url 失败：$err")
        }

        if (!ok) {
            _state.value = _state.value.copy(
                phase = Phase.Error,
                error = lastError ?: "下载失败，请检查网络连接",
                showDialog = true,
            )
            return
        }

        if (!isValidApkFile(partFile, info.sizeBytes, info.sha256)) {
            runCatching { partFile.delete() }
            _state.value = _state.value.copy(
                phase = Phase.Error,
                error = "安装包校验未通过（可能下载不完整），请重试",
                showDialog = true,
            )
            return
        }

        runCatching { finalApk.delete() }
        if (!partFile.renameTo(finalApk)) {
            partFile.copyTo(finalApk, overwrite = true)
            runCatching { partFile.delete() }
        }
        val finalSize = finalApk.length()
        HearBookLog.info("更新", "新版本 ${info.tagName} 下载完成（${finalSize / 1024} KB）")
        _state.value = _state.value.copy(
            phase = Phase.ReadyToInstall,
            downloadedBytes = finalSize,
            totalBytes = finalSize,
            error = null,
        )
        withContext(Dispatchers.Main) {
            installDownloadedApk(appCtx)
        }
    }

    private suspend fun downloadFromUrl(
        urlStr: String,
        partFile: File,
        info: UpdateInfo,
    ): String? {
        var conn: HttpURLConnection? = null
        try {
            val existing = if (partFile.isFile) partFile.length() else 0L
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 10_000
                readTimeout = 20_000
                setRequestProperty("User-Agent", "L-Reader/${BuildConfig.VERSION_NAME}")
                if (existing > 0L) setRequestProperty("Range", "bytes=$existing-")
            }
            val code = conn.responseCode
            if (code == 416 && existing > 0L && (info.sizeBytes <= 0L || existing == info.sizeBytes)) {
                return null
            }
            if (code != 200 && code != 206) {
                return "HTTP $code"
            }
            val contentType = conn.contentType.orEmpty().lowercase()
            if (contentType.contains("text/html")) {
                return "镜像返回网页而非 APK"
            }
            val append = code == 206 && existing > 0L
            val contentLen = conn.contentLengthLong
            val total = when {
                append && contentLen > 0L -> existing + contentLen
                contentLen > 0L -> contentLen
                info.sizeBytes > 0L -> info.sizeBytes
                else -> 0L
            }
            if (!append && existing > 0L) runCatching { partFile.delete() }
            var written = if (append) existing else 0L
            var lastEmit = 0L
            val buf = ByteArray(16 * 1024)
            conn.inputStream.use { ins ->
                FileOutputStream(partFile, append).use { out ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = ins.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        written += n
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastEmit >= 120L) {
                            lastEmit = now
                            _state.value = _state.value.copy(
                                phase = Phase.Downloading,
                                downloadedBytes = written,
                                totalBytes = total,
                            )
                        }
                    }
                    out.flush()
                }
            }
            _state.value = _state.value.copy(
                downloadedBytes = written,
                totalBytes = maxOf(total, written),
            )
            return null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun isValidApkFile(file: File, expectedSize: Long, expectedSha256: String): Boolean {
        if (!file.isFile || file.length() < 1024L) return false
        if (expectedSize > 0L && file.length() != expectedSize) return false
        // 验证 ZIP/APK 文件头魔数 PK\x03\x04，避免误将错误页当作安装包
        val magicOk = runCatching {
            FileInputStream(file).use { ins ->
                val h = ByteArray(4)
                ins.read(h) == 4 && h[0] == 0x50.toByte() && h[1] == 0x4B.toByte() &&
                    h[2] == 0x03.toByte() && h[3] == 0x04.toByte()
            }
        }.getOrDefault(false)
        if (!magicOk) return false
        if (expectedSha256.isBlank()) return true
        val actual = runCatching { sha256Hex(file) }.getOrNull() ?: return false
        return actual.equals(expectedSha256, ignoreCase = true)
    }

    private fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(16 * 1024)
        FileInputStream(file).use { ins ->
            while (true) {
                val n = ins.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    internal fun cleanVersionCore(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V").substringBefore('_').substringBefore('-')

    private fun parseSemVer(raw: String): List<Int>? {
        val core = cleanVersionCore(raw)
        if (core.isEmpty()) return null
        val parts = core.split('.')
        val nums = parts.mapNotNull { it.toIntOrNull() }
        if (nums.size != parts.size || nums.isEmpty()) return null
        return nums
    }

    internal fun isRemoteVersionNewer(
        remoteName: String,
        remoteCode: Int,
        localName: String,
        localCode: Int,
    ): Boolean {
        val r = parseSemVer(remoteName) ?: return remoteCode > localCode && remoteCode > 0
        val l = parseSemVer(localName) ?: return remoteCode > localCode && remoteCode > 0
        val len = maxOf(r.size, l.size)
        for (i in 0 until len) {
            val rv = r.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (rv != lv) return rv > lv
        }
        return remoteCode > 0 && remoteCode > localCode
    }
}
