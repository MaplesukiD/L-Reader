package com.github.maplesukid.lreader.hearbook.ui

import com.github.maplesukid.lreader.core.data.AppSettings
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.foundation.border
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.github.maplesukid.lreader.core.data.BookMeta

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
    /** 导入中：(已完成数, 总数)；null = 没在导入 */
    importing: Pair<Int, Int>? = null,
    importUnit: String = "章",
    onCancelImport: () -> Unit = {},
    footer: @Composable () -> Unit = {},
    lastReadOf: (String) -> Pair<Int, Int>? = { null },
    coverPathOf: (String) -> String? = { null },
    onOpen: (BookMeta) -> Unit,
    onContinue: (BookMeta) -> Unit,
    onOpenCatalog: (BookMeta) -> Unit = onOpen,
    onPickCover: (BookMeta) -> Unit,
    onImport: () -> Unit,
    onRename: (BookMeta) -> Unit,
    onClearAudio: (BookMeta) -> Unit,
    onDelete: (BookMeta) -> Unit,
    onOpenDetail: (BookMeta) -> Unit = {},
    groups: List<String> = emptyList(),
    selectedGroup: String = "",
    onSelectGroup: (String) -> Unit = {},
    onSetGroup: (BookMeta, String) -> Unit = { _, _ -> },
    selectMode: Boolean = false,
    selectedIds: Map<String, Boolean> = emptyMap(),
    onToggleSelectMode: () -> Unit = {},
    onLongPressBook: (BookMeta) -> Unit = {},
    onSelectBook: (BookMeta) -> Unit = {},
    onSelectAllBooks: (List<BookMeta>) -> Unit = {},
    onDeleteSelected: () -> Unit = {},
) {
    val shown = remember(books, selectedGroup) {
        if (selectedGroup.isEmpty()) books
        else books.filter { it.group == selectedGroup }
    }
    val selectedCount = shown.count { selectedIds[it.id] == true }
    var showAddMenu by remember { mutableStateOf(false) }
    var confirmBatchDelete by remember { mutableStateOf(false) }
    // 默认三列封面墙；右上角可切回单列详情列表
    var gridMode by remember { mutableStateOf(true) }

    Column(Modifier.fillMaxSize()) {
        if (selectMode) {
            HearTopBar(
                title = "已选 $selectedCount 本",
                onBack = onToggleSelectMode,
                actions = {
                    TextButton(onClick = { onSelectAllBooks(shown) }) {
                        Text(if (selectedCount == shown.size && shown.isNotEmpty()) "取消全选" else "全选")
                    }
                    TextButton(
                        enabled = selectedCount > 0,
                        onClick = { confirmBatchDelete = true },
                    ) {
                        Text(
                            "删除",
                            color = if (selectedCount > 0) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        )
                    }
                }
            )
        } else {
            HearTopBar(
                title = "书架",
                subtitle = if (books.isEmpty()) "还没有书" else "共 ${books.size} 本",
                actions = {
                    IconButton(onClick = { gridMode = !gridMode }) {
                        Icon(
                            if (gridMode) Icons.AutoMirrored.Rounded.List else Icons.Rounded.GridView,
                            contentDescription = if (gridMode) "切换列表" else "切换网格",
                        )
                    }
                    Box {
                        IconButton(onClick = { showAddMenu = true }) {
                            Icon(Icons.Rounded.Add, contentDescription = "添加书籍")
                        }
                        DropdownMenu(
                            expanded = showAddMenu,
                            onDismissRequest = { showAddMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("导入 TXT 书籍") },
                                leadingIcon = { Icon(Icons.Rounded.Add, null) },
                                onClick = { showAddMenu = false; onImport() },
                            )
                            if (books.isNotEmpty()) {
                                DropdownMenuItem(
                                    text = { Text("多选管理") },
                                    leadingIcon = { Icon(Icons.Rounded.CheckBox, null) },
                                    onClick = { showAddMenu = false; onToggleSelectMode() },
                                )
                            }
                        }
                    }
                }
            )
        }

        val imp = importing
        if (imp != null) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "正在导入 ${imp.first}/${imp.second} $importUnit…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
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
            }
        } else if (hint.isNotEmpty()) {
            Text(
                hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }

        // 分组过滤：有分组的书才显示 chip 栏
        if (groups.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = selectedGroup.isEmpty(),
                    onClick = { onSelectGroup("") },
                    label = { Text("全部") },
                )
                for (g in groups) {
                    FilterChip(
                        selected = selectedGroup == g,
                        onClick = { onSelectGroup(if (selectedGroup == g) "" else g) },
                        label = { Text(g) },
                    )
                }
            }
        }

        if (books.isEmpty()) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.MenuBook,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                    modifier = Modifier.size(56.dp),
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    "开始你的本地阅读",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "支持 TXT 自动分章与离线听书，长按文件可多选批量导入",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Spacer(Modifier.height(20.dp))
                androidx.compose.material3.Button(
                    onClick = onImport,
                    enabled = importing == null,
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("导入第一本书")
                }
            }
        } else {
            val shelfContext = LocalContext.current
            val shelfSettings = remember(shelfContext) { AppSettings.get(shelfContext) }
            val savedShelfScroll by shelfSettings.shelfScroll.collectAsState()
            if (shown.isEmpty()) {
                EmptyHint(
                    icon = { Icon(Icons.AutoMirrored.Rounded.MenuBook, null, Modifier.size(52.dp)) },
                    title = "这个分组是空的",
                    subtitle = "切换「全部」或从其他分组移入",
                    modifier = Modifier.weight(1f).fillMaxWidth()
                )
            } else if (gridMode) {
                val gridState = rememberLazyGridState()
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 84.dp),
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    gridItemsIndexed(shown, key = { _, b -> b.id }) { _, b ->
                        BookGridCard(
                            book = b,
                            coverPath = coverPathOf(b.id),
                            lastRead = lastReadOf(b.id),
                            selectMode = selectMode,
                            selected = selectedIds[b.id] == true,
                            onOpen = { if (selectMode) onSelectBook(b) else onOpen(b) },
                            onLongClick = {
                                if (!selectMode) onLongPressBook(b) else onSelectBook(b)
                            },
                        )
                    }
                }
            } else {
                val shelfState = rememberLazyListState(
                    initialFirstVisibleItemIndex = savedShelfScroll
                        .coerceIn(0, (books.size - 1).coerceAtLeast(0))
                )
                LaunchedEffect(shelfState) {
                    snapshotFlow { shelfState.firstVisibleItemIndex }
                        .debounce(500)
                        .collect { idx -> shelfSettings.setShelfScroll(idx) }
                }
                LazyColumn(
                    state = shelfState,
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 84.dp),
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    itemsIndexed(shown, key = { _, b -> b.id }) { _, b ->
                        BookCard(
                            book = b,
                            lastRead = lastReadOf(b.id),
                            coverPath = coverPathOf(b.id),
                            groups = groups,
                            selectMode = selectMode,
                            selected = selectedIds[b.id] == true,
                            onOpen = { if (selectMode) onSelectBook(b) else onOpen(b) },
                            onLongClick = {
                                if (!selectMode) onLongPressBook(b) else onSelectBook(b)
                            },
                            onContinue = { onContinue(b) },
                            onOpenCatalog = { onOpenCatalog(b) },
                            onPickCover = { onPickCover(b) },
                            onRename = { onRename(b) },
                            onClearAudio = { onClearAudio(b) },
                            onDelete = { onDelete(b) },
                            onOpenDetail = { onOpenDetail(b) },
                            onSetGroup = { g -> onSetGroup(b, g) },
                        )
                    }
                }
            }
        }

        if (confirmBatchDelete) {
            HearConfirmDialog(
                title = "删除选中的 $selectedCount 本书？",
                message = "书籍正文、全部生成音频与阅读进度都会被删除，不可恢复。",
                confirmText = "删除",
                onConfirm = {
                    confirmBatchDelete = false
                    onDeleteSelected()
                },
                onDismiss = { confirmBatchDelete = false },
            )
        }

        footer()
    }
}

/** 书架网格卡：封面墙用，只留封面 + 书名 + 进度；点按/长按/多选行为与列表卡一致 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BookGridCard(
    book: BookMeta,
    coverPath: String?,
    lastRead: Pair<Int, Int>?,
    selectMode: Boolean,
    selected: Boolean,
    onOpen: () -> Unit,
    onLongClick: () -> Unit,
) {
    val color = coverColor(book.name)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(onClick = onOpen, onLongClick = onLongClick),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(3f / 4f)
                .clip(RoundedCornerShape(10.dp))
                .background(Brush.linearGradient(listOf(color, color.copy(alpha = 0.72f)))),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                book.name.take(1),
                color = Color.White,
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
            )
            if (coverPath != null) {
                coil3.compose.AsyncImage(
                    model = coverPath,
                    contentDescription = "封面",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (selectMode) {
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(
                            if (selected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surfaceContainerHighest
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (selected) {
                        Icon(
                            Icons.Rounded.Check, null,
                            Modifier.size(13.dp),
                            tint = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            book.name,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val totalCh = book.chapterCount.coerceAtLeast(1)
        val pct = if (lastRead != null) (((lastRead.first + 1) * 100f) / totalCh).toInt().coerceIn(1, 100) else 0
        Text(
            if (lastRead != null) "已读 $pct%" else "未开始",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BookCard(
    book: BookMeta,
    lastRead: Pair<Int, Int>?,
    coverPath: String?,
    onOpen: () -> Unit,
    onContinue: () -> Unit,
    onRename: () -> Unit,
    onPickCover: () -> Unit,
    onClearAudio: () -> Unit,
    onDelete: () -> Unit,
    onOpenCatalog: () -> Unit = onOpen,
    groups: List<String> = emptyList(),
    selectMode: Boolean = false,
    selected: Boolean = false,
    onLongClick: () -> Unit = {},
    onOpenDetail: () -> Unit = {},
    onSetGroup: (String) -> Unit = {},
) {
    var menu by remember(book.id) { mutableStateOf(false) }
    // 0 = 无，1 = 清空音频，2 = 删除书
    var confirmAction by remember(book.id) { mutableStateOf(0) }
    var showGroupDialog by remember(book.id) { mutableStateOf(false) }
    val color = coverColor(book.name)

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            else MaterialTheme.colorScheme.surfaceContainerLow
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onOpen, onLongClick = onLongClick)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selectMode) {
                Box(
                    Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(
                            if (selected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surfaceContainerHighest
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (selected) {
                        Icon(
                            Icons.Rounded.Check, null,
                            Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
            }

            Box(
                Modifier
                    .size(width = 52.dp, height = 72.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .border(
                        0.5.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                        RoundedCornerShape(8.dp),
                    ),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Brush.linearGradient(listOf(color, color.copy(alpha = 0.72f)))),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        book.name.take(1),
                        color = Color.White,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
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
                val totalCh = book.chapterCount.coerceAtLeast(1)
                val pct = if (lastRead != null) (((lastRead.first + 1) * 100f) / totalCh).toInt().coerceIn(1, 100) else 0
                val progressText = if (lastRead != null) {
                    "已读 $pct% · 第 ${lastRead.first + 1}/${book.chapterCount} 章"
                } else {
                    "共 ${book.chapterCount} 章 · 未开始"
                }
                Text(
                    if (book.group.isNotEmpty()) "$progressText · ${book.group}" else progressText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (lastRead != null) {
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { (lastRead.first + 1).toFloat() / totalCh },
                        modifier = Modifier
                            .fillMaxWidth(0.7f)
                            .height(2.5.dp)
                            .clip(RoundedCornerShape(2.dp)),
                    )
                }
            }
            if (!selectMode) {
                Box {
                    IconButton(onClick = { menu = true }) {
                        Icon(
                            Icons.Rounded.MoreVert, contentDescription = "更多操作",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("查看目录") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.List, null) },
                            onClick = { menu = false; onOpenCatalog() }
                        )
                        DropdownMenuItem(
                            text = { Text("书籍详情") },
                            leadingIcon = { Icon(Icons.Rounded.Info, null) },
                            onClick = { menu = false; onOpenDetail() }
                        )
                        DropdownMenuItem(
                            text = { Text(if (book.group.isEmpty()) "设置分组" else "分组：${book.group}") },
                            leadingIcon = { Icon(Icons.Rounded.Folder, null) },
                            onClick = { menu = false; showGroupDialog = true }
                        )
                        DropdownMenuItem(
                            text = { Text("改名") },
                            leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                            onClick = { menu = false; onRename() }
                        )
                        DropdownMenuItem(
                            text = { Text("更换封面") },
                            leadingIcon = { Icon(Icons.Rounded.Image, null) },
                            onClick = { menu = false; onPickCover() }
                        )
                        DropdownMenuItem(
                            text = { Text("清空音频") },
                            leadingIcon = { Icon(Icons.Rounded.Refresh, null) },
                            onClick = { menu = false; confirmAction = 1 }
                        )
                        DropdownMenuItem(
                            text = { Text("删除书籍", color = MaterialTheme.colorScheme.error) },
                            leadingIcon = {
                                Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error)
                            },
                            onClick = { menu = false; confirmAction = 2 }
                        )
                    }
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
                            FilterChip(
                                selected = g == draft,
                                onClick = { draft = g },
                                label = { Text(g) },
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

