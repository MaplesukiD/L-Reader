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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import com.github.maplesukid.lreader.core.data.AppSettings
import com.github.maplesukid.lreader.hearbook.audio.SpeakerV5ClusterDecoder
import com.github.maplesukid.lreader.hearbook.session.HearBookViewModel
import com.github.maplesukid.tts.local.DialogClassifierStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * 全局「角色识别模型」管理页（与「离线语音包」严格分离）：
 * 仅维护单一正式版离线模型包（识别角色、区分旁白与对话、自动判断男女声），未下载时使用内置规则。
 * 下载走应用级后台作用域，离开页面/转屏不中断，支持取消后保留 `.part` 断点续传。
 */
@Composable
fun HearBookCharacterModelsScreen() {
    val context = LocalContext.current
    val settings = remember(context) { AppSettings.get(context) }
    val vm: HearBookViewModel = viewModel()
    val scope = rememberCoroutineScope()
    val packSizeText = remember {
        String.format(Locale.ROOT, "%.1f MB", DialogClassifierStorage.TOTAL_PACK_BYTES / 1024.0 / 1024.0)
    }
    val presetId by settings.speakerPreset.collectAsState()
    val activePreset = SpeakerV5ClusterDecoder.Preset.fromId(presetId)
    val dl by DialogClassifierStorage.progress.collectAsState()
    val roleGen by DialogClassifierStorage.generation.collectAsState()

    val ready = remember(roleGen) { DialogClassifierStorage.isReady(context) }
    val hasPartial = remember(roleGen, dl.downloading, dl.downloadedBytes) {
        !ready && DialogClassifierStorage.hasPartialDownload(context)
    }
    var removing by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 92.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "role_model_pack_card") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        "角色识别模型",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        when {
                            dl.downloading -> "$packSizeText · 下载中"
                            ready -> "$packSizeText · 已启用"
                            hasPartial -> "$packSizeText · 已暂停（可断点续传）"
                            else -> "$packSizeText · 未下载"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (ready || dl.downloading) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "离线识别书中角色、区分旁白与对话并自动判断男女声。支持断点续传，离开页面也会继续后台下载。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (dl.downloading) {
                        LinearProgressIndicator(progress = { dl.fraction }, modifier = Modifier.fillMaxWidth())
                        val pct = (dl.fraction * 100).toInt()
                        val doneMb = dl.downloadedBytes / 1024.0 / 1024.0
                        val totalMb = dl.totalBytes / 1024.0 / 1024.0
                        val fileHint = if (dl.currentFile.isNotEmpty()) " · ${dl.currentFile}" else ""
                        Text(
                            String.format(Locale.ROOT, "正在下载 %d%%（%.1f / %.1f MB）%s", pct, doneMb, totalMb, fileHint),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                        )
                    } else {
                        val errMsg = dl.error
                        if (!errMsg.isNullOrEmpty()) {
                            Text(errMsg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        when {
                            dl.downloading -> {
                                OutlinedButton(onClick = { vm.cancelRoleModelsDownload() }) {
                                    Text("取消下载")
                                }
                            }
                            ready -> {
                                OutlinedButton(onClick = {}, enabled = false) { Text("已启用") }
                                TextButton(
                                    enabled = !removing,
                                    onClick = {
                                        removing = true
                                        scope.launch {
                                            try {
                                                vm.beginModelPackTeardown()
                                                withContext(Dispatchers.IO) { DialogClassifierStorage.delete(context) }
                                                vm.applyDialogClassifierChange()
                                            } finally {
                                                removing = false
                                            }
                                        }
                                    },
                                ) {
                                    Icon(Icons.Rounded.Delete, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (removing) "移除中" else "移除", color = MaterialTheme.colorScheme.error)
                                }
                            }
                            else -> {
                                Button(
                                    enabled = !removing,
                                    onClick = { vm.startRoleModelsDownload() },
                                ) {
                                    Icon(Icons.Rounded.Download, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (hasPartial || dl.error != null) "断点续传" else "下载")
                                }
                                if (hasPartial) {
                                    TextButton(
                                        enabled = !removing,
                                        onClick = {
                                            removing = true
                                            scope.launch {
                                                try {
                                                    withContext(Dispatchers.IO) { DialogClassifierStorage.delete(context) }
                                                } finally {
                                                    removing = false
                                                }
                                            }
                                        },
                                    ) {
                                        Icon(Icons.Rounded.Delete, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                                        Spacer(Modifier.width(4.dp))
                                        Text("清理残留", color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "speaker_preset_card") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        "多角色识别档位",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        if (ready) {
                            "当前：${activePreset.label} · 切换后对后续新生成对白即时生效"
                        } else {
                            "下载角色识别模型后生效，可提前选择偏好档位"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
                    )
                    val presets = SpeakerV5ClusterDecoder.Preset.values()
                    presets.forEachIndexed { idx, preset ->
                        if (idx > 0) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            )
                        }
                        val selected = preset == activePreset
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (!selected) {
                                        settings.setSpeakerPreset(preset.id)
                                        vm.onSpeakerPresetChanged(preset.id)
                                    }
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = null,
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = if (preset == SpeakerV5ClusterDecoder.Preset.DEFAULT) {
                                        "${preset.label}（推荐）"
                                    } else {
                                        preset.label
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                )
                                Text(
                                    text = preset.summary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
