package com.github.maplesukid.lreader.core.tts.api

import kotlinx.coroutines.flow.StateFlow

/** System TTS voice surfaced to UI without exposing the Android engine type. */
data class SystemVoice(
    val id: Int,
    val name: String,
    val locale: String,
    val label: String,
)

interface SystemVoiceProvider {
    suspend fun voices(): List<SystemVoice>
}

data class PackProgress(
    val modelId: String,
    val downloading: Boolean,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val currentFile: String = "",
    val error: String? = null,
) {
    val fraction: Float
        get() = if (totalBytes <= 0L) 0f else (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
}

/**
 * Voice-pack lifecycle port. Features depend on this, never on Sherpa/Android
 * storage classes. Implementation lives in `core:tts`.
 */
interface TtsPackManager {
    val progress: StateFlow<Map<String, PackProgress>>

    fun startDownload(modelId: String)
    fun cancelDownload(modelId: String)
    fun isReady(modelId: String): Boolean
    fun bytes(modelId: String): Long
    fun totalBytes(): Long
    fun delete(modelId: String)
    fun deleteAll()
}
