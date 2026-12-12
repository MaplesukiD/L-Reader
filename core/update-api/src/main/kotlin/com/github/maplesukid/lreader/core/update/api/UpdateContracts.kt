package com.github.maplesukid.lreader.core.update.api

import kotlinx.coroutines.flow.StateFlow

/** Version values are supplied by the app; features must never read BuildConfig. */
data class AppVersion(
    val name: String,
    val code: Long,
)

data class UpdateInfo(
    val versionName: String,
    val versionCode: Long,
    val tagName: String,
    val apkUrl: String,
    val sizeBytes: Long,
    val sha256: String,
    val changelog: String,
)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
    data class Downloading(
        val info: UpdateInfo,
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : UpdateState
    data class ReadyToInstall(val info: UpdateInfo) : UpdateState
    data class Failed(val message: String) : UpdateState
}

/** Commands exposed to the update feature; implementation lives in core:update. */
interface UpdateController {
    val state: StateFlow<UpdateState>

    fun check()
    fun download()
    fun cancelDownload()
    fun install()
    fun dismiss()
}
