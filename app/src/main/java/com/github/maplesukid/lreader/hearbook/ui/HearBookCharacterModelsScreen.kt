package com.github.maplesukid.lreader.hearbook.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.maplesukid.lreader.hearbook.session.HearBookViewModel
import com.github.maplesukid.tts.local.DialogClassifierStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 全局「角色识别模型」管理页（与「离线语音包」彻底分离）：
 * - 对白识别模型：标准版 / 实验版，彼此物理隔离、互斥启用，均未下载时使用内置规则；
 * - 角色名增强：独立可选组件，可与任意对白识别模型配合使用，未下载时使用内置规则建表。
 */
@Composable
fun HearBookCharacterModelsScreen() {
    val context = LocalContext.current
    val vm: HearBookViewModel = viewModel()
    val scope = rememberCoroutineScope()

    var v1Ready by remember { mutableStateOf(DialogClassifierStorage.isReady(context)) }
    var v1Downloading by remember { mutableStateOf(false) }
    var v1Progress by remember { mutableFloatStateOf(0f) }
    var v1Error by remember { mutableStateOf<String?>(null) }

    var v2Ready by remember { mutableStateOf(DialogClassifierStorage.isStage1V2Ready(context)) }
    var useExperimental by remember { mutableStateOf(vm.isStage1V2Enabled()) }
    var v2Downloading by remember { mutableStateOf(false) }
    var v2Progress by remember { mutableFloatStateOf(0f) }
    var v2Error by remember { mutableStateOf<String?>(null) }

    var enhReady by remember { mutableStateOf(DialogClassifierStorage.isM1NerReady(context)) }
    var enhDownloading by remember { mutableStateOf(false) }
    var enhProgress by remember { mutableFloatStateOf(0f) }
    var enhError by remember { mutableStateOf<String?>(null) }

    val activeDialogMode = when {
        useExperimental && v2Ready -> "experimental"
        v1Ready -> "standard"
        else -> "builtin"
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 92.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "dialog_model_card") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        "对白识别模型",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "分辨旁白与对话并定位说话人，全局生效。同时仅启用一个版本，未下载时使用内置规则。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    DialogModelOptionRow(
                        title = "标准版",
                        status = when {
                            activeDialogMode == "standard" -> "10.1 MB · 当前使用中"
                            v1Ready -> "10.1 MB · 已下载"
                            else -> "10.1 MB · 未下载"
                        },
                        selected = activeDialogMode == "standard",
                        ready = v1Ready,
                        highlighted = activeDialogMode == "standard",
                        downloading = v1Downloading,
                        progress = v1Progress,
                        error = v1Error,
                        primaryDownload = true,
                        onSelect = {
                            useExperimental = false
                            vm.setStage1V2Enabled(false)
                        },
                        onDownload = {
                            v1Downloading = true
                            v1Progress = 0f
                            v1Error = null
                            scope.launch {
                                val res = DialogClassifierStorage.download(context.applicationContext) { v1Progress = it }
                                v1Downloading = false
                                if (res.isSuccess) {
                                    v1Ready = DialogClassifierStorage.isReady(context)
                                    if (v1Ready) vm.onDialogClassifierChanged()
                                } else {
                                    v1Error = res.exceptionOrNull()?.message ?: "下载失败"
                                }
                            }
                        },
                        onRemove = {
                            scope.launch {
                                vm.quiesceAudioTasks()
                                withContext(Dispatchers.IO) { DialogClassifierStorage.deleteStage1V1(context) }
                                vm.onDialogClassifierChanged()
                                v1Ready = false
                                v1Error = null
                            }
                        },
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    DialogModelOptionRow(
                        title = "实验版",
                        status = when {
                            activeDialogMode == "experimental" -> "10.1 MB · 当前使用中"
                            v2Ready -> "10.1 MB · 已下载"
                            else -> "10.1 MB · 未下载"
                        },
                        selected = activeDialogMode == "experimental",
                        ready = v2Ready,
                        highlighted = activeDialogMode == "experimental",
                        downloading = v2Downloading,
                        progress = v2Progress,
                        error = v2Error,
                        primaryDownload = false,
                        onSelect = {
                            useExperimental = true
                            vm.setStage1V2Enabled(true)
                        },
                        onDownload = {
                            v2Downloading = true
                            v2Progress = 0f
                            v2Error = null
                            scope.launch {
                                val res = DialogClassifierStorage.downloadStage1V2(context.applicationContext) { v2Progress = it }
                                v2Downloading = false
                                if (res.isSuccess) {
                                    v2Ready = DialogClassifierStorage.isStage1V2Ready(context)
                                    if (v2Ready && useExperimental) vm.onDialogClassifierChanged()
                                } else {
                                    v2Error = res.exceptionOrNull()?.message ?: "下载失败"
                                }
                            }
                        },
                        onRemove = {
                            scope.launch {
                                vm.quiesceAudioTasks()
                                useExperimental = false
                                vm.setStage1V2Enabled(false)
                                withContext(Dispatchers.IO) { DialogClassifierStorage.deleteStage1V2(context) }
                                vm.onDialogClassifierChanged()
                                v2Ready = false
                                v2Error = null
                            }
                        },
                    )

                    if (activeDialogMode == "builtin") {
                        Text(
                            "当前使用内置规则识别",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                }
            }
        }

        item(key = "character_enhancer_card") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        "角色名增强",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        if (enhReady) "10.1 MB · 已启用" else "10.1 MB · 未下载",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (enhReady) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "扫描正文提取角色名单，支持外文名、绰号与冷门姓氏，减少误收普通词。可配合上方任意版本使用，未下载时使用内置规则建表。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (enhDownloading) {
                        LinearProgressIndicator(progress = { enhProgress }, modifier = Modifier.fillMaxWidth())
                    }
                    if (enhError != null) {
                        Text(enhError!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (enhReady) {
                            OutlinedButton(onClick = {}, enabled = false) { Text("已启用") }
                            TextButton(onClick = {
                                scope.launch {
                                    vm.pauseFullBookCharacterScan()
                                    withContext(Dispatchers.IO) { DialogClassifierStorage.deleteM1Ner(context) }
                                    enhReady = false
                                    enhError = null
                                }
                            }) {
                                Icon(Icons.Rounded.Delete, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                                Spacer(Modifier.width(4.dp))
                                Text("移除", color = MaterialTheme.colorScheme.error)
                            }
                        } else {
                            Button(
                                enabled = !enhDownloading,
                                onClick = {
                                    enhDownloading = true
                                    enhProgress = 0f
                                    enhError = null
                                    scope.launch {
                                        val res = DialogClassifierStorage.downloadM1Ner(context.applicationContext) { enhProgress = it }
                                        enhDownloading = false
                                        if (res.isSuccess) {
                                            enhReady = DialogClassifierStorage.isM1NerReady(context)
                                        } else {
                                            enhError = res.exceptionOrNull()?.message ?: "下载失败"
                                        }
                                    }
                                },
                            ) {
                                Icon(Icons.Rounded.Download, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (enhDownloading) "下载中" else "下载")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DialogModelOptionRow(
    title: String,
    status: String,
    selected: Boolean,
    ready: Boolean,
    highlighted: Boolean,
    downloading: Boolean,
    progress: Float,
    error: String?,
    primaryDownload: Boolean,
    onSelect: () -> Unit,
    onDownload: () -> Unit,
    onRemove: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = ready, onClick = onSelect),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, enabled = ready, onClick = onSelect)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(
                    status,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (ready) {
                TextButton(onClick = onRemove) {
                    Text("移除", color = MaterialTheme.colorScheme.error)
                }
            } else if (primaryDownload) {
                Button(enabled = !downloading, onClick = onDownload) {
                    Text(if (downloading) "下载中" else "下载")
                }
            } else {
                OutlinedButton(enabled = !downloading, onClick = onDownload) {
                    Text(if (downloading) "下载中" else "下载")
                }
            }
        }
        if (downloading) {
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        }
        if (error != null) {
            Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}
