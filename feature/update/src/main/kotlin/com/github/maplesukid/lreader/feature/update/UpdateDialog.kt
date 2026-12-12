package com.github.maplesukid.lreader.feature.update

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.maplesukid.lreader.core.update.api.AppVersion
import com.github.maplesukid.lreader.core.update.api.UpdateState

/**
 * Pure update dialog: all state/commands come from the app graph. No BuildConfig,
 * no network, no Context.
 */
@Composable
fun UpdateDialog(
    state: UpdateState,
    currentVersion: AppVersion,
    onCheck: () -> Unit,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstall: () -> Unit,
    onDismiss: () -> Unit,
) {
    when (state) {
        UpdateState.Idle, UpdateState.Checking, UpdateState.UpToDate -> Unit
        is UpdateState.Failed -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("更新失败") },
            text = { Text(state.message) },
            confirmButton = { TextButton(onClick = onCheck) { Text("重试") } },
            dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        )

        is UpdateState.Available -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("发现新版本") },
            text = {
                Column {
                    Text("当前 v${currentVersion.name} → 新版 ${state.info.versionName}")
                    if (state.info.changelog.isNotBlank()) {
                        Text(
                            text = state.info.changelog,
                            modifier = Modifier
                                .heightIn(max = 220.dp)
                                .verticalScroll(rememberScrollState()),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = onDownload) { Text("下载") } },
            dismissButton = { TextButton(onClick = onDismiss) { Text("稍后") } },
        )

        is UpdateState.Downloading -> AlertDialog(
            onDismissRequest = {},
            title = { Text("正在下载更新") },
            text = {
                Column {
                    Text("${state.downloadedBytes / 1024 / 1024} MB / ${state.totalBytes / 1024 / 1024} MB")
                    LinearProgressIndicator(
                        progress = {
                            if (state.totalBytes <= 0L) 0f
                            else (state.downloadedBytes.toFloat() / state.totalBytes).coerceIn(0f, 1f)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = { TextButton(onClick = onCancelDownload) { Text("取消") } },
        )

        is UpdateState.ReadyToInstall -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("更新已下载") },
            text = { Text("新版 ${state.info.versionName} 已准备好，安装前可能需要允许安装未知来源应用。") },
            confirmButton = { TextButton(onClick = onInstall) { Text("安装") } },
            dismissButton = { TextButton(onClick = onDismiss) { Text("稍后") } },
        )
    }
}
