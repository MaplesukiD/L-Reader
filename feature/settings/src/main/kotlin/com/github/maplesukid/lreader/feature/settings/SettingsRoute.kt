package com.github.maplesukid.lreader.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.github.maplesukid.lreader.core.tts.api.PackProgress
import com.github.maplesukid.lreader.core.usecase.DeleteReplaceRuleUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveReplaceRulesUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveSettingsUseCase
import com.github.maplesukid.lreader.core.usecase.SaveReplaceRuleUseCase
import com.github.maplesukid.lreader.core.usecase.SettingsCommands

@Composable
fun SettingsRoute(
    observeSettings: ObserveSettingsUseCase,
    observeRules: ObserveReplaceRulesUseCase,
    saveRule: SaveReplaceRuleUseCase,
    deleteRule: DeleteReplaceRuleUseCase,
    commands: SettingsCommands,
    onBack: () -> Unit,
    onCheckUpdate: () -> Unit = {},
    showBackButton: Boolean = false,
    voicePacks: List<VoicePackInfo> = emptyList(),
    packProgress: Map<String, PackProgress> = emptyMap(),
    audioBytes: Long = 0L,
    modelBytes: Long = 0L,
    onRefreshCacheInfo: () -> Unit = {},
    onSelectModel: (String) -> Unit = {},
    onDownloadModel: (String) -> Unit = {},
    onCancelDownload: (String) -> Unit = {},
    onDeleteVoiceAndAudio: (String) -> Unit = {},
    onClearAudioOnly: () -> Unit = {},
    onClearAllCache: () -> Unit = {},
    loadCachedAudio: suspend () -> List<CachedAudioEntry> = { emptyList() },
    onDeleteChapterAudio: suspend (String, Int) -> Unit = { _, _ -> },
    loadLogs: suspend () -> List<String> = { emptyList() },
    onClearLogs: suspend () -> Unit = {},
) {
    val vm: SettingsViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                SettingsViewModel(observeSettings, observeRules, saveRule, deleteRule, commands)
            }
        },
    )
    val state by vm.state.collectAsState()
    SettingsScreen(
        state = state,
        onBack = onBack,
        onFontSize = vm::setFontSize,
        onLineHeight = vm::setLineHeight,
        onParagraphGap = vm::setParagraphGap,
        onThemeIndex = vm::setThemeIndex,
        onThemeAuto = vm::setThemeAuto,
        onReadMode = vm::setReadMode,
        onPageMode = vm::setPageMode,
        onFontFamily = vm::setFontFamily,
        onBackgroundTexture = vm::setBackgroundTexture,
        onTextureOpacity = vm::setTextureOpacity,
        onBackgroundImage = vm::setBackgroundImage,
        onBackgroundOpacity = vm::setBackgroundOpacity,
        onBrightness = vm::setBrightness,
        onOrientation = vm::setOrientation,
        onFullscreen = vm::setFullscreen,
        onVolumeKeys = vm::setVolumeKeys,
        onAutoPage = vm::setAutoPage,
        onSpeed = vm::setSpeed,
        onSkipBrackets = vm::setSkipBrackets,
        onAutoNext = vm::setAutoNext,
        onPrefetchAhead = vm::setPrefetchAhead,
        onPoolChapters = vm::setPoolChapters,
        onCheckUpdate = onCheckUpdate,
        onAddRule = vm::addRule,
        onDeleteRule = vm::removeRule,
        showBackButton = showBackButton,
        voicePacks = voicePacks,
        packProgress = packProgress,
        audioBytes = audioBytes,
        modelBytes = modelBytes,
        onRefreshCacheInfo = onRefreshCacheInfo,
        onSelectModel = onSelectModel,
        onDownloadModel = onDownloadModel,
        onCancelDownload = onCancelDownload,
        onDeleteVoiceAndAudio = onDeleteVoiceAndAudio,
        onClearAudioOnly = onClearAudioOnly,
        onClearAllCache = onClearAllCache,
        loadCachedAudio = loadCachedAudio,
        onDeleteChapterAudio = onDeleteChapterAudio,
        loadLogs = loadLogs,
        onClearLogs = onClearLogs,
    )
}
