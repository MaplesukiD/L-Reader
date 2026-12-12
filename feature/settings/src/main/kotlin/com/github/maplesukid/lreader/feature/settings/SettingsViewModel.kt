package com.github.maplesukid.lreader.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.maplesukid.lreader.core.usecase.ObserveSettingsUseCase
import com.github.maplesukid.lreader.core.usecase.SettingsCommands
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SettingsUiState(
    val fontSize: Int = 18,
    val lineHeight: Int = 31,
    val paragraphGap: Int = 18,
    val speed: Float = 1f,
    val skipBrackets: Boolean = true,
    val autoNext: Boolean = true,
    val prefetchAhead: Int = 5,
    val poolChapters: Int = 20,
    val ttsModelId: String = "",
    val ttsVoiceId: Int = 0,
)

class SettingsViewModel(
    observeSettings: ObserveSettingsUseCase,
    private val commands: SettingsCommands,
) : ViewModel() {

    val state: StateFlow<SettingsUiState> = observeSettings()
        .map { s ->
            SettingsUiState(
                fontSize = s.fontSize,
                lineHeight = s.lineHeight,
                paragraphGap = s.paragraphGap,
                speed = s.speed,
                skipBrackets = s.skipBrackets,
                autoNext = s.autoNext,
                prefetchAhead = s.prefetchAhead,
                poolChapters = s.poolChapters,
                ttsModelId = s.ttsModelId,
                ttsVoiceId = s.ttsVoiceId,
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    fun setFontSize(value: Int) = update { commands.setFontSize(value) }
    fun setLineHeight(value: Int) = update { commands.setLineHeight(value) }
    fun setParagraphGap(value: Int) = update { commands.setParagraphGap(value) }
    fun setSpeed(value: Float) = update { commands.setSpeed(value) }
    fun setSkipBrackets(value: Boolean) = update { commands.setSkipBrackets(value) }
    fun setAutoNext(value: Boolean) = update { commands.setAutoNext(value) }
    fun setPrefetchAhead(value: Int) = update { commands.setPrefetchAhead(value) }
    fun setPoolChapters(value: Int) = update { commands.setPoolChapters(value) }

    private fun update(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }
}
