@file:OptIn(kotlinx.coroutines.FlowPreview::class)

package com.github.maplesukid.lreader.hearbook

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.debounce

@Composable
internal fun ReadingEmptyHint() {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            Icons.AutoMirrored.Rounded.MenuBook, null,
            Modifier.size(44.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
        )
        Spacer(Modifier.height(12.dp))
        Text(
            "还没有在读的书",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "去「书架」里选一本，或导入一个 TXT",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun ShelfPane(
    books: List<BookMeta>,
    hint: String,
    voiceLabel: String,
    /** 导入中：(已导入章数, 总章数)；null = 没在导入 */
    importing: Pair<Int, Int>? = null,
    onCancelImport: () -> Unit = {},
    footer: @Composable () -> Unit = {},
    lastReadOf: (String) -> Pair<Int, Int>? = { null },
    coverPathOf: (String) -> String? = { null },
    onOpen: (BookMeta) -> Unit,
    onContinue: (BookMeta) -> Unit,
    onPickCover: (BookMeta) -> Unit,
    onImport: () -> Unit,
    onImportBatch: () -> Unit = {},
    onSettings: () -> Unit,
    onRename: (BookMeta) -> Unit,
    onClearAudio: (BookMeta) -> Unit,
    onDelete: (BookMeta) -> Unit,
    onScriptCycle: (BookMeta) -> Unit,
    onOpenTab: (BookMeta, Int) -> Unit,
    onOpenDetail: (BookMeta) -> Unit = {},
    groups: List<String> = emptyList(),
    selectedGroup: String = "",
    onSelectGroup: (String) -> Unit = {},
    onSetGroup: (BookMeta, String) -> Unit = { _, _ -> },
) {
    Column(Modifier.fillMaxSize()) {
        HearTopBar(
            title = "书架",
            subtitle = if (books.isEmpty()) "还没有书" else "共 ${books.size} 本",
            actions = {
                Text(
                    "批量",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onImportBatch)
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                )
                IconButton(onClick = onImport) {
                    Icon(Icons.Rounded.Add, contentDescription = "导入txt")
                }
            }
        )

        val imp = importing
        if (imp != null) {
            // 导入进度 + 取消：大书导入要好几秒，不能干等也没法中断
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "正在导入 ${imp.first}/${imp.second} 章…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "取消",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onCancelImport() }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        } else if (hint.isNotEmpty()) {
            Text(
                hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }

        // 分组过滤：有分组的书才显示 chip 栏；"全部"永远在首位
        if (groups.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PaneTab("全部", selectedGroup.isEmpty()) { onSelectGroup("") }
                for (g in groups) {
                    PaneTab(g, selectedGroup == g) {
                        onSelectGroup(if (selectedGroup == g) "" else g)
                    }
                }
            }
        }

        if (books.isEmpty()) {
            EmptyHint(
                icon = { Icon(Icons.AutoMirrored.Rounded.MenuBook, null, Modifier.size(56.dp)) },
                title = "书架是空的",
                subtitle = "点右上角 + 导入一个 txt，自动分章",
                modifier = Modifier.weight(1f).fillMaxWidth()
            )
        } else {
            // 书架滚动位置：下次回来接着上次的位置，走 AppSettings 单一入口
            val shelfContext = LocalContext.current
            val shelfSettings = remember(shelfContext) { AppSettings.get(shelfContext) }
            val savedShelfScroll by shelfSettings.shelfScroll.collectAsState()
            val shelfState = rememberLazyListState(
                initialFirstVisibleItemIndex = savedShelfScroll
                    .coerceIn(0, (books.size - 1).coerceAtLeast(0))
            )
            LaunchedEffect(shelfState) {
                snapshotFlow { shelfState.firstVisibleItemIndex }
                    .debounce(500)
                    .collect { idx -> shelfSettings.setShelfScroll(idx) }
            }
            // 分组过滤在本层做：调用方只管传全量 books + 当前选中组
            val shown = remember(books, selectedGroup) {
                if (selectedGroup.isEmpty()) books
                else books.filter { it.group == selectedGroup }
            }
            if (shown.isEmpty()) {
                EmptyHint(
                    icon = { Icon(Icons.AutoMirrored.Rounded.MenuBook, null, Modifier.size(56.dp)) },
                    title = "这个分组是空的",
                    subtitle = "长按书卡可设置分组",
                    modifier = Modifier.weight(1f).fillMaxWidth()
                )
            } else {
            LazyColumn(
                state = shelfState,
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 12.dp),
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                itemsIndexed(shown, key = { _, b -> b.id }) { _, b ->
                    BookCard(
                        book = b,
                        voiceLabel = voiceLabel,
                        lastRead = lastReadOf(b.id),
                        coverPath = coverPathOf(b.id),
                        groups = groups,
                        onOpen = { onOpen(b) },
                        onContinue = { onContinue(b) },
                        onPickCover = { onPickCover(b) },
                        onRename = { onRename(b) },
                        onClearAudio = { onClearAudio(b) },
                        onDelete = { onDelete(b) },
                        onScriptCycle = { onScriptCycle(b) },
                        onOpenTab = { tab -> onOpenTab(b, tab) },
                        onOpenDetail = { onOpenDetail(b) },
                        onSetGroup = { g -> onSetGroup(b, g) },
                    )
                }
            }
            }
        }

        footer()
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BookCard(
    book: BookMeta,
    voiceLabel: String,
    lastRead: Pair<Int, Int>?,
    coverPath: String?,
    onOpen: () -> Unit,
    onContinue: () -> Unit,
    onRename: () -> Unit,
    onPickCover: () -> Unit,
    onClearAudio: () -> Unit,
    onDelete: () -> Unit,
    onScriptCycle: () -> Unit,
    onOpenTab: (Int) -> Unit,
    groups: List<String> = emptyList(),
    onOpenDetail: () -> Unit = {},
    onSetGroup: (String) -> Unit = {},
) {
    var menu by remember { mutableStateOf(false) }
    // 0 = 无，1 = 清空音频，2 = 删除书
    var confirmAction by remember { mutableStateOf(0) }
    var showGroupDialog by remember(book.id) { mutableStateOf(false) }
    val color = coverColor(book.name)

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            Modifier.fillMaxWidth()
                .combinedClickable(onClick = onOpen, onLongClick = { showGroupDialog = true })
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(width = 54.dp, height = 74.dp)
                    .clip(RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                // 底：首字占位（没封面/加载失败时露出来）
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Brush.linearGradient(listOf(color, color.copy(alpha = 0.72f)))),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        book.name.take(1),
                        color = Color.White,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                // 封面：Coil 负责内存/磁盘两级缓存 + 后台解码，不再手写 LruCache
                if (coverPath != null) {
                    coil3.compose.AsyncImage(
                        model = coverPath,
                        contentDescription = "封面",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    book.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "${book.chapterCount} 章 · 朗读音色 $voiceLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (lastRead != null) {
                // 直接跳回上次阅读位置
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        "继续\n第${lastRead.first + 1}章",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier
                            .clickable { onContinue() }
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                }
                Spacer(Modifier.width(4.dp))
            }
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(
                        Icons.Rounded.MoreVert, contentDescription = "更多",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("书籍详情") },
                        onClick = { menu = false; onOpenDetail() }
                    )
                    DropdownMenuItem(
                        text = { Text(if (book.group.isEmpty()) "设置分组" else "分组：${book.group}") },
                        onClick = { menu = false; showGroupDialog = true }
                    )
                    DropdownMenuItem(
                        text = { Text("标注") },
                        onClick = { menu = false; onOpenTab(1) }
                    )
                    DropdownMenuItem(
                        text = { Text("书签") },
                        onClick = { menu = false; onOpenTab(2) }
                    )
                    DropdownMenuItem(
                        text = { Text("改名") },
                        leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                        onClick = { menu = false; onRename() }
                    )
                    DropdownMenuItem(
                        text = { Text("设置封面") },
                        onClick = { menu = false; onPickCover() }
                    )
                    // 点一次换下一个：原文 → 简体 → 繁体 → 原文
                    DropdownMenuItem(
                        text = { Text("简繁：${ScriptConverter.label(book.script)}") },
                        onClick = { menu = false; onScriptCycle() }
                    )
                    DropdownMenuItem(
                        text = { Text("清空音频") },
                        leadingIcon = { Icon(Icons.Rounded.Refresh, null) },
                        onClick = { menu = false; confirmAction = 1 }
                    )
                    DropdownMenuItem(
                        text = { Text("删除") },
                        leadingIcon = { Icon(Icons.Rounded.Delete, null) },
                        onClick = { menu = false; confirmAction = 2 }
                    )
                }
            }
        }

        if (confirmAction == 1) {
            HearConfirmDialog(
                title = "清空这本书的音频？",
                message = "「${book.name}」已生成的音频会全部删除，书和进度保留。",
                confirmText = "清空",
                onConfirm = { confirmAction = 0; onClearAudio() },
                onDismiss = { confirmAction = 0 }
            )
        }
        if (confirmAction == 2) {
            HearConfirmDialog(
                title = "删除这本书？",
                message = "「${book.name}」及其全部音频、阅读进度都会被删除，不可恢复。",
                confirmText = "删除",
                onConfirm = { confirmAction = 0; onDelete() },
                onDismiss = { confirmAction = 0 }
            )
        }
        if (showGroupDialog) {
            GroupSetDialog(
                bookName = book.name,
                current = book.group,
                groups = groups,
                onDismiss = { showGroupDialog = false },
                onConfirm = { g ->
                    showGroupDialog = false
                    onSetGroup(g)
                },
            )
        }
    }
}

/** 设置分组：输入新分组名，或点已有分组；清空 = 移出分组 */
@Composable
private fun GroupSetDialog(
    bookName: String,
    current: String,
    groups: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var draft by remember(current) { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("设置分组") },
        text = {
            Column {
                Text(
                    "《$bookName》",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text("分组名，留空 = 未分组") },
                    singleLine = true,
                )
                if (groups.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text("已有分组", style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.height(4.dp))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (g in groups) {
                            Text(
                                g,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (g == draft) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .background(
                                        if (g == draft) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.surfaceContainerHighest,
                                        RoundedCornerShape(8.dp)
                                    )
                                    .clickable { draft = g }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(draft.trim()) }) { Text("确定") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

/** 批量导入：多选 txt 逐本提交，逐本显示状态；取消只影响还没开始的书 */
@Composable
internal fun BatchImportDialog(
    queue: BatchQueue,
    running: Boolean,
    onCancelRest: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!running) onDismiss() },
        title = { BatchImportTitle() },
        text = { BatchImportBody(queue) },
        confirmButton = { BatchImportActions(running, onCancelRest, onDismiss) },
    )
}

/**
 * 对话框槽位拆出来：Roborazzi 在 Robolectric 下截不到 Dialog 自带窗口
 * （透明 Activity 根节点是空的），截图用例走 [DialogFrame] 复用同一套槽位，
 * 线上继续走 AlertDialog。
 */
@Composable
internal fun BatchImportTitle() {
    Text("批量导入")
}

@Composable
internal fun BatchImportBody(queue: BatchQueue) {
    if (queue.items.isEmpty()) {
        Text("没有文件。")
    } else {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
            itemsIndexed(queue.items, key = { _, it -> it.key }) { _, item ->
                val statusText = when (item.status) {
                    BatchQueue.Status.IDLE -> "等待中"
                    BatchQueue.Status.GENERATING ->
                        if (item.total > 0) "生成中 ${item.done}/${item.total} 章" else "生成中…"
                    BatchQueue.Status.DONE -> "完成（${item.chapters} 章）"
                    BatchQueue.Status.FAILED -> "失败：${item.error ?: "未知错误"}"
                    BatchQueue.Status.SKIPPED -> "已跳过"
                }
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(
                        item.name,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
internal fun BatchImportActions(
    running: Boolean,
    onCancelRest: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (running) {
        TextButton(onClick = onCancelRest) { Text("取消剩余") }
    } else {
        TextButton(onClick = onDismiss) { Text("关闭") }
    }
}

// =====================================================================
// 目录
// =====================================================================

internal enum class ChapterState { NONE, QUEUED, RUNNING, PARTIAL, DONE, FAILED }

@Composable
internal fun EmptyHint(
    icon: @Composable () -> Unit,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            Modifier
                .size(96.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center
        ) {
            icon()
        }
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(
            subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

