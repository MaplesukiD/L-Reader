package com.github.maplesukid.lreader.core.usecase

import com.github.maplesukid.lreader.core.data.api.SettingsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** Presentation-neutral settings snapshot; feature VMs map this to their own UI state. */
data class SettingsSnapshot(
    val fontSize: Int,
    val lineHeight: Int,
    val paragraphGap: Int,
    val themeIndex: Int,
    val themeAuto: Boolean,
    val readMode: Int,
    val pageMode: Int,
    val autoPage: Boolean,
    val speed: Float,
    val skipBrackets: Boolean,
    val autoNext: Boolean,
    val prefetchAhead: Int,
    val poolChapters: Int,
    val ttsModelId: String,
    val ttsVoiceId: Int,
    val fontFamily: Int,
    val fontPath: String,
    val backgroundTexture: Int,
    val textureOpacity: Int,
    val backgroundImage: String,
    val backgroundOpacity: Int,
    val brightness: Int,
    val orientation: Int,
    val fullscreen: Boolean,
    val volumeKeys: Boolean,
)

class ObserveSettingsUseCase(
    private val settings: SettingsStore,
) {
    operator fun invoke(): Flow<SettingsSnapshot> = combine(
        settings.reader,
        settings.playback,
        settings.tts,
    ) { reader, playback, tts ->
        SettingsSnapshot(
            fontSize = reader.fontSize,
            lineHeight = reader.lineHeight,
            paragraphGap = reader.paragraphGap,
            themeIndex = reader.themeIndex,
            themeAuto = reader.themeAuto,
            readMode = reader.readMode,
            pageMode = reader.pageMode,
            autoPage = reader.autoPage,
            speed = playback.speed,
            skipBrackets = playback.skipBrackets,
            autoNext = playback.autoNext,
            prefetchAhead = playback.prefetchAhead,
            poolChapters = playback.poolChapters,
            ttsModelId = tts.modelId,
            ttsVoiceId = tts.voiceId,
            fontFamily = reader.fontFamily,
            fontPath = reader.fontPath,
            backgroundTexture = reader.backgroundTexture,
            textureOpacity = reader.textureOpacity,
            backgroundImage = reader.backgroundImage,
            backgroundOpacity = reader.backgroundOpacity,
            brightness = reader.brightness,
            orientation = reader.orientation,
            fullscreen = reader.fullscreen,
            volumeKeys = reader.volumeKeys,
        )
    }
}

/** Commands used by feature:settings; feature never sees data-api DTOs. */
class SettingsCommands(
    private val settings: SettingsStore,
) {
    suspend fun setFontSize(value: Int) = settings.updateReader { it.copy(fontSize = value) }
    suspend fun setLineHeight(value: Int) = settings.updateReader { it.copy(lineHeight = value) }
    suspend fun setParagraphGap(value: Int) = settings.updateReader { it.copy(paragraphGap = value) }
    suspend fun setThemeIndex(value: Int) = settings.updateReader { it.copy(themeIndex = value) }
    suspend fun setThemeAuto(value: Boolean) = settings.updateReader { it.copy(themeAuto = value) }
    suspend fun setReadMode(value: Int) = settings.updateReader { it.copy(readMode = value) }
    suspend fun setPageMode(value: Int) = settings.updateReader { it.copy(pageMode = value) }
    suspend fun setAutoPage(value: Boolean) = settings.updateReader { it.copy(autoPage = value) }
    suspend fun setFontFamily(value: Int, path: String = "") = settings.updateReader {
        it.copy(fontFamily = value, fontPath = path)
    }
    suspend fun setBackgroundTexture(value: Int) =
        settings.updateReader { it.copy(backgroundTexture = value) }
    suspend fun setTextureOpacity(value: Int) = settings.updateReader { it.copy(textureOpacity = value) }
    suspend fun setBackgroundImage(path: String) = settings.updateReader { it.copy(backgroundImage = path) }
    suspend fun setBackgroundOpacity(value: Int) = settings.updateReader { it.copy(backgroundOpacity = value) }
    suspend fun setBrightness(value: Int) = settings.updateReader { it.copy(brightness = value.coerceIn(-1, 100)) }
    suspend fun setOrientation(value: Int) = settings.updateReader { it.copy(orientation = value.coerceIn(0, 2)) }
    suspend fun setFullscreen(value: Boolean) = settings.updateReader { it.copy(fullscreen = value) }
    suspend fun setVolumeKeys(value: Boolean) = settings.updateReader { it.copy(volumeKeys = value) }
    suspend fun setSpeed(value: Float) = settings.updatePlayback { it.copy(speed = value) }
    suspend fun setSkipBrackets(value: Boolean) = settings.updatePlayback { it.copy(skipBrackets = value) }
    suspend fun setAutoNext(value: Boolean) = settings.updatePlayback { it.copy(autoNext = value) }
    suspend fun setPrefetchAhead(value: Int) = settings.updatePlayback { it.copy(prefetchAhead = value) }
    suspend fun setPoolChapters(value: Int) = settings.updatePlayback { it.copy(poolChapters = value) }
}
