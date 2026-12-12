package com.github.maplesukid.lreader.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.github.maplesukid.lreader.core.usecase.ObserveSettingsUseCase
import com.github.maplesukid.lreader.core.usecase.SettingsCommands

@Composable
fun SettingsRoute(
    observeSettings: ObserveSettingsUseCase,
    commands: SettingsCommands,
    onBack: () -> Unit,
    onCheckUpdate: () -> Unit = {},
) {
    val vm: SettingsViewModel = viewModel(
        factory = viewModelFactory {
            initializer { SettingsViewModel(observeSettings, commands) }
        },
    )
    val state by vm.state.collectAsState()
    SettingsScreen(
        state = state,
        onBack = onBack,
        onFontSize = vm::setFontSize,
        onLineHeight = vm::setLineHeight,
        onParagraphGap = vm::setParagraphGap,
        onSpeed = vm::setSpeed,
        onSkipBrackets = vm::setSkipBrackets,
        onAutoNext = vm::setAutoNext,
        onPrefetchAhead = vm::setPrefetchAhead,
        onPoolChapters = vm::setPoolChapters,
        onCheckUpdate = onCheckUpdate,
    )
}
