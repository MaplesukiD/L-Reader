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
import androidx.compose.runtime.LaunchedEffect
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
import com.github.maplesukid.lreader.core.data.HearBookRepository
import com.github.maplesukid.lreader.hearbook.session.HearBookViewModel
import com.github.maplesukid.tts.local.TtsModelStorage
import com.github.maplesukid.tts.local.TtsModels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 离线语音包下载与音色管理（仅负责 TTS 离线音色，与全局角色识别模型彻底分离）。
 */
@Composable
fun HearBookVoicePacksScreen() {
    val context = LocalContext.current
    val vm: HearBookViewModel = viewModel()
    val repo = remember(context) { HearBookRepository(context) }
    val scope = rememberCoroutineScope()
    val voice by vm.voice.collectAsState()
    val progressMap by TtsModelStorage.progress.collectAsState()
    val gen by TtsModelStorage.generation.collectAsState()
    var mirrorBase by remember { mutableStateOf(TtsModelStorage.MIRROR_MODELSCOPE) }
    val jobs = remember { mutableStateMapOf<String, Job>() }
    var pendingDeleteId by remember { mutableStateOf<String?>(null) }
    var modelAudioBytes by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }

    fun refreshAudioBytes() {
        scope.launch {
            val map = withContext(Dispatchers.IO) {
                TtsModels.all.associate { it.id to repo.modelAudioBytes(it.id) }
            }
            modelAudioBytes = map
        }
    }

    LaunchedEffect(Unit, gen) { refreshAudioBytes() }

    val currentModelId = TtsModels.normalizeId(voice.modelId)

    fun startDownload(modelId: String) {
        val job = TtsModelStorage.startDownload(context.applicationContext, modelId, mirrorBase)
        jobs[modelId] = job
        scope.launch {
            job.join()
            if (!job.isCancelled && TtsModelStorage.isModelReady(context, modelId)) {
                vm.setVoice(modelId, TtsModels.defaultVoiceId(modelId))
            }
            jobs.remove(modelId)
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
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        "下载源设置",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = mirrorBase == TtsModelStorage.MIRROR_MODELSCOPE,
                            onClick = { mirrorBase = TtsModelStorage.MIRROR_MODELSCOPE },
                            label = { Text("阿里云镜像", maxLines = 1) },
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
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "各音色独立下载与保存，可在「清理缓存」中统一清空。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        items(TtsModels.all, key = { it.id }) { m ->
            val isSystem = m.id == TtsModels.SYSTEM
            val ready = remember(gen, m.id) {
                isSystem || TtsModelStorage.isModelReady(context, m.id)
            }
            val bytes = remember(gen, m.id) {
                if (isSystem) 0L else TtsModelStorage.modelBytes(context, m.id)
            }
            val audioBytes = if (isSystem) 0L else (modelAudioBytes[m.id] ?: 0L)
            val dl = if (isSystem) null else TtsModelStorage.progressFor(progressMap, m.id)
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
                            val audioSuffix = if (audioBytes > 0L) {
                                " · 音频 %.1f MB".format(audioBytes / 1024f / 1024f)
                            } else ""
                            val tag = when {
                                isCurrent && isSystem -> "当前使用中 · 免下载"
                                isCurrent -> "当前使用中 · %.1f MB$audioSuffix".format(bytes / 1024f / 1024f)
                                isSystem -> "系统自带 · 0 MB"
                                ready -> "已下载 · %.1f MB$audioSuffix".format(bytes / 1024f / 1024f)
                                audioBytes > 0L -> "未下载 · 约 ${m.sizeMb} MB · 残留音频 %.1f MB".format(audioBytes / 1024f / 1024f)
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
                        } else {
                            val errMsg = dl.error
                            if (!errMsg.isNullOrEmpty()) {
                                Text(
                                    errMsg,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        when {
                            dl?.downloading == true -> {
                                OutlinedButton(onClick = {
                                    TtsModelStorage.cancelDownload(m.id)
                                    jobs.remove(m.id)
                                }) { Text("取消下载") }
                            }
                            ready -> {
                                if (!isCurrent) {
                                    Button(
                                        onClick = {
                                            vm.setVoice(m.id, TtsModels.defaultVoiceId(m.id))
                                        },
                                    ) { Text("设为当前") }
                                } else {
                                    OutlinedButton(onClick = {}, enabled = false) { Text("正在使用") }
                                }
                                if (!isSystem) {
                                    TextButton(onClick = { pendingDeleteId = m.id }) {
                                        Icon(
                                            Icons.Rounded.Delete,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.error,
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text("删除音色", color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                            else -> {
                                Button(onClick = { startDownload(m.id) }) {
                                    Icon(Icons.Rounded.Download, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (dl?.error != null) "断点续传" else "下载音色")
                                }
                                if (bytes > 0L || audioBytes > 0L) {
                                    TextButton(onClick = { pendingDeleteId = m.id }) {
                                        Icon(
                                            Icons.Rounded.Delete,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.error,
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            if (bytes > 0L) "清理残留" else "清理音频",
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val delId = pendingDeleteId
    if (delId != null) {
        val delAudioBytes = modelAudioBytes[delId] ?: 0L
        val msg = if (delAudioBytes > 0L) {
            "将从软件私有缓存删除该音色语音包及已生成的 %.1f MB 章节音频，若当前正在使用则自动切回系统语音兜底。".format(
                delAudioBytes / 1024f / 1024f
            )
        } else {
            "将从软件私有缓存删除该音色语音包文件（含该音色关联的章节音频），若当前正在使用则自动切回系统语音兜底。"
        }
        HearConfirmDialog(
            title = "删除「${TtsModels.shortName(delId)}」？",
            message = msg,
            confirmText = "删除",
            onConfirm = {
                pendingDeleteId = null
                TtsModelStorage.cancelDownload(delId)
                jobs.remove(delId)
                scope.launch {
                    vm.quiesceAudioTasks()
                    withContext(Dispatchers.IO) {
                        TtsModelStorage.deleteModel(context, delId)
                        repo.clearModelAudio(delId)
                    }
                    val nextModel = if (currentModelId == delId) TtsModels.SYSTEM else currentModelId
                    val nextVoice = if (currentModelId == delId) 0 else voice.voiceId
                    val nextMale = if (com.github.maplesukid.lreader.hearbook.audio.HearBookTts.dialogModelFor(voice.dialogVoiceId) == delId) -1 else voice.dialogVoiceId
                    val nextFemale = if (com.github.maplesukid.lreader.hearbook.audio.HearBookTts.dialogModelFor(voice.dialogFemaleVoiceId) == delId) -1 else voice.dialogFemaleVoiceId
                    if (nextModel != currentModelId || nextMale != voice.dialogVoiceId || nextFemale != voice.dialogFemaleVoiceId) {
                        vm.setVoice(nextModel, nextVoice, nextMale, nextFemale)
                    }
                    vm.clearAudioState()
                    refreshAudioBytes()
                }
            },
            onDismiss = { pendingDeleteId = null },
        )
    }
}
