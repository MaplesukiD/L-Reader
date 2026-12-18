package com.github.maplesukid.lreader.hearbook.ui

import android.content.Intent
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.maplesukid.lreader.CrashHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.github.maplesukid.lreader.core.data.AppLog
import com.github.maplesukid.lreader.core.data.HearBookLog

/**
 * 日志页：直接读 [AppLog] 落在 filesDir 的日志文件（不再只读内存缓冲，
 * 进程死过之后内存里的东西就没了，文件还在）。
 * 顶部是「崩溃记录」入口：读 filesDir/crash-last.txt，全文展示 + 复制/分享。
 * 下面一行「全部 / 错误」筛选，再往下是文件行列表，新的在最上面。
 */
@Composable
fun HearBookLogScreen() {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var lines by remember { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var crashText by remember { mutableStateOf<String?>(null) }
    var showCrash by remember { mutableStateOf(false) }

    // 只看错误
    var onlyError by remember { mutableStateOf(false) }

    fun reload() {
        scope.launch {
            loading = true
            val (fileLines, crash) = withContext(Dispatchers.IO) {
                AppLog.pruneIfNeeded(ctx)
                val f = runCatching { AppLog.file(ctx).readLines() }.getOrDefault(emptyList())
                val c = runCatching {
                    File(ctx.filesDir, CrashHandler.CRASH_LAST)
                        .takeIf { it.isFile }
                        ?.readText()
                        ?.takeIf { it.isNotBlank() }
                }.getOrNull()
                f to c
            }
            lines = fileLines.reversed()
            crashText = crash
            loading = false
        }
    }

    LaunchedEffect(Unit) { reload() }

    val errorCount = lines.count { isErrorLine(it) }
    val normalCount = lines.size - errorCount
    val shown = if (onlyError) lines.filter { isErrorLine(it) } else lines

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        // ---------------- 状态统计与分享栏 ----------------
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (loading) "正在读取…"
                else "共 ${lines.size} 行 · $errorCount 条错误" +
                    if (crashText != null) " · 有崩溃记录" else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = {
                    val snapshot = shown.reversed()
                    val levelTag = if (onlyError) "error" else "all"
                    val headerTitle = if (onlyError) {
                        "===== L-Reader 错误日志（共 ${snapshot.size} 行）=====\n"
                    } else {
                        "===== L-Reader 全部日志（共 ${snapshot.size} 行 · $errorCount 条错误）=====\n"
                    }
                    scope.launch {
                        val exported = withContext(Dispatchers.IO) {
                            runCatching {
                                val dir = File(ctx.cacheDir, "export_logs").apply { mkdirs() }
                                // 清理过旧导出文件，避免缓存膨胀
                                dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(10)?.forEach { it.delete() }
                                val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                                val file = File(dir, "lreader_log_${levelTag}_$ts.txt")
                                file.writeText(headerTitle + snapshot.joinToString("\n") + "\n", Charsets.UTF_8)
                                file
                            }.getOrNull()
                        }
                        if (exported == null) {
                            Toast.makeText(ctx, "导出日志文件失败", Toast.LENGTH_SHORT).show()
                            return@launch
                        }
                        runCatching {
                            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", exported)
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, exported.name)
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            ctx.startActivity(
                                Intent.createChooser(send, "导出日志 (${exported.name})").apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                            )
                        }.onFailure {
                            Toast.makeText(ctx, "调起系统分享失败：${it.message}", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                enabled = shown.isNotEmpty()
            ) {
                Text("导出")
            }
            val canClear = if (onlyError) errorCount > 0 else normalCount > 0
            TextButton(
                onClick = {
                    scope.launch {
                        if (onlyError) {
                            withContext(Dispatchers.IO) { AppLog.clearErrors(ctx) }
                            HearBookLog.clearErrors()
                            Toast.makeText(ctx, "已清空错误日志（普通日志已保留）", Toast.LENGTH_SHORT).show()
                        } else {
                            withContext(Dispatchers.IO) { AppLog.clearNormal(ctx) }
                            HearBookLog.clearNormal()
                            Toast.makeText(ctx, "已清空普通日志（错误日志已保留）", Toast.LENGTH_SHORT).show()
                        }
                        reload()
                    }
                },
                enabled = canClear
            ) {
                Text("清空")
            }
        }

        // ---------------- 崩溃记录 ----------------
        val crash = crashText
        if (crash != null) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "上次崩溃记录",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            if (showCrash) "收起" else "查看",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable { showCrash = !showCrash }
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "复制",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable {
                                clipboard.setText(AnnotatedString(crash))
                            }
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "分享",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable {
                                runCatching {
                                    val send = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_SUBJECT, "L-Reader 崩溃记录")
                                        putExtra(Intent.EXTRA_TEXT, crash)
                                    }
                                    ctx.startActivity(
                                        Intent.createChooser(send, "分享崩溃记录").apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                    )
                                }
                            }
                        )
                    }
                    if (showCrash) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            crash,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }

        // ---------------- 筛选 ----------------
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LogFilterChip("全部", selected = !onlyError) { onlyError = false }
            Spacer(Modifier.width(8.dp))
            LogFilterChip("错误", selected = onlyError) { onlyError = true }
        }

        // ---------------- 列表 ----------------
        if (loading) {
            LogEmptyHint("正在读取日志文件…", "")
        } else if (shown.isEmpty()) {
            LogEmptyHint(
                if (onlyError) "没有错误日志" else "还没有日志",
                if (onlyError) "点「全部」看其它日志" else "合成失败、引擎报错、播放出错都会记在这里"
            )
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // 文件行无稳定 id，下标 key 足够（reload 才整体换）
                itemsIndexed(shown, key = { index, _ -> index }) { _, line ->
                    FileLogRow(line)
                }
                item { Spacer(Modifier.height(12.dp)) }
            }
        }
    }
}

/** 错误行启发式：AppLog 格式里 E 级别 + 常见崩溃关键词 */
private fun isErrorLine(line: String): Boolean =
    line.contains(" E ") || line.contains("ERROR") ||
        line.contains("Exception") || line.contains("FATAL") ||
        line.contains("Caused by")

// =====================================================================
// 筛选小胶囊
// =====================================================================

@Composable
private fun LogFilterChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer
        else MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Text(
            text,
            Modifier
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 5.dp),
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer
            else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

// =====================================================================
// 文件行
// =====================================================================

@Composable
private fun FileLogRow(line: String) {
    val error = isErrorLine(line)
    val dot = if (error) MaterialTheme.colorScheme.error
    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
            Box(
                Modifier
                    .padding(top = 5.dp)
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dot)
            )
            Spacer(Modifier.width(9.dp))
            Text(
                line.ifBlank { " " },
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

// =====================================================================
// 空态
// =====================================================================

@Composable
private fun LogEmptyHint(title: String, hint: String) {
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (hint.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 32.dp)
            )
        }
    }
}
