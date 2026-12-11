package com.github.maplesukid.lreader.update

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.github.maplesukid.lreader.BuildConfig
import java.util.Locale

private fun fmtUpdateBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / 1024f / 1024f
    return String.format(Locale.ROOT, "%.1f MB", mb)
}

/**
 * 全局应用内更新弹窗：展示新版本日志、实时下载进度与权限授权引导。
 */
@Composable
fun AppUpdateDialogHost() {
    val context = LocalContext.current
    val state by AppUpdateManager.state.collectAsState()

    // 从「允许安装未知应用」系统设置页回到 App 时，自动拉起安装器
    DisposableEffect(context) {
        val owner = context as? LifecycleOwner
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                AppUpdateManager.onHostResumed(context)
            }
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose { owner?.lifecycle?.removeObserver(observer) }
    }

    val info = state.info
    if (!state.showDialog || info == null) return

    AlertDialog(
        onDismissRequest = {
            if (state.phase != AppUpdateManager.Phase.Downloading) {
                AppUpdateManager.dismissDialog()
            }
        },
        title = {
            Text(
                text = when (state.phase) {
                    AppUpdateManager.Phase.Downloading -> "正在下载更新"
                    AppUpdateManager.Phase.ReadyToInstall ->
                        if (state.needsInstallPermission) "需要安装权限" else "安装包已就绪"
                    AppUpdateManager.Phase.Error -> "更新失败"
                    else -> "发现新版本 ${info.tagName}"
                },
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                val sizeLabel = if (info.sizeBytes > 0L) " · 约 ${fmtUpdateBytes(info.sizeBytes)}" else ""
                Text(
                    text = "当前 v${BuildConfig.VERSION_NAME} → 新版 ${info.tagName}$sizeLabel",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(10.dp))

                when (state.phase) {
                    AppUpdateManager.Phase.Downloading -> {
                        if (state.totalBytes > 0L) {
                            LinearProgressIndicator(
                                progress = { state.progress },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(6.dp))
                            val pct = (state.progress * 100).toInt()
                            Text(
                                text = "${fmtUpdateBytes(state.downloadedBytes)} / ${fmtUpdateBytes(state.totalBytes)} ($pct%)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "已下载 ${fmtUpdateBytes(state.downloadedBytes)}…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    AppUpdateManager.Phase.ReadyToInstall -> {
                        Text(
                            text = if (state.needsInstallPermission) {
                                "系统需要开启「允许安装来自此来源的应用」权限，授权后返回本页面将自动开始安装。"
                            } else {
                                "新版本已下载并校验完成，点击立即安装即可覆盖升级（书架、进度与离线语音包都会保留）。"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }

                    AppUpdateManager.Phase.Error -> {
                        Text(
                            text = state.error ?: "下载或校验失败，请重试",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    else -> {
                        val notes = info.changelog.ifBlank { "包含体验优化与问题修复。" }
                        Text(
                            text = notes,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 220.dp)
                                .verticalScroll(rememberScrollState()),
                        )
                    }
                }
            }
        },
        confirmButton = {
            when (state.phase) {
                AppUpdateManager.Phase.Downloading -> {
                    TextButton(onClick = { AppUpdateManager.cancelDownload() }) {
                        Text("取消下载")
                    }
                }
                AppUpdateManager.Phase.ReadyToInstall -> {
                    if (state.needsInstallPermission) {
                        TextButton(onClick = { AppUpdateManager.openInstallPermissionSettings(context) }) {
                            Text("前往开启权限")
                        }
                    } else {
                        TextButton(onClick = { AppUpdateManager.installDownloadedApk(context) }) {
                            Text("立即安装")
                        }
                    }
                }
                AppUpdateManager.Phase.Error -> {
                    TextButton(onClick = { AppUpdateManager.startDownload(context) }) {
                        Text("重试下载")
                    }
                }
                else -> {
                    TextButton(onClick = { AppUpdateManager.startDownload(context) }) {
                        Text("立即更新")
                    }
                }
            }
        },
        dismissButton = {
            if (state.phase != AppUpdateManager.Phase.Downloading) {
                TextButton(onClick = { AppUpdateManager.dismissDialog() }) {
                    Text(
                        when (state.phase) {
                            AppUpdateManager.Phase.ReadyToInstall -> "稍后安装"
                            AppUpdateManager.Phase.Error -> "取消"
                            else -> "暂不更新"
                        }
                    )
                }
            }
        },
    )
}
