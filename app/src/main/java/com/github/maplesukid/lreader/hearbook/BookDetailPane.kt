package com.github.maplesukid.lreader.hearbook

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 书籍详情页（书架覆盖层）：信息 + 重新分章 + 导出 txt + 分组/封面/清理/删除。
 * 重新分章会整体重写章节 + 重建索引 + 清空音频与旧进度，操作前二次确认。
 */
@Composable
fun BookDetailPane(
    bookId: String,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    onResplit: (String) -> Unit,
    onExportTxt: (String) -> Unit,
    onSetGroup: (String, String) -> Unit,
    onPickCover: (BookMeta) -> Unit,
    onClearAudio: (BookMeta) -> Unit,
    onDelete: (BookMeta) -> Unit,
) {
    val context = LocalContext.current
    val repo = remember(context) { HearBookRepository(context) }
    var book by remember(bookId) { mutableStateOf<BookMeta?>(null) }
    var confirmResplit by remember { mutableStateOf(false) }
    var showGroup by remember { mutableStateOf(false) }
    LaunchedEffect(bookId) {
        book = withContext(Dispatchers.IO) { repo.readMeta(bookId) }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        HearTopBar(title = "书籍详情", onBack = onBack)
        val b = book
        if (b == null) {
            Text(
                "正在读取…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(20.dp),
            )
            return@Column
        }
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text(
                b.name,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(8.dp))
            if (b.author.isNotBlank()) DetailLine("作者", b.author)
            DetailLine("字数", "${b.totalChars} 字 · 共 ${b.chapterCount} 章")
            val volCount = remember(b) { b.chapters.map { it.volume }.filter { it.isNotBlank() }.distinct().size }
            if (volCount > 0) DetailLine("分卷", "共 $volCount 卷")
            DetailLine("简繁", ScriptConverter.label(b.script))
            DetailLine("分组", b.group.ifEmpty { "未分组" })
            Spacer(Modifier.height(12.dp))
            DetailAction("打开阅读") { onOpen(b.id) }
            DetailAction("重新分章（章节/索引/音频全部重建）") { confirmResplit = true }
            DetailAction("分组：${if (b.group.isEmpty()) "未分组" else b.group}") {
                showGroup = true
            }
            DetailAction("导出纯文本") { onExportTxt(b.id) }
            DetailAction("换封面") { onPickCover(b) }
            DetailAction("清空音频") { onClearAudio(b) }
            DetailAction("删除这本书", danger = true) { onDelete(b) }
            Spacer(Modifier.height(16.dp))
        }
    }
    if (confirmResplit) {
        HearConfirmDialog(
            title = "重新分章？",
            message = "将按当前规则重切全部章节，索引重建，音频与旧阅读进度清空（书本身保留）。",
            confirmText = "重分",
            onConfirm = {
                confirmResplit = false
                onResplit(bookId)
            },
            onDismiss = { confirmResplit = false },
        )
    }
    if (showGroup) {
        var draft by remember(bookId) { mutableStateOf(book?.group.orEmpty()) }
        AlertDialog(
            onDismissRequest = { showGroup = false },
            title = { Text("设置分组") },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text("分组名，留空 = 未分组") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showGroup = false
                    onSetGroup(bookId, draft.trim())
                    book = book?.copy(group = draft.trim())
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showGroup = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(72.dp),
        )
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
}

@Composable
private fun DetailAction(text: String, danger: Boolean = false, onClick: () -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
    )
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
}
