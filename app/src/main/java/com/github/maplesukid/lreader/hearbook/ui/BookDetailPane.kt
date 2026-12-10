package com.github.maplesukid.lreader.hearbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.github.maplesukid.lreader.hearbook.data.BookMeta
import com.github.maplesukid.lreader.hearbook.data.HearBookRepository
import com.github.maplesukid.lreader.hearbook.data.ScriptConverter

/**
 * 书籍详情页（书架覆盖层）：信息 + 导出 + 分组/封面/清理/删除。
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
    var confirmDelete by remember { mutableStateOf(false) }
    var showGroup by remember { mutableStateOf(false) }
    LaunchedEffect(bookId) {
        book = withContext(Dispatchers.IO) { repo.readMeta(bookId) }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
    ) {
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

        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        b.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(12.dp))
                    if (b.author.isNotBlank()) DetailLine("作者", b.author)
                    DetailLine("字数", "${b.totalChars} 字 · 共 ${b.chapterCount} 章")
                    val volCount = remember(b) {
                        b.chapters.map { it.volume }.filter { it.isNotBlank() }.distinct().size
                    }
                    if (volCount > 0) DetailLine("分卷", "共 $volCount 卷")
                    DetailLine("简繁", ScriptConverter.label(b.script))
                    DetailLine("分组", b.group.ifEmpty { "未分组" }, divider = false)
                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = { onOpen(b.id) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.MenuBook, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("开始阅读")
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(vertical = 4.dp)) {
                    DetailAction(
                        icon = Icons.Rounded.Folder,
                        text = "设置分组（${if (b.group.isEmpty()) "未分组" else b.group}）",
                    ) { showGroup = true }
                    DetailAction(icon = Icons.Rounded.Image, text = "更换封面") { onPickCover(b) }
                    DetailAction(icon = Icons.Rounded.Share, text = "导出纯文本") { onExportTxt(b.id) }
                    DetailAction(icon = Icons.Rounded.Refresh, text = "重新分章") { confirmResplit = true }
                    DetailAction(icon = Icons.Rounded.Refresh, text = "清空已生成音频") { onClearAudio(b) }
                    DetailAction(
                        icon = Icons.Rounded.Delete,
                        text = "删除这本书",
                        danger = true,
                        divider = false,
                    ) { confirmDelete = true }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }

    if (confirmResplit) {
        HearConfirmDialog(
            title = "重新分章？",
            message = "将按默认规则重新切分章节，索引与音频将重建（书本身保留）。",
            confirmText = "重分",
            onConfirm = {
                confirmResplit = false
                onResplit(bookId)
            },
            onDismiss = { confirmResplit = false },
        )
    }
    if (confirmDelete) {
        val b = book
        if (b != null) {
            HearConfirmDialog(
                title = "删除这本书？",
                message = "「${b.name}」及其全部音频、阅读进度都会被删除，不可恢复。",
                confirmText = "删除",
                onConfirm = {
                    confirmDelete = false
                    onDelete(b)
                },
                onDismiss = { confirmDelete = false },
            )
        }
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
private fun DetailLine(label: String, value: String, divider: Boolean = true) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(64.dp),
        )
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
    if (divider) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
}

@Composable
private fun DetailAction(
    icon: ImageVector,
    text: String,
    danger: Boolean = false,
    divider: Boolean = true,
    onClick: () -> Unit,
) {
    val tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = tint)
    }
    if (divider) {
        HorizontalDivider(
            Modifier.padding(horizontal = 16.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        )
    }
}
