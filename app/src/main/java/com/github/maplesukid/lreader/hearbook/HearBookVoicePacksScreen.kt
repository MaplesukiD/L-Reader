package com.github.maplesukid.lreader.hearbook

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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
import com.github.maplesukid.tts.local.TtsModelStorage
import com.github.maplesukid.tts.local.TtsModels
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 离线语音包下载与管理（二级页面）：
 * 支持 1. 系统兜底（免下载） 2. 女青全文 3. 男青全文 4. 多角色自动配音。
 * 模型全部保存在软件私有存储目录内（不写入外部物理文件夹），支持国内镜像与断点续传。
 */
@Composable
fun HearBookVoicePacksScreen() {
    val context = LocalContext.current
    val vm: HearBookViewModel = viewModel()
    val scope = rememberCoroutineScope()
    val voice by vm.voice.collectAsState()
    val progressMap by TtsModelStorage.progress.collectAsState()
    val gen by TtsModelStorage.generation.collectAsState()
    var mirrorBase by remember { mutableStateOf(TtsModelStorage.MIRROR_HF) }
    val jobs = remember { mutableStateMapOf<String, Job>() }
    var pendingDelete by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text(
                        "下载源（镜像加速）",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = mirrorBase == TtsModelStorage.MIRROR_HF,
                            onClick = { mirrorBase = TtsModelStorage.MIRROR_HF },
                            label = { Text("国内镜像 hf-mirror（推荐）") },
                        )
                        FilterChip(
                            selected = mirrorBase == TtsModelStorage.MIRROR_OFFICIAL,
                            onClick = { mirrorBase = TtsModelStorage.MIRROR_OFFICIAL },
                            label = { Text("HuggingFace 源站") },
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "离线语音包仅保存在本软件私有缓存目录中，不生成外部物理文件夹；可在「清理缓存」中统一清空。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        items(TtsModels.all, key = { it.id }) { m ->
            val ready = remember(m.id, gen) { TtsModelStorage.isModelReady(context, m.id) }
            val diskBytes = remember(m.id, gen) { TtsModelStorage.modelBytes(context, m.id) }
            val dl = progressMap[m.id]
            val isCurrent = TtsModels.normalizeId(voice.modelId) == m.id
            val isSystem = m.id == TtsModels.SYSTEM

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (isCurrent) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                else MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (isCurrent) Icons.Rounded.CheckCircle else Icons.Rounded.RecordVoiceOver,
                            contentDescription = null,
                            tint = if (isCurrent) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                m.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            val tag = when {
                                isCurrent -> "当前使用中"
                                isSystem -> "系统自带 · 免下载"
                                ready -> "已下载 · %.1f MB".format(diskBytes / 1024f / 1024f)
                                else -> "未下载 · 约 ${m.sizeMb} MB"
                            }
                            Text(
                                tag,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isCurrent || ready) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    if (m.summary.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            m.summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    if (dl != null) {
                        Spacer(Modifier.height(10.dp))
                        if (dl.downloading) {
                            LinearProgressIndicator(
                                progress = { dl.fraction },
                                modifier = Modifier.fillMaxWidth().height(4.dp),
                            )
                            Spacer(Modifier.height(4.dp))
                            val pct = (dl.fraction * 100).toInt()
                            Text(
                                "正在下载 $pct% · ${dl.currentFile.substringAfterLast('/')}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                            )
                        } else if (!dl.error.isNullOrEmpty()) {
                            Text(
                                dl.error!!,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (isSystem || ready) {
                            if (!isCurrent) {
                                Button(
                                    onClick = {
                                        val firstVoice = if (isSystem) 0 else m.voices.firstOrNull()?.id ?: 0
                                        vm.setVoice(m.id, firstVoice, -1)
                                    },
                                ) { Text("设为当前") }
                            } else {
                                OutlinedButton(onClick = {}, enabled = false) { Text("正在使用") }
                            }
                            if (!isSystem) {
                                TextButton(onClick = { pendingDelete = m.id }) {
                                    Icon(
                                        Icons.Rounded.Delete,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("移除模型", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        } else if (dl?.downloading == true) {
                            OutlinedButton(
                                onClick = {
                                    jobs.remove(m.id)?.cancel()
                                }
                            ) { Text("取消下载") }
                        } else {
                            Button(
                                onClick = {
                                    jobs[m.id]?.cancel()
                                    jobs[m.id] = scope.launch {
                                        val res = TtsModelStorage.downloadModel(context, m.id, mirrorBase)
                                        if (res.isSuccess) {
                                            val firstVoice = m.voices.firstOrNull()?.id ?: 0
                                            vm.setVoice(m.id, firstVoice, -1)
                                        }
                                        jobs.remove(m.id)
                                    }
                                }
                            ) {
                                Icon(Icons.Rounded.Download, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (dl?.error != null) "断点续传" else "下载语音包")
                            }
                        }
                    }
                }
            }
        }
    }

    val delId = pendingDelete
    if (delId != null) {
        val info = TtsModels.byId(delId)
        HearConfirmDialog(
            title = "移除「${info.name}」？",
            message = "将从软件私有缓存删除该离线语音包（释放约 ${info.sizeMb} MB 空间），若当前正在使用则自动切回系统语音兜底。",
            confirmText = "移除",
            onConfirm = {
                pendingDelete = null
                if (TtsModels.normalizeId(voice.modelId) == delId) {
                    vm.setVoice(TtsModels.SYSTEM, 0, -1)
                }
                TtsModelStorage.deleteModel(context, delId)
            },
            onDismiss = { pendingDelete = null },
        )
    }
}
