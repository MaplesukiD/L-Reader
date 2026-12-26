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

    var ready by remember { mutableStateOf(DialogClassifierStorage.isReady(context)) }
    var downloading by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var error by remember { mutableStateOf<String?>(null) }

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
                            downloading -> "$packSizeText · 下载中"
                            ready -> "$packSizeText · 已启用"
                            else -> "$packSizeText · 未下载"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "离线识别书中角色、区分旁白与对话并自动判断男女声。未下载时使用内置规则。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (downloading) {
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    }
                    if (error != null) {
                        Text(error!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (ready) {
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
                                            ready = DialogClassifierStorage.isReady(context)
                                            error = null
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
                        } else {
                            Button(
                                enabled = !downloading && !removing,
                                onClick = {
                                    downloading = true
                                    progress = 0f
                                    error = null
                                    scope.launch {
                                        var lastReported = -1f
                                        var lastReportedMs = 0L
                                        val res = DialogClassifierStorage.download(context.applicationContext) { p ->
                                            val now = android.os.SystemClock.elapsedRealtime()
                                            if (p >= 1f || lastReported < 0f || kotlin.math.abs(p - lastReported) >= 0.01f || now - lastReportedMs >= 100L) {
                                                lastReported = p
                                                lastReportedMs = now
                                                progress = p
                                            }
                                        }
                                        downloading = false
                                        if (res.isSuccess) {
                                            val ok = DialogClassifierStorage.isReady(context)
                                            if (ok) vm.applyDialogClassifierChange()
                                            ready = ok
                                        } else {
                                            error = res.exceptionOrNull()?.message ?: "下载失败"
                                        }
                                    }
                                },
                            ) {
                                Icon(Icons.Rounded.Download, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (downloading) "下载中" else "下载")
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
