package com.github.jing332.tts_server_android.hearbook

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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * 日志页：把 HearBookLog 里的条目按时间倒序铺开。
 * 顶部一条自绘标题栏（标题 + 条数统计 + 清空），下面一行「全部 / 错误」筛选，
 * 再往下是列表，新的在最上面。
 */
@Composable
fun HearBookLogScreen() {
    val entries by HearBookLog.entries.collectAsState()
    val appContextForShare = androidx.compose.ui.platform.LocalContext.current

    // 只看错误
    var onlyError by remember { mutableStateOf(false) }

    val errorCount = entries.count { it.level == HearBookLog.Level.ERROR }
    val shown = if (onlyError) entries.filter { it.level == HearBookLog.Level.ERROR } else entries

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        // ---------------- 标题栏 ----------------
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "日志",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "共 ${entries.size} 条 · $errorCount 条错误",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TextButton(
                onClick = {
                    val ctx = appContextForShare
                    val body = entries.joinToString("\n").let { all ->
                        "===== 听书日志 ${entries.size} 条 =====\n$all"
                    }
                    runCatching {
                        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(android.content.Intent.EXTRA_SUBJECT, "听书日志")
                            putExtra(android.content.Intent.EXTRA_TEXT, body)
                        }
                        ctx.startActivity(
                            android.content.Intent.createChooser(send, "分享日志").apply {
                                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                        )
                    }
                },
                enabled = entries.isNotEmpty()
            ) {
                Text("分享")
            }
            TextButton(
                onClick = { HearBookLog.clear() },
                enabled = entries.isNotEmpty()
            ) {
                Text("清空")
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
        if (shown.isEmpty()) {
            LogEmptyHint(onlyError)
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // time 可能重复（同一毫秒内连续上报），key 用下标更稳
                itemsIndexed(shown, key = { index, _ -> index }) { _, e ->
                    LogRow(e)
                }
                item { Spacer(Modifier.height(12.dp)) }
            }
        }
    }
}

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
// 单条日志
// =====================================================================

@Composable
private fun LogRow(entry: HearBookLog.Entry) {
    val levelColor = levelColorOf(entry.level)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        // Row 默认 Top 对齐：message 换行时时间与标签仍贴在第一行
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
            // 等级色小圆点
            Box(
                Modifier
                    .padding(top = 5.dp)
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(levelColor)
            )
            Spacer(Modifier.width(9.dp))
            Text(
                entry.timeText(),
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(8.dp))
            LogTag(entry.tag, levelColor)
            Spacer(Modifier.width(8.dp))
            Text(
                entry.message,
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun LogTag(tag: String, color: Color) {
    Surface(
        modifier = Modifier.widthIn(max = 96.dp),
        shape = RoundedCornerShape(6.dp),
        color = color.copy(alpha = 0.12f)
    ) {
        Text(
            tag,
            Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun levelColorOf(level: HearBookLog.Level): Color = when (level) {
    HearBookLog.Level.ERROR -> MaterialTheme.colorScheme.error
    HearBookLog.Level.WARN -> MaterialTheme.colorScheme.tertiary
    HearBookLog.Level.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
}

// =====================================================================
// 空态
// =====================================================================

@Composable
private fun LogEmptyHint(onlyError: Boolean) {
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            if (onlyError) "没有错误日志" else "还没有日志",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        Text(
            if (onlyError) "点「全部」看其它日志" else "合成失败、引擎报错、播放出错都会记在这里",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 32.dp)
        )
    }
}
