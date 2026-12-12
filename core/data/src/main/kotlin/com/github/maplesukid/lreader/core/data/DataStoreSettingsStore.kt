package com.github.maplesukid.lreader.core.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.github.maplesukid.lreader.core.data.api.PlaybackPreferences
import com.github.maplesukid.lreader.core.data.api.ReaderPreferences
import com.github.maplesukid.lreader.core.data.api.SettingsStore
import com.github.maplesukid.lreader.core.data.api.TtsPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

private val Context.settingsDataStore by preferencesDataStore(name = "settings")

/**
 * DataStore-backed settings. Old SharedPreferences keys are intentionally not
 * migrated; this is a pre-release baseline.
 */
class DataStoreSettingsStore(
    context: Context,
) : SettingsStore {

    private val store = context.applicationContext.settingsDataStore
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val reader: StateFlow<ReaderPreferences> = store.data.map { p ->
        ReaderPreferences(
            fontSize = p[K_FONT_SIZE] ?: 18,
            lineHeight = p[K_LINE_HEIGHT] ?: 31,
            paragraphGap = p[K_PARA_GAP] ?: 18,
            themeIndex = p[K_THEME] ?: 1,
            themeAuto = p[K_THEME_AUTO] ?: false,
            backgroundTexture = p[K_BG_TEXTURE] ?: 0,
            textureOpacity = p[K_TEXTURE_OPACITY] ?: 55,
            backgroundImage = p[K_BG_IMAGE] ?: "",
            backgroundOpacity = p[K_BG_OPACITY] ?: 25,
            fontFamily = p[K_FONT] ?: 0,
            fontPath = p[K_FONT_PATH] ?: "",
            pageMode = p[K_PAGE_MODE] ?: 1,
            readMode = p[K_READ_MODE] ?: 0,
            autoPage = p[K_AUTO_PAGE] ?: false,
            autoPageSeconds = p[K_AUTO_PAGE_SEC] ?: 30,
            autoScrollSpeed = p[K_AUTO_SCROLL_SPEED] ?: 1f,
            brightness = p[K_BRIGHTNESS] ?: -1,
            orientation = p[K_ORIENTATION] ?: 0,
            fullscreen = p[K_FULLSCREEN] ?: false,
            volumeKeys = p[K_VOLUME_KEYS] ?: true,
        )
    }.stateIn(scope, SharingStarted.Eagerly, ReaderPreferences())

    override val playback: StateFlow<PlaybackPreferences> = store.data.map { p ->
        PlaybackPreferences(
            speed = p[K_SPEED] ?: 1f,
            skipBrackets = p[K_SKIP_BRACKETS] ?: true,
            autoNext = p[K_AUTO_NEXT] ?: true,
            prefetchAhead = p[K_PREFETCH] ?: 5,
            poolChapters = p[K_POOL] ?: 20,
            backgroundPlay = p[K_BG_PLAY] ?: true,
        )
    }.stateIn(scope, SharingStarted.Eagerly, PlaybackPreferences())

    override val tts: StateFlow<TtsPreferences> = store.data.map { p ->
        TtsPreferences(
            modelId = p[K_TTS_MODEL] ?: "",
            voiceId = p[K_TTS_VOICE] ?: 0,
            dialogVoiceId = p[K_TTS_DIALOG_VOICE] ?: -1,
        )
    }.stateIn(scope, SharingStarted.Eagerly, TtsPreferences())

    override suspend fun updateReader(transform: (ReaderPreferences) -> ReaderPreferences) {
        val next = transform(reader.value)
        store.edit { p ->
            p[K_FONT_SIZE] = next.fontSize
            p[K_LINE_HEIGHT] = next.lineHeight
            p[K_PARA_GAP] = next.paragraphGap
            p[K_THEME] = next.themeIndex
            p[K_THEME_AUTO] = next.themeAuto
            p[K_BG_TEXTURE] = next.backgroundTexture
            p[K_TEXTURE_OPACITY] = next.textureOpacity
            p[K_BG_IMAGE] = next.backgroundImage
            p[K_BG_OPACITY] = next.backgroundOpacity
            p[K_FONT] = next.fontFamily
            p[K_FONT_PATH] = next.fontPath
            p[K_PAGE_MODE] = next.pageMode
            p[K_READ_MODE] = next.readMode
            p[K_AUTO_PAGE] = next.autoPage
            p[K_AUTO_PAGE_SEC] = next.autoPageSeconds
            p[K_AUTO_SCROLL_SPEED] = next.autoScrollSpeed
            p[K_BRIGHTNESS] = next.brightness
            p[K_ORIENTATION] = next.orientation
            p[K_FULLSCREEN] = next.fullscreen
            p[K_VOLUME_KEYS] = next.volumeKeys
        }
    }

    override suspend fun updatePlayback(transform: (PlaybackPreferences) -> PlaybackPreferences) {
        val next = transform(playback.value)
        store.edit { p ->
            p[K_SPEED] = next.speed
            p[K_SKIP_BRACKETS] = next.skipBrackets
            p[K_AUTO_NEXT] = next.autoNext
            p[K_PREFETCH] = next.prefetchAhead
            p[K_POOL] = next.poolChapters
            p[K_BG_PLAY] = next.backgroundPlay
        }
    }

    override suspend fun updateTts(transform: (TtsPreferences) -> TtsPreferences) {
        val next = transform(tts.value)
        store.edit { p ->
            p[K_TTS_MODEL] = next.modelId
            p[K_TTS_VOICE] = next.voiceId
            p[K_TTS_DIALOG_VOICE] = next.dialogVoiceId
        }
    }

    private companion object {
        val K_FONT_SIZE = intPreferencesKey("font_size")
        val K_LINE_HEIGHT = intPreferencesKey("line_height")
        val K_PARA_GAP = intPreferencesKey("para_gap")
        val K_THEME = intPreferencesKey("read_theme")
        val K_THEME_AUTO = booleanPreferencesKey("read_theme_auto")
        val K_BG_TEXTURE = intPreferencesKey("bg_texture")
        val K_TEXTURE_OPACITY = intPreferencesKey("texture_opacity")
        val K_BG_IMAGE = stringPreferencesKey("bg_image")
        val K_BG_OPACITY = intPreferencesKey("bg_opacity")
        val K_FONT = intPreferencesKey("read_font")
        val K_FONT_PATH = stringPreferencesKey("font_path")
        val K_PAGE_MODE = intPreferencesKey("page_mode")
        val K_READ_MODE = intPreferencesKey("read_mode")
        val K_AUTO_PAGE = booleanPreferencesKey("auto_page")
        val K_AUTO_PAGE_SEC = intPreferencesKey("auto_page_sec")
        val K_AUTO_SCROLL_SPEED = floatPreferencesKey("auto_scroll_speed")
        val K_BRIGHTNESS = intPreferencesKey("read_brightness")
        val K_ORIENTATION = intPreferencesKey("read_orientation")
        val K_FULLSCREEN = booleanPreferencesKey("read_fullscreen")
        val K_VOLUME_KEYS = booleanPreferencesKey("read_volume_keys")
        val K_SPEED = floatPreferencesKey("speed")
        val K_SKIP_BRACKETS = booleanPreferencesKey("skip_brackets")
        val K_AUTO_NEXT = booleanPreferencesKey("auto_next")
        val K_PREFETCH = intPreferencesKey("prefetch_ahead")
        val K_POOL = intPreferencesKey("pool_chapters")
        val K_BG_PLAY = booleanPreferencesKey("bg_play")
        val K_TTS_MODEL = stringPreferencesKey("tts_model")
        val K_TTS_VOICE = intPreferencesKey("tts_voice")
        val K_TTS_DIALOG_VOICE = intPreferencesKey("tts_dialog_voice")
    }
}
