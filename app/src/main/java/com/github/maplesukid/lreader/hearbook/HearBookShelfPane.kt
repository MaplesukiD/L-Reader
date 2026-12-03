@file:OptIn(kotlinx.coroutines.FlowPreview::class)

package com.github.maplesukid.lreader.hearbook

import android.Manifest
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.Image
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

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
    onSettings: () -> Unit,
    onRename: (BookMeta) -> Unit,
    onClearAudio: (BookMeta) -> Unit,
    onDelete: (BookMeta) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        HearTopBar(
            title = "书架",
            subtitle = if (books.isEmpty()) "还没有书" else "共 ${books.size} 本",
            actions = {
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

        if (books.isEmpty()) {
            EmptyHint(
                icon = { Icon(Icons.AutoMirrored.Rounded.MenuBook, null, Modifier.size(56.dp)) },
                title = "书架是空的",
                subtitle = "点右上角 + 导入一个 txt，自动分章",
                modifier = Modifier.weight(1f).fillMaxWidth()
            )
        } else {
            // 书架滚动位置：下次回来接着上次的位置
            val shelfPreference = LocalContext.current
                .getSharedPreferences("hearbook_progress", android.content.Context.MODE_PRIVATE)
            val shelfState = rememberLazyListState(
                initialFirstVisibleItemIndex = shelfPreference.getInt("shelf_scroll", 0)
                    .coerceIn(0, (books.size - 1).coerceAtLeast(0))
            )
            LaunchedEffect(shelfState) {
                snapshotFlow { shelfState.firstVisibleItemIndex }
                    .debounce(500)
                    .collect { idx -> shelfPreference.edit().putInt("shelf_scroll", idx).apply() }
            }
            LazyColumn(
                state = shelfState,
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 12.dp),
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                itemsIndexed(books, key = { _, b -> b.id }) { _, b ->
                    BookCard(
                        book = b,
                        lastRead = lastReadOf(b.id),
                        coverPath = coverPathOf(b.id),
                        onOpen = { onOpen(b) },
                        onContinue = { onContinue(b) },
                        onPickCover = { onPickCover(b) },
                        onRename = { onRename(b) },
                        onClearAudio = { onClearAudio(b) },
                        onDelete = { onDelete(b) },
                    )
                }
            }
        }

        footer()
    }
}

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
) {
    var menu by remember { mutableStateOf(false) }
    // 0 = 无，1 = 清空音频，2 = 删除书
    var confirmAction by remember { mutableStateOf(0) }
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
                .clickable(onClick = onOpen)
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val coverBmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(
                initialValue = null,
                key1 = coverPath
            ) {
                val p = coverPath
                if (p == null) {
                    value = null
                    return@produceState
                }
                coverCache.get(p)?.let {
                    value = it.asImageBitmap()
                    return@produceState
                }
                val bmp = withContext(Dispatchers.IO) {
                    runCatching { android.graphics.BitmapFactory.decodeFile(p) }.getOrNull()
                }
                if (bmp != null) coverCache.put(p, bmp)
                value = bmp?.asImageBitmap()
            }
            Box(
                Modifier
                    .size(width = 54.dp, height = 74.dp)
                    .clip(RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                val cover = coverBmp
                if (cover != null) {
                    Image(
                        bitmap = cover,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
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
                    "${book.chapters.size} 章 · 朗读音色 ${HearBookSession.voiceLabel}",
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
                        text = { Text("改名") },
                        leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                        onClick = { menu = false; onRename() }
                    )
                    DropdownMenuItem(
                        text = { Text("设置封面") },
                        onClick = { menu = false; onPickCover() }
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
    modifier: Modifier = Modifier.fillMaxSize(),
) {
    Column(
        modifier,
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

