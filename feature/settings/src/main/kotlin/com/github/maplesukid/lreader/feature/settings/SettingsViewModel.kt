package com.github.maplesukid.lreader.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.maplesukid.lreader.core.model.settings.ReplaceRule
import com.github.maplesukid.lreader.core.usecase.DeleteReplaceRuleUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveReplaceRulesUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveSettingsUseCase
import com.github.maplesukid.lreader.core.usecase.SaveReplaceRuleUseCase
import com.github.maplesukid.lreader.core.usecase.SettingsCommands
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SettingsUiState(
    val fontSize: Int = 18,
    val lineHeight: Int = 31,
    val paragraphGap: Int = 18,
    val themeIndex: Int = 1,
    val themeAuto: Boolean = false,
    val readMode: Int = 0,
    val pageMode: Int = 1,
    val fontFamily: Int = 0,
    val fontPath: String = "",
    val backgroundTexture: Int = 0,
    val textureOpacity: Int = 55,
    val backgroundImage: String = "",
    val backgroundOpacity: Int = 25,
    val brightness: Int = -1,
    val orientation: Int = 0,
    val fullscreen: Boolean = false,
    val volumeKeys: Boolean = true,
    val autoPage: Boolean = false,
    val speed: Float = 1f,
    val skipBrackets: Boolean = true,
    val autoNext: Boolean = true,
    val prefetchAhead: Int = 5,
    val poolChapters: Int = 20,
    val ttsModelId: String = "",
    val ttsVoiceId: Int = 0,
    val replaceRules: List<ReplaceRule> = emptyList(),
)

class SettingsViewModel(
    observeSettings: ObserveSettingsUseCase,
    observeRules: ObserveReplaceRulesUseCase,
    private val saveRule: SaveReplaceRuleUseCase,
    private val deleteRule: DeleteReplaceRuleUseCase,
    private val commands: SettingsCommands,
) : ViewModel() {

    val state: StateFlow<SettingsUiState> = combine(
        observeSettings(),
        observeRules(),
    ) { s, rules ->
        SettingsUiState(
            fontSize = s.fontSize,
            lineHeight = s.lineHeight,
            paragraphGap = s.paragraphGap,
            themeIndex = s.themeIndex,
            themeAuto = s.themeAuto,
            readMode = s.readMode,
            pageMode = s.pageMode,
            fontFamily = s.fontFamily,
            fontPath = s.fontPath,
            backgroundTexture = s.backgroundTexture,
            textureOpacity = s.textureOpacity,
            backgroundImage = s.backgroundImage,
            backgroundOpacity = s.backgroundOpacity,
            brightness = s.brightness,
            orientation = s.orientation,
            fullscreen = s.fullscreen,
            volumeKeys = s.volumeKeys,
            autoPage = s.autoPage,
            speed = s.speed,
            skipBrackets = s.skipBrackets,
            autoNext = s.autoNext,
            prefetchAhead = s.prefetchAhead,
            poolChapters = s.poolChapters,
            ttsModelId = s.ttsModelId,
            ttsVoiceId = s.ttsVoiceId,
            replaceRules = rules,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    fun setFontSize(value: Int) = update { commands.setFontSize(value) }
    fun setLineHeight(value: Int) = update { commands.setLineHeight(value) }
    fun setParagraphGap(value: Int) = update { commands.setParagraphGap(value) }
    fun setThemeIndex(value: Int) = update { commands.setThemeIndex(value) }
    fun setThemeAuto(value: Boolean) = update { commands.setThemeAuto(value) }
    fun setReadMode(value: Int) = update { commands.setReadMode(value) }
    fun setAutoPage(value: Boolean) = update { commands.setAutoPage(value) }
    fun setPageMode(value: Int) = update { commands.setPageMode(value) }
    fun setFontFamily(index: Int, path: String) = update { commands.setFontFamily(index, path) }
    fun setBackgroundTexture(value: Int) = update { commands.setBackgroundTexture(value) }
    fun setTextureOpacity(value: Int) = update { commands.setTextureOpacity(value) }
    fun setBackgroundImage(path: String) = update { commands.setBackgroundImage(path) }
    fun setBackgroundOpacity(value: Int) = update { commands.setBackgroundOpacity(value) }
    fun setBrightness(value: Int) = update { commands.setBrightness(value) }
    fun setOrientation(value: Int) = update { commands.setOrientation(value) }
    fun setFullscreen(value: Boolean) = update { commands.setFullscreen(value) }
    fun setVolumeKeys(value: Boolean) = update { commands.setVolumeKeys(value) }
    fun setSpeed(value: Float) = update { commands.setSpeed(value) }
    fun setSkipBrackets(value: Boolean) = update { commands.setSkipBrackets(value) }
    fun setAutoNext(value: Boolean) = update { commands.setAutoNext(value) }
    fun setPrefetchAhead(value: Int) = update { commands.setPrefetchAhead(value) }
    fun setPoolChapters(value: Int) = update { commands.setPoolChapters(value) }

    fun addRule(name: String, pattern: String, replacement: String) = update {
        if (pattern.isNotBlank()) {
            saveRule(
                ReplaceRule(
                    name = name.ifBlank { pattern.take(16) },
                    pattern = pattern,
                    replacement = replacement,
                )
            )
        }
    }

    fun removeRule(id: Long) = update { deleteRule(id) }

    private fun update(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }
}
