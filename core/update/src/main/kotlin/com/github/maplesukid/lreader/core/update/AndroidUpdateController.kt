package com.github.maplesukid.lreader.core.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.github.maplesukid.lreader.core.diagnostics.DiagnosticEvent
import com.github.maplesukid.lreader.core.diagnostics.DiagnosticLevel
import com.github.maplesukid.lreader.core.diagnostics.DiagnosticSink
import com.github.maplesukid.lreader.core.update.api.AppVersion
import com.github.maplesukid.lreader.core.update.api.UpdateController
import com.github.maplesukid.lreader.core.update.api.UpdateInfo
import com.github.maplesukid.lreader.core.update.api.UpdateState
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Application-scoped update controller.
 *
 * Network/download work runs on IO; installation is delegated to the system
 * package installer through the app's existing FileProvider.
 */
class AndroidUpdateController(
    context: Context,
    private val currentVersion: AppVersion,
    private val releaseApiUrl: String = DEFAULT_RELEASE_API,
    private val diagnostics: DiagnosticSink = DiagnosticSink {},
) : UpdateController {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    override val state: StateFlow<UpdateState> = _state.asStateFlow()

    private var downloadJob: Job? = null
    private var downloaded: File? = null

    override fun check() {
        if (_state.value is UpdateState.Checking ||
            _state.value is UpdateState.Downloading
        ) {
            return
        }
        _state.value = UpdateState.Checking
        scope.launch {
            runCatching { fetchLatest() }
                .onSuccess { info ->
                    val newer = compareVersion(info.versionName, currentVersion.name) > 0
                    _state.value = if (newer) UpdateState.Available(info) else UpdateState.UpToDate
                }
                .onFailure { e ->
                    diagnostics.emit(
                        DiagnosticEvent(
                            timestampEpochMillis = System.currentTimeMillis(),
                            level = DiagnosticLevel.WARN,
                            tag = "Update",
                            message = "检查更新失败",
                            error = e,
                        )
                    )
                    _state.value = UpdateState.Failed(e.message ?: "检查更新失败")
                }
        }
    }

    override fun download() {
        val available = _state.value as? UpdateState.Available ?: return
        if (downloadJob?.isActive == true) return
        val info = available.info
        _state.value = UpdateState.Downloading(info, 0L, info.sizeBytes)
        downloadJob = scope.launch {
            val target = File(appContext.cacheDir, "update-${info.versionName}.apk")
            runCatching { downloadTo(info, target) }
                .onSuccess {
                    downloaded = target
                    _state.value = UpdateState.ReadyToInstall(info)
                }
                .onFailure { e ->
                    target.delete()
                    diagnostics.emit(
                        DiagnosticEvent(
                            timestampEpochMillis = System.currentTimeMillis(),
                            level = DiagnosticLevel.ERROR,
                            tag = "Update",
                            message = "下载更新失败",
                            error = e,
                        )
                    )
                    _state.value = UpdateState.Failed(e.message ?: "下载更新失败")
                }
        }
    }

    override fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        downloaded?.delete()
        downloaded = null
        _state.value = UpdateState.Idle
    }

    override fun install() {
        val ready = _state.value as? UpdateState.ReadyToInstall ?: return
        val file = downloaded ?: File(appContext.cacheDir, "update-${ready.info.versionName}.apk")
        if (!file.exists()) {
            _state.value = UpdateState.Failed("安装包不存在，请重新下载")
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(
                appContext,
                "${appContext.packageName}.fileprovider",
                file,
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
            _state.value = UpdateState.Idle
        }.onFailure { e ->
            diagnostics.emit(
                DiagnosticEvent(
                    timestampEpochMillis = System.currentTimeMillis(),
                    level = DiagnosticLevel.ERROR,
                    tag = "Update",
                    message = "启动安装失败",
                    error = e,
                )
            )
            _state.value = UpdateState.Failed(e.message ?: "启动安装失败")
        }
    }

    override fun dismiss() {
        _state.value = UpdateState.Idle
    }

    private suspend fun fetchLatest(): UpdateInfo = withContext(Dispatchers.IO) {
        val connection = (URL(releaseApiUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "L-Reader-Updater")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) error("更新服务返回 HTTP $code")
            val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            val tag = json.optString("tag_name")
            val version = tag.removePrefix("v")
            val asset = json.optJSONArray("assets")?.let { arr ->
                (0 until arr.length()).map { arr.getJSONObject(it) }.firstOrNull {
                    it.optString("name").endsWith(".apk", ignoreCase = true)
                }
            } ?: error("发布中没有 APK 资产")
            UpdateInfo(
                versionName = version,
                versionCode = 0L,
                tagName = tag,
                apkUrl = asset.optString("browser_download_url"),
                sizeBytes = asset.optLong("size"),
                sha256 = asset.optString("digest").removePrefix("sha256:"),
                changelog = json.optString("body"),
            )
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun downloadTo(info: UpdateInfo, target: File) = withContext(Dispatchers.IO) {
        val connection = (URL(info.apkUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 60_000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "L-Reader-Updater")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) error("下载更新返回 HTTP $code")
            val total = connection.contentLengthLong.takeIf { it > 0 } ?: info.sizeBytes
            var written = 0L
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        written += read
                        _state.value = UpdateState.Downloading(info, written, total)
                    }
                }
            }
            if (info.sha256.isNotBlank()) {
                val actual = sha256(target)
                if (!actual.equals(info.sha256, ignoreCase = true)) {
                    error("安装包校验失败")
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun compareVersion(a: String, b: String): Int {
        val pa = a.split('.').map { it.toIntOrNull() ?: 0 }
        val pb = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val cmp = (pa.getOrElse(i) { 0 }).compareTo(pb.getOrElse(i) { 0 })
            if (cmp != 0) return cmp
        }
        return 0
    }

    companion object {
        const val DEFAULT_RELEASE_API = "https://api.github.com/repos/maplesukid/L-Reader/releases/latest"
    }
}
