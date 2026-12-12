package com.github.maplesukid.lreader.core.data.api

import kotlinx.coroutines.flow.StateFlow

/**
 * Display/reader preferences. Values are render knobs, not persisted row models;
 * the data implementation owns the DataStore keys and defaults.
 */
data class ReaderPreferences(
    val fontSize: Int = 18,
    val lineHeight: Int = 31,
    val paragraphGap: Int = 18,
    val themeIndex: Int = 1,
    val themeAuto: Boolean = false,
    val backgroundTexture: Int = 0,
    val textureOpacity: Int = 55,
    val backgroundImage: String = "",
    val backgroundOpacity: Int = 25,
    val fontFamily: Int = 0,
    val fontPath: String = "",
    /** 1 覆盖 / 2 平移 / 3 无动画 / 4 上下 / 5 仿真。 */
    val pageMode: Int = 1,
    val readMode: Int = 0,
    val autoPage: Boolean = false,
    val autoPageSeconds: Int = 30,
    val autoScrollSpeed: Float = 1f,
    /** 亮度百分比 1..100；-1 = 跟随系统。 */
    val brightness: Int = -1,
    /** 0 跟随系统 / 1 竖屏 / 2 横屏。 */
    val orientation: Int = 0,
    val fullscreen: Boolean = false,
    val volumeKeys: Boolean = true,
)

data class PlaybackPreferences(
    val speed: Float = 1f,
    val skipBrackets: Boolean = true,
    val autoNext: Boolean = true,
    val prefetchAhead: Int = 5,
    val poolChapters: Int = 20,
    val backgroundPlay: Boolean = true,
)

data class TtsPreferences(
    val modelId: String = "",
    val voiceId: Int = 0,
    val dialogVoiceId: Int = -1,
)

interface SettingsStore {
    val reader: StateFlow<ReaderPreferences>
    val playback: StateFlow<PlaybackPreferences>
    val tts: StateFlow<TtsPreferences>

    suspend fun updateReader(transform: (ReaderPreferences) -> ReaderPreferences)
    suspend fun updatePlayback(transform: (PlaybackPreferences) -> PlaybackPreferences)
    suspend fun updateTts(transform: (TtsPreferences) -> TtsPreferences)
}
