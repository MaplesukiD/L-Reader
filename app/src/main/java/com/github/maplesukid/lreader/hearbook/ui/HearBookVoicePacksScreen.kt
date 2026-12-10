package com.github.maplesukid.lreader.hearbook.ui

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
import com.github.maplesukid.lreader.hearbook.session.HearBookViewModel

/**
 * 离线语音包下载与朗读音色选择（二级页面）：
 * 1. 顶部统一一张「高清中文语音引擎包」下载/更新/清理卡（女青/男青/多角色共用同一份权重与分词词典，下载一次全解锁）；
 * 2. 下方四张音色模式卡片纯粹负责切换朗读声线（系统兜底 / 女青全文 / 男青全文 / 多角色自动配音），避免三卡同时冒进度条的误解。
 */
@Composable
fun HearBookVoicePacksScreen() {
    val context = LocalContext.current
    val vm: HearBookViewModel = viewModel()
    val scope = rememberCoroutineScope()
    val voice by vm.voice.collectAsState()
    val progressMap by TtsModelStorage.progress.collectAsState()
    val gen by TtsModelStorage.generation.collectAsState()
    var mirrorBase by remember { mutableStateOf(TtsModelStorage.MIRROR_MODELSCOPE) }
    var packJob by remember { mutableStateOf<Job?>(null) }
    var pendingDelete by remember { mutableStateOf(false) }

    val packId = TtsModels.MULTI_ROLE
    val packReady = remember(gen) { TtsModelStorage.isModelReady(context, packId) }
    val needDictPatch = remember(gen, packReady) { !packReady && TtsModelStorage.hasCoreWeightsOnly(context, packId) }
    val packBytes = remember(gen) { TtsModelStorage.modelBytes(context, packId) }
    val packDl = TtsModelStorage.progressFor(progressMap, packId)
    val currentModelId = TtsModels.normalizeId(voice.modelId)

    fun startDownloadPack() {
        packJob?.cancel()
        packJob = scope.launch {
            val res = TtsModelStorage.downloadModel(context, packId, mirrorBase)
            if (res.isSuccess && currentModelId == TtsModels.SYSTEM) {
                vm.setVoice(TtsModels.FEMALE_YOUNG, TtsModels.defaultVoiceId(TtsModels.FEMALE_YOUNG), -1)
            }
            packJob = null
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 92.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (packReady) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
                else MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (packReady) Icons.Rounded.CheckCircle else Icons.Rounded.Download,
                            contentDescription = null,
                            tint = if (packReady) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "高清中文离线语音引擎包（Kokoro v1.1）",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            val statusText = when {
                                packReady -> "已完整就绪 · %.1f MB（含中文分词词典）".format(packBytes / 1024f / 1024f)
                                needDictPatch -> "检测到旧版权重，需补全中文分词词典（约 14 MB，断句将显著变自然）"
                                else -> "未下载 · 约 200 MB（一次下载解锁女青 / 男青 / 多角色）"
                            }
                            Text(
                                statusText,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (packReady) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = mirrorBase == TtsModelStorage.MIRROR_MODELSCOPE,
                            onClick = { mirrorBase = TtsModelStorage.MIRROR_MODELSCOPE },
                            label = { Text("阿里云镜像 (推荐)", maxLines = 1) },
                        )
                        FilterChip(
                            selected = mirrorBase == TtsModelStorage.MIRROR_HF,
                            onClick = { mirrorBase = TtsModelStorage.MIRROR_HF },
                            label = { Text("HF 镜像", maxLines = 1) },
                        )
                        FilterChip(
                            selected = mirrorBase == TtsModelStorage.MIRROR_OFFICIAL,
                            onClick = { mirrorBase = TtsModelStorage.MIRROR_OFFICIAL },
                            label = { Text("官方源", maxLines = 1) },
                        )
                    }

                    if (packDl != null) {
                        Spacer(Modifier.height(10.dp))
                        if (packDl.downloading) {
                            LinearProgressIndicator(
                                progress = { packDl.fraction },
                                modifier = Modifier.fillMaxWidth().height(4.dp),
                            )
                            Spacer(Modifier.height(4.dp))
                            val pct = (packDl.fraction * 100).toInt()
                            Text(
                                "正在下载 $pct% · ${packDl.currentFile.substringAfterLast('/')}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                            )
                        } else if (!packDl.error.isNullOrEmpty()) {
                            Text(
                                packDl.error!!,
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
                        when {
                            packDl?.downloading == true -> {
                                OutlinedButton(onClick = {
                                    packJob?.cancel()
                                    packJob = null
                                }) { Text("取消下载") }
                            }
                            packReady -> {
                                OutlinedButton(onClick = {}, enabled = false) { Text("引擎包已就绪") }
                                TextButton(onClick = { pendingDelete = true }) {
                                    Icon(
                                        Icons.Rounded.Delete,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("移除引擎", color = MaterialTheme.colorScheme.error)
                                }
                            }
                            else -> {
                                Button(onClick = { startDownloadPack() }) {
                                    Icon(Icons.Rounded.Download, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        when {
                                            packDl?.error != null -> "断点续传"
                                            needDictPatch -> "补全中文分词词典"
                                            else -> "下载高清语音引擎"
                                        }
                                    )
                                }
                                if (packBytes > 0L) {
                                    TextButton(onClick = { pendingDelete = true }) {
                                        Text("清理残留", color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(4.dp))
                    Text(
                        "模型保存在软件私有缓存内（不建手机外部文件夹），可在「清理缓存」中统一清空。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        items(TtsModels.all, key = { it.id }) { m ->
            val isSystem = m.id == TtsModels.SYSTEM
            val usable = isSystem || packReady
            val isCurrent = currentModelId == m.id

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
                                usable -> "已解锁 · 可直接使用"
                                else -> "需先下载上方高清语音引擎包"
                            }
                            Text(
                                tag,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isCurrent || usable) MaterialTheme.colorScheme.primary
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

                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (usable) {
                            if (!isCurrent) {
                                Button(
                                    onClick = {
                                        val firstVoice = if (isSystem) 0 else TtsModels.defaultVoiceId(m.id)
                                        vm.setVoice(m.id, firstVoice, -1)
                                    },
                                ) { Text("设为当前") }
                            } else {
                                OutlinedButton(onClick = {}, enabled = false) { Text("正在使用") }
                            }
                        } else {
                            OutlinedButton(
                                enabled = packDl?.downloading != true,
                                onClick = { startDownloadPack() },
                            ) {
                                Text(if (packDl?.downloading == true) "上方正在下载引擎…" else "去下载引擎以启用")
                            }
                        }
                    }
                }
            }
        }
    }

    if (pendingDelete) {
        HearConfirmDialog(
            title = "移除高清离线语音包？",
            message = "将从软件私有缓存删除高清语音权重与词典（女青/男青/多角色共用此包），若当前正在使用则自动切回系统语音兜底。",
            confirmText = "移除",
            onConfirm = {
                pendingDelete = false
                packJob?.cancel()
                packJob = null
                TtsModelStorage.deleteModel(context, packId)
                if (currentModelId != TtsModels.SYSTEM) {
                    vm.setVoice(TtsModels.SYSTEM, 0, -1)
                }
            },
            onDismiss = { pendingDelete = false },
        )
    }
}
