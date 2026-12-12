package com.github.maplesukid.lreader.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.github.maplesukid.lreader.core.tts.api.PackProgress
import com.github.maplesukid.lreader.core.tts.api.TtsModels

data class VoicePackInfo(
    val modelId: String,
    val name: String,
    val summary: String,
    val sizeMb: Int,
    val ready: Boolean,
    val modelBytes: Long,
    val audioBytes: Long,
)

data class CachedAudioEntry(
    val bookId: String,
    val bookTitle: String,
    val chapter: Int,
    val chapterTitle: String,
    val count: Int,
    val bytes: Long,
)

internal fun fmtBytesMb(b: Long): String =
    if (b <= 0L) "0 MB" else String.format(java.util.Locale.ROOT, "%.1f MB", b / 1024f / 1024f)

@Composable
internal fun VoicePacksDialog(
    currentModelId: String,
    packs: List<VoicePackInfo>,
    progressMap: Map<String, PackProgress>,
    onSelectModel: (String) -> Unit,
    onDownloadModel: (String) -> Unit,
    onCancelDownload: (String) -> Unit,
    onDeleteVoiceAndAudio: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var pendingDeleteId by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("离线语音包管理") },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(packs, key = { it.modelId }) { pack ->
                    val isSystem = pack.modelId == TtsModels.SYSTEM
                    val isCurrent = currentModelId == pack.modelId ||
                        (currentModelId.isBlank() && isSystem)
                    val dl = if (isSystem) null else progressMap[pack.modelId]

                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text(pack.name, fontWeight = FontWeight.SemiBold)
                        val status = when {
                            isCurrent && isSystem -> "当前使用中 · 免下载"
                            isCurrent -> "当前使用中 · ${fmtBytesMb(pack.modelBytes)}" +
                                if (pack.audioBytes > 0L) " · 音频 ${fmtBytesMb(pack.audioBytes)}" else ""
                            isSystem -> "系统自带 · 0 MB"
                            pack.ready -> "已下载 · ${fmtBytesMb(pack.modelBytes)}" +
                                if (pack.audioBytes > 0L) " · 音频 ${fmtBytesMb(pack.audioBytes)}" else ""
                            pack.audioBytes > 0L -> "未下载 · 约 ${pack.sizeMb} MB · 残留音频 ${fmtBytesMb(pack.audioBytes)}"
                            else -> "未下载 · 约 ${pack.sizeMb} MB"
                        }
                        Text(
                            status,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (pack.summary.isNotEmpty()) {
                            Text(
                                pack.summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (dl?.downloading == true) {
                            Spacer(Modifier.height(4.dp))
                            LinearProgressIndicator(
                                progress = { dl.fraction },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                "正在下载 ${(dl.fraction * 100).toInt()}%",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        } else if (!dl?.error.isNullOrEmpty()) {
                            Text(
                                dl?.error.orEmpty(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            when {
                                dl?.downloading == true -> {
                                    TextButton(onClick = { onCancelDownload(pack.modelId) }) {
                                        Text("取消下载")
                                    }
                                }
                                pack.ready -> {
                                    if (!isCurrent) {
                                        TextButton(onClick = { onSelectModel(pack.modelId) }) {
                                            Text("设为当前")
                                        }
                                    }
                                    if (!isSystem) {
                                        TextButton(onClick = { pendingDeleteId = pack.modelId }) {
                                            Text("删除音色", color = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                                else -> {
                                    TextButton(onClick = { onDownloadModel(pack.modelId) }) {
                                        Text("下载音色")
                                    }
                                    if (pack.modelBytes > 0L || pack.audioBytes > 0L) {
                                        TextButton(onClick = { pendingDeleteId = pack.modelId }) {
                                            Text(
                                                if (pack.modelBytes > 0L) "清理残留" else "清理音频",
                                                color = MaterialTheme.colorScheme.error,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )

    pendingDeleteId?.let { delId ->
        val pack = packs.firstOrNull { it.modelId == delId }
        val audioText = if ((pack?.audioBytes ?: 0L) > 0L) {
            "及已生成的 ${fmtBytesMb(pack?.audioBytes ?: 0L)} 章节音频"
        } else {
            "（含该音色关联的章节音频）"
        }
        AlertDialog(
            onDismissRequest = { pendingDeleteId = null },
            title = { Text("删除「${pack?.name?.substringBefore(" ·") ?: delId}」？") },
            text = {
                Text("将从软件私有缓存删除该音色语音包${audioText}，若当前正在使用则自动切回系统语音兜底。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteId = null
                        onDeleteVoiceAndAudio(delId)
                    },
                ) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingDeleteId = null }) { Text("取消") } },
        )
    }
}

@Composable
internal fun ClearCacheDialog(
    audioBytes: Long,
    modelBytes: Long,
    onClearAudioOnly: () -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("确认清理软件缓存？") },
        text = {
            Column {
                Text(
                    "下载的离线语音包与生成的章节音频均保存在本软件私有缓存目录中。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Text("• 章节音频缓存：${fmtBytesMb(audioBytes)}")
                Text("• 已下载语音包：${fmtBytesMb(modelBytes)}")
                if (modelBytes > 0L) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "注意：若一并清理语音包，之后使用需要重新下载。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            if (modelBytes > 0L) {
                TextButton(onClick = onClearAll) {
                    Text("全部清理(含语音包)", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) { Text("取消") }
                if (audioBytes > 0L) {
                    TextButton(onClick = onClearAudioOnly) { Text("仅清音频") }
                }
            }
        },
    )
}

@Composable
internal fun ChapterAudioDialog(
    items: List<CachedAudioEntry>,
    onRefresh: () -> Unit,
    onDeleteChapter: (String, Int) -> Unit,
    onClearAllAudio: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("章节音频管理") },
        text = {
            Column {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "共 ${items.size} 章 · ${fmtBytesMb(items.sumOf { it.bytes })}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row {
                        TextButton(onClick = onRefresh) { Text("刷新") }
                        if (items.isNotEmpty()) {
                            TextButton(onClick = onClearAllAudio) {
                                Text("清空全部", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
                if (items.isEmpty()) {
                    Text("暂无已缓存章节音频", style = MaterialTheme.typography.bodySmall)
                } else {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                        items(items, key = { "${it.bookId}_${it.chapter}" }) { entry ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(entry.bookTitle, style = MaterialTheme.typography.labelSmall)
                                    Text(
                                        "${entry.chapterTitle} (${entry.count}段 · ${fmtBytesMb(entry.bytes)})",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                TextButton(onClick = { onDeleteChapter(entry.bookId, entry.chapter) }) {
                                    Text("删除", color = MaterialTheme.colorScheme.error)
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
internal fun LogsDialog(
    lines: List<String>,
    onRefresh: () -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("运行日志") },
        text = {
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onRefresh) { Text("刷新") }
                    TextButton(onClick = onClear) { Text("清空") }
                }
                if (lines.isEmpty()) {
                    Text("暂无日志", style = MaterialTheme.typography.bodySmall)
                } else {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                        items(lines) { line ->
                            Text(line, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}
