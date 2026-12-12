package com.github.maplesukid.lreader.feature.update

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.github.maplesukid.lreader.core.update.api.AppVersion
import com.github.maplesukid.lreader.core.update.api.UpdateController

@Composable
fun UpdateRoute(
    controller: UpdateController,
    currentVersion: AppVersion,
    onDismiss: () -> Unit = {},
) {
    val vm: UpdateViewModel = viewModel(
        factory = viewModelFactory {
            initializer { UpdateViewModel(controller, currentVersion) }
        },
    )
    val state by vm.state.collectAsState()
    UpdateDialog(
        state = state,
        currentVersion = vm.currentVersion,
        onCheck = vm::check,
        onDownload = vm::download,
        onCancelDownload = vm::cancelDownload,
        onInstall = vm::install,
        onDismiss = {
            vm.dismiss()
            onDismiss()
        },
    )
}
