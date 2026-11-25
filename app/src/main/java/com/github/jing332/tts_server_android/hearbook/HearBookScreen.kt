package com.github.jing332.tts_server_android.hearbook

import android.Manifest
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.MenuBook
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

private val SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)

/** 0.75x / 1.0x / 1.25x / 1.5x / 2.0x */
private fun speedText(v: Float): String = "${((v * 100).toInt() / 100.0)}x"

private val COVER_COLORS = listOf(
    Color(0xFF6D8B74), Color(0xFF9A7B4F), Color(0xFF7A6C9D),
    Color(0xFF4F7C9A), Color(0xFFA6706C), Color(0xFF5F7A6B),
    Color(0xFF8A6D8B), Color(0xFF6B7F8C),
)

private fun coverColor(name: String): Color =
    COVER_COLORS[abs(name.hashCode()) % COVER_COLORS.size]

/** 封面位图缓存：滚动书架时不用反复解码 */
private val coverCache = android.util.LruCache<String, android.graphics.Bitmap>(8)

private fun fmt(ms: Int): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return "%02d:%02d".format(total / 60, total % 60)
}

// ---------------- 阅读外观 ----------------

private data class ReadPalette(val name: String, val bg: Color, val text: Color, val sub: Color)

private val READ_THEMES = listOf(
    ReadPalette("纸白", Color(0xFFFAFAF7), Color(0xFF1F1F1F), Color(0xFF8A8A85)),
    ReadPalette("护眼", Color(0xFFF2E9D8), Color(0xFF3B3326), Color(0xFF8C8271)),
    ReadPalette("夜间", Color(0xFF15171A), Color(0xFFC9CDD4), Color(0xFF767C85)),
)

private val READ_FONTS = listOf(
    "默认" to FontFamily.Default,
    "衬线" to FontFamily.Serif,
    "等宽" to FontFamily.Monospace,
)

/**
 * 听书页 v7
 * - 正文点一下 = 呼出上拉抽屉（播放控制 + 阅读设置），长按某句才"从这句播"
 * - 所有页面底部都有迷你播放条，随时能停
 * - 目录长按进多选，章节右侧直接显示百分比和完成标记
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HearBookScreen(
    tab: Int = 0,
    onOpenSub: (Int) -> Unit = {},
    onSwitchTab: (Int) -> Unit = {},
) {
    val context = LocalContext.current
    remember { HearBookSession.init(context) }

    val book by HearBookSession.book.collectAsState()
    val reader by HearBookSession.reader.collectAsState()
    val play by HearBookSession.play.collectAsState()
    // 开书直达某章时，别先闪一下目录
    val openingChapter by HearBookSession.openingChapter.collectAsState()
    val tasks by HearBookSession.tasks.collectAsState()
    val readySet by HearBookSession.ready.collectAsState()
    val status by HearBookSession.status.collectAsState()

    val repo = remember { HearBookRepository(context) }
    val progress = remember { HearBookProgress(context) }
    val scope = rememberCoroutineScope()

    var hearMode by remember { mutableStateOf(HearBookSession.hearModeSession) }
    var bgPlay by remember { mutableStateOf(progress.bgPlay()) }
    var books by remember { mutableStateOf<List<BookMeta>>(emptyList()) }
    var toast by remember { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }
    var showEnginePicker by remember { mutableStateOf(false) }
    var selectMode by remember { mutableStateOf(false) }
    val selected = remember { mutableStateMapOf<Int, Boolean>() }
    var renameTarget by remember { mutableStateOf<BookMeta?>(null) }
    var renameText by remember { mutableStateOf("") }

    fun reloadBooks() {
        scope.launch(Dispatchers.IO) {
            val list = repo.books()
            withContext(Dispatchers.Main) { books = list }
        }
    }

    LaunchedEffect(Unit) { reloadBooks() }

    // 离开听书页（切到别的 tab / 退出）立刻停声。
    // 只有 App 退到后台（组合没销毁）时才继续播，那种情况由通知栏控制。
    // 阅读页是否真的可见（底栏只有 0=书架 / 2=设置，没有 tab==1）
    val readerVisible = tab != 2 && book != null && reader != null

    DisposableEffect(readerVisible) {
        onDispose {
            // 从阅读页切走：只暂停并记下"是切页导致的暂停"
            // 从其他页切走：直接暂停，不需要回来续播
            if (readerVisible) HearBookSession.pauseForLeave() else HearBookSession.pause()
        }
    }

    // 回到阅读页：如果上次是切页暂停的，从原位置无缝继续
    LaunchedEffect(readerVisible) {
        if (readerVisible) HearBookSession.resumeAfterLeave()
    }

    // 回到这个页面时重新扫一遍磁盘，刷新"已生成"标记
    LaunchedEffect(Unit) {
        runCatching { HearBookSession.refreshChapters() }
        // 朗读选项：跳过括号内容
        runCatching { HearBookTts.skipBrackets = progress.skipBrackets() }
    }

    // 返回键：正文 → 目录 → 书架，不退出 App
    androidx.activity.compose.BackHandler(enabled = reader != null || book != null) {
        if (reader != null) HearBookSession.closeReader()
        else HearBookSession.backToShelf()
    }

    val notifPerm = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    var pendingCover by remember { mutableStateOf<BookMeta?>(null) }
    val pickCover = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        val b = pendingCover
        pendingCover = null
        if (uri != null && b != null) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    // 先读尺寸算出采样率，避免把 12MP 原图整个读进内存
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    context.contentResolver.openInputStream(uri)?.use {
                        android.graphics.BitmapFactory.decodeStream(it, null, bounds)
                    }
                    val maxSide = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
                    var sample = 1
                    while (maxSide / sample > 640) sample *= 2

                    val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                    val bmp = context.contentResolver.openInputStream(uri)?.use {
                        android.graphics.BitmapFactory.decodeStream(it, null, opts)
                    }
                    if (bmp != null) {
                        repo.coverFile(b.id).outputStream().use { out ->
                            bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out)
                        }
                        bmp.recycle()
                    }
                }
                withContext(Dispatchers.Main) { reloadBooks() }
            }
        }
    }

    val pickTxt = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            try {
                val tmp = File(context.cacheDir, "import_${System.currentTimeMillis()}.txt")
                context.contentResolver.openInputStream(uri)?.use { ins ->
                    tmp.outputStream().use { ins.copyTo(it) }
                }
                val name = bookNameFromUri(uri) ?: tmp.nameWithoutExtension
                val ttsId = HearBookSession.engines().firstOrNull()?.id ?: 0L
                val meta = repo.importTxt(tmp, name, ttsId, progress.groupSize())
                tmp.delete()
                HearBookLog.info("导入", "「${meta.name}」${meta.chapters.size} 章")
                withContext(Dispatchers.Main) {
                    toast = "已导入「${meta.name}」共 ${meta.chapters.size} 章"
                    reloadBooks()
                    HearBookSession.openBook(meta.id)
                }
            } catch (e: Exception) {
                HearBookLog.error("导入", e.message ?: "未知错误")
                withContext(Dispatchers.Main) { toast = "导入失败：${e.message}" }
            }
        }
    }

    val hint = if (toast.isNotEmpty()) toast else status
    val showMini = play.chapter >= 0

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        when (tab) {
            // ---------------- 设置 ----------------
            2 -> HearBookSettingsPane(
                hearMode = hearMode,
                bgPlay = bgPlay,
                onHearMode = {
                    hearMode = it
                    HearBookSession.hearModeSession = it
                    HearBookSession.setHearMode(it)
                },
                onBgPlay = { on ->
                    bgPlay = on
                    HearBookSession.setBgPlay(on)
                    if (on && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        runCatching { notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS) }
                    }
                },
                onOpenSub = onOpenSub,
            )

            // ---------------- 书架（内部再进目录 / 正文）----------------
            else -> when {
            // 没打开书 = 书架
            book == null -> {
                // 一次性 stat 出所有封面路径，别在 item 里每帧查文件
                val coverPaths = remember(books) {
                    books.associate { b ->
                        b.id to repo.coverFile(b.id).takeIf { it.exists() }?.absolutePath
                    }
                }
                ShelfPane(
                // 最近阅读的排前面；没打开过的保持导入顺序（稳定排序）
                books = remember(books) {
                    books.sortedWith(
                        compareByDescending<BookMeta> { progress.lastOpenAt(it.id) }
                    )
                },
                hint = hint,
                footer = {
                    // 迷你播放条已移除
                },
                onOpen = { b ->
                    toast = ""
                    progress.touchBook(b.id)
                    // 点书 = 进目录，不再直接跳正文
                    HearBookSession.openBook(b.id)
                },
                onContinue = { b ->
                    toast = ""
                    progress.touchBook(b.id)
                    // 旁边的「继续」= 直接回到上次读到的地方
                    val last = progress.textProgress(b.id)
                    if (last != null) {
                        HearBookSession.openBookChapter(b.id, last.first)
                    } else {
                        HearBookSession.openBook(b.id)
                    }
                },
                lastReadOf = { id -> progress.textProgress(id) },
                coverPathOf = { id -> coverPaths[id] },
                onPickCover = { b ->
                    pendingCover = b
                    pickCover.launch("image/*")
                },
                onImport = { pickTxt.launch("text/plain") },
                onSettings = { onSwitchTab(com.github.jing332.tts_server_android.compose.PagerDestination.Settings.index) },
                onRename = { b ->
                    renameTarget = b
                    renameText = b.name
                },
                onClearAudio = { b ->
                    scope.launch(Dispatchers.IO) {
                        repo.clearAudio(b.id)
                        withContext(Dispatchers.Main) {
                            reloadBooks()
                            toast = "已清掉「${b.name}」的音频"
                        }
                    }
                },
                onDelete = { b ->
                    scope.launch(Dispatchers.IO) {
                        repo.deleteBook(b.id)
                        progress.clearBook(b.id)
                        val list = repo.books()
                        withContext(Dispatchers.Main) {
                            books = list
                            toast = "已删除「${b.name}」"
                        }
                    }
                },
            )
            }

            // ---------------- 阅读（目录 / 正文）----------------
            else -> when {
            reader == null && openingChapter -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        "正在打开…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            reader == null -> {
                val b = book
                if (b == null) ReadingEmptyHint()
                else {
                    val engineLabel = remember(b.ttsId) { HearBookSession.engineName(b.ttsId) }
                    ChapterPane(
                        book = b,
                        engineLabel = engineLabel,
                        tasks = tasks,
                        readySet = readySet,
                        hearMode = hearMode,
                        hint = hint,
                        selectMode = selectMode,
                        selected = selected,
                        textProgress = progress.textProgress(b.id),
                        percentOf = { ch -> progress.chapterPercent(b.id, ch) },
                        playingChapter = play.chapter,
                        footer = {
                            // 迷你播放条已移除
                        },
                        onBack = {
                            if (selectMode) {
                                // 多选时返回 = 退出多选
                                selectMode = false
                                selected.clear()
                            } else {
                                HearBookSession.backToShelf()
                                toast = ""
                                reloadBooks()
                                onSwitchTab(0)
                            }
                        },
                        onSettings = { onSwitchTab(com.github.jing332.tts_server_android.compose.PagerDestination.Settings.index) },
                        onEngineClick = { showEnginePicker = true },
                        onOpenChapter = { ci ->
                            toast = ""
                            HearBookSession.openChapter(ci)
                        },
                        onContinue = { ci ->
                            toast = ""
                            HearBookSession.openChapter(ci)
                        },
                        onLongPressChapter = { ci ->
                            selectMode = true
                            selected[ci] = true
                        },
                        onToggleSelectMode = {
                            selectMode = !selectMode
                            if (!selectMode) selected.clear()
                        },
                        onToggleSelectAll = {
                            if (selected.size == b.chapters.size) selected.clear()
                            else b.chapters.forEach { selected[it.index] = true }
                        },
                        onSelect = { ci ->
                            if (selected[ci] == true) selected.remove(ci) else selected[ci] = true
                        },
                        onGenerateSelected = {
                            HearBookSession.batchChapters(selected.keys.toList())
                            selected.clear()
                            selectMode = false
                        },
                        onGenerateRest = {
                            HearBookSession.batchChapters(
                                b.chapters.filter { !readySet.contains(it.index) }.map { it.index }
                            )
                        },
                        onStop = { HearBookSession.cancelBatch() },
                    )
                }
            }

            // ---------------- 阅读 ----------------
            else -> {
                val r = reader
                if (r != null) {
                    ReaderPane(
                        reader = r,
                        play = play,
                        hint = hint,
                        hearMode = hearMode,
                        bookId = book?.id ?: "",
                        progress = progress,
                        onBack = { HearBookSession.closeReader() },
                        onSettings = { },
                        onHearMode = {
                            hearMode = it
                            HearBookSession.hearModeSession = it
                            HearBookSession.setHearMode(it)
                        },
                    )
                }
            }
            }
            }
        }
    }

    // ---------------- 设置面板 ----------------
    if (showSettings) {
        HearBookSettingsSheet(
            hearMode = hearMode,
            bgPlay = bgPlay,
            onDismiss = { showSettings = false },
            onHearMode = {
                hearMode = it
                HearBookSession.hearModeSession = it
                HearBookSession.setHearMode(it)
            },
            onBgPlay = { on ->
                bgPlay = on
                HearBookSession.setBgPlay(on)
                if (on && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    runCatching { notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS) }
                }
            },
        )
    }

    // ---------------- 引擎选择 ----------------
    if (showEnginePicker) {
        val engines = remember { HearBookSession.engines() }
        AlertDialog(
            onDismissRequest = { showEnginePicker = false },
            title = { Text("听书引擎") },
            text = {
                Column {
                    if (engines.isEmpty()) {
                        Text("还没有启用的引擎。\n先到【系统TTS】添加一个（手机本地引擎或 Edge 插件）并打开启用。")
                    } else {
                        engines.forEach { e ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        showEnginePicker = false
                                        HearBookSession.setEngine(e.id)
                                    }
                                    .padding(horizontal = 4.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Rounded.Headphones, null,
                                    Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(e.displayName, Modifier.weight(1f))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showEnginePicker = false }) { Text("关闭") }
            }
        )
    }

    // ---------------- 改名 ----------------
    renameTarget?.let { b ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("改名") },
            text = {
                TextField(value = renameText, onValueChange = { renameText = it }, singleLine = true)
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = renameText.trim()
                    renameTarget = null
                    if (name.isNotEmpty()) {
                        scope.launch(Dispatchers.IO) {
                            repo.renameBook(b.id, name)
                            val list = repo.books()
                            withContext(Dispatchers.Main) {
                                books = list
                                HearBookSession.refreshBooksOnly()
                            }
                        }
                    }
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("取消") }
            }
        )
    }
}

// =====================================================================
// 通用组件
// =====================================================================

@Composable
private fun ReadingEmptyHint() {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            Icons.Rounded.MenuBook, null,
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
private fun HearTopBar(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = if (onBack != null) 4.dp else 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) {
                Icon(Icons.Rounded.KeyboardArrowLeft, contentDescription = "返回")
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        actions()
    }
}

/** 全局迷你播放条 */
@Composable
private fun MiniPlayerBar(
    play: HearBookSession.PlayState,
    modifier: Modifier = Modifier,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onStop: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(18.dp),
        tonalElevation = 6.dp,
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpen)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(34.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.Headphones, null,
                    Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (play.playing) "正在播放" else "已暂停",
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1
                )
                Text(
                    "${if (play.totalGroups > 0) play.generated * 100 / play.totalGroups else 0}% · 已暂停可继续",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            IconButton(onClick = onToggle) {
                Icon(
                    if (play.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = "播放暂停"
                )
            }
            IconButton(onClick = onStop) {
                Icon(
                    Icons.Rounded.Stop, contentDescription = "停止",
                    Modifier.size(20.dp)
                )
            }
        }
    }
}

// =====================================================================
// 书架
// =====================================================================

@Composable
private fun ShelfPane(
    books: List<BookMeta>,
    hint: String,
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

        if (hint.isNotEmpty()) {
            Text(
                hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }

        if (books.isEmpty()) {
            EmptyHint(
                icon = { Icon(Icons.Rounded.MenuBook, null, Modifier.size(56.dp)) },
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
private fun BookCard(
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
                    "${book.chapters.size} 章 · " + if (book.ttsId > 0) "已配引擎" else "未配引擎",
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

private enum class ChapterState { NONE, QUEUED, RUNNING, PARTIAL, DONE, FAILED }

@Composable
private fun ChapterPane(
    book: BookMeta,
    engineLabel: String,
    tasks: Map<Int, HearBookSession.ChapterTask>,
    readySet: Set<Int>,
    hearMode: Boolean,
    hint: String,
    selectMode: Boolean,
    selected: Map<Int, Boolean>,
    textProgress: Pair<Int, Int>?,
    percentOf: (Int) -> Int,
    playingChapter: Int,
    footer: @Composable () -> Unit = {},
    onBack: () -> Unit,
    onSettings: () -> Unit,
    onEngineClick: () -> Unit,
    onOpenChapter: (Int) -> Unit,
    onContinue: (Int) -> Unit,
    onLongPressChapter: (Int) -> Unit,
    onToggleSelectMode: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onSelect: (Int) -> Unit,
    onGenerateSelected: () -> Unit,
    onGenerateRest: () -> Unit,
    onStop: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        HearTopBar(
            title = book.name,
            subtitle = "共 ${book.chapters.size} 章",
            onBack = onBack,
            actions = {
            }
        )

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.secondaryContainer
            ) {
                Row(
                    Modifier.clickable(onClick = onEngineClick).padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Rounded.Headphones, null,
                        Modifier.size(15.dp),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        engineLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            if (textProgress != null) {
                Text(
                    "上次读到第 ${textProgress.first + 1} 章",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onContinue(textProgress.first) }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                )
            }
        }

        if (hint.isNotEmpty()) {
            Text(
                hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }

        // 章内阅读百分比只算一次（原来放在每行的 lambda 里，滚动时每帧读一次 SP）
        val chapterPercents: List<Int> = remember(book.id, textProgress, tasks) {
            book.chapters.map { c ->
                when {
                    textProgress == null -> 0
                    c.index < textProgress.first -> 100
                    c.index == textProgress.first -> percentOf(c.index).coerceAtLeast(1)
                    else -> 0
                }
            }
        }

        val chapterListState = rememberLazyListState()
        // 进目录：瞬间定位到当前章，不要"从第 1 章滚过来"
        LaunchedEffect(book.id) {
            val target = textProgress?.first
                ?: playingChapter.takeIf { it >= 0 }
                ?: return@LaunchedEffect
            runCatching { chapterListState.scrollToItem(target.coerceAtLeast(0)) }
        }
        // 朗读切章才做平滑跟随（第一次不算）
        var lastFollowedChapter by remember { mutableStateOf(-1) }
        LaunchedEffect(playingChapter) {
            if (playingChapter < 0) return@LaunchedEffect
            if (lastFollowedChapter == -1) {
                lastFollowedChapter = playingChapter
                return@LaunchedEffect
            }
            if (playingChapter == lastFollowedChapter) return@LaunchedEffect
            lastFollowedChapter = playingChapter
            runCatching { chapterListState.animateScrollToItem(playingChapter) }
        }

        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            state = chapterListState,
            contentPadding = PaddingValues(bottom = 12.dp)
        ) {
            itemsIndexed(book.chapters, key = { _, c -> c.index }) { pos, c ->
                val task = tasks[c.index]
                val isReady = readySet.contains(c.index)
                val total = if (task != null && task.total > 0) task.total else c.groupCount
                val done = task?.done ?: if (isReady) total else 0
                val state = when {
                    !hearMode -> ChapterState.NONE
                    task?.state == HearBookSession.TaskState.FAILED -> ChapterState.FAILED
                    isReady -> ChapterState.DONE
                    task?.state == HearBookSession.TaskState.RUNNING -> ChapterState.RUNNING
                    task?.state == HearBookSession.TaskState.QUEUED -> ChapterState.QUEUED
                    done > 0 -> ChapterState.PARTIAL
                    else -> ChapterState.NONE
                }

                ChapterRow(
                    index = pos + 1,
                    title = c.title,
                    state = state,
                    done = done,
                    total = total,
                    highlight = textProgress?.first == c.index,
                    playing = playingChapter == c.index,
                    readPercent = chapterPercents.getOrElse(pos) { 0 },
                    selectMode = selectMode,
                    selected = selected[c.index] == true,
                    onClick = { if (selectMode) onSelect(c.index) else onOpenChapter(c.index) },
                    onLongClick = { if (!selectMode) onLongPressChapter(c.index) },
                )
            }
        }

        // 底部批量条：多选时一定要出现，否则没法退出
        if (hearMode || selectMode) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 3.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!selectMode) {
                        BottomAction("多选", onToggleSelectMode)
                        BottomAction("生成全部未完", onGenerateRest)
                        Spacer(Modifier.weight(1f))
                        BottomAction("停止", onStop)
                    } else {
                        BottomAction("取消", onToggleSelectMode)
                        BottomAction("全选", onToggleSelectAll)
                        Spacer(Modifier.weight(1f))
                        BottomAction("生成选中(${selected.size})", onGenerateSelected, primary = true)
                    }
                }
            }
        }

        footer()
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChapterRow(
    index: Int,
    title: String,
    state: ChapterState,
    done: Int,
    total: Int,
    highlight: Boolean,
    playing: Boolean,
    readPercent: Int,
    selectMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(
                when {
                    playing -> MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                    highlight -> MaterialTheme.colorScheme.primary.copy(alpha = 0.04f)
                    else -> Color.Transparent
                }
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selectMode) {
            Box(
                Modifier
                    .size(20.dp)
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
        } else {
            Text(
                "$index",
                Modifier.width(32.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (playing || highlight) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (readPercent > 0) {
                Spacer(Modifier.height(3.dp))
                Text(
                    if (readPercent >= 100) "已读 100%" else "已读 $readPercent%",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (readPercent >= 100) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (state == ChapterState.RUNNING || state == ChapterState.PARTIAL ||
                state == ChapterState.QUEUED
            ) {
                Spacer(Modifier.height(3.dp))
                LinearProgressIndicator(
                    progress = { if (total > 0) done.toFloat() / total else 0f },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                )
            }
        }

        Spacer(Modifier.width(10.dp))
        ChapterBadge(state, done, total)
    }
}

@Composable
private fun ChapterBadge(state: ChapterState, done: Int, total: Int) {
    val pct = if (total > 0) (done * 100 / total) else 0
    val text: String
    val color: Color
    when (state) {
        ChapterState.DONE -> {
            text = "已完成"; color = MaterialTheme.colorScheme.primary
        }
        ChapterState.RUNNING -> {
            text = "$pct%"; color = MaterialTheme.colorScheme.primary
        }
        ChapterState.QUEUED -> {
            text = "$pct%"; color = MaterialTheme.colorScheme.onSurfaceVariant
        }
        ChapterState.PARTIAL -> {
            text = "$pct%"; color = MaterialTheme.colorScheme.onSurfaceVariant
        }
        ChapterState.FAILED -> {
            text = "失败"; color = MaterialTheme.colorScheme.error
        }
        ChapterState.NONE -> {
            text = ""; color = MaterialTheme.colorScheme.outline
        }
    }
    if (text.isNotEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (state == ChapterState.DONE) {
                Icon(
                    Icons.Rounded.Check, null,
                    Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(3.dp))
            }
            Text(
                text,
                style = MaterialTheme.typography.labelMedium,
                color = color
            )
        }
    }
}

@Composable
private fun BottomAction(text: String, onClick: () -> Unit, primary: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = if (primary) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    )
}

// =====================================================================
// 阅读
// =====================================================================

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun ReaderPane(
    reader: HearBookSession.ReaderState,
    play: HearBookSession.PlayState,
    hint: String,
    hearMode: Boolean,
    bookId: String,
    progress: HearBookProgress,
    onBack: () -> Unit,
    onSettings: () -> Unit,
    onHearMode: (Boolean) -> Unit,
) {
    val listState = rememberLazyListState()
    var lastUserScrollAt by remember { mutableStateOf(0L) }
    var autoScrolling by remember { mutableStateOf(false) }

    // 阅读外观（即时生效 + 持久化）
    var fontSize by remember { mutableStateOf(progress.fontSize()) }
    var lineHeight by remember { mutableStateOf(progress.lineHeight()) }
    var paraGap by remember { mutableStateOf(progress.paraGap()) }
    var themeIdx by remember { mutableStateOf(progress.readTheme()) }
    var fontIdx by remember { mutableStateOf(progress.readFont()) }
    var speed by remember { mutableStateOf(progress.speed()) }
    var readMode by remember { mutableStateOf(progress.readMode()) }
    var showSearch by remember { mutableStateOf(false) }
    var autoPage by remember { mutableStateOf(progress.autoPage()) }
    var autoPageSec by remember { mutableStateOf(progress.autoPageSec()) }
    var autoScrollSpeed by remember { mutableStateOf(progress.autoScrollSpeed()) }
    var skipBrackets by remember { mutableStateOf(progress.skipBrackets()) }
    var dialogVoice by remember { mutableStateOf(progress.dialogVoice()) }
    var bookmarks by remember { mutableStateOf(progress.bookmarks(bookId)) }
    val paneScope = rememberCoroutineScope()

    // ===== 阅读进度：第几章 / 全书百分比 / 约剩多久 =====
    val bookMeta = HearBookSession.book.collectAsState().value
    val totalChapters = bookMeta?.chapters?.size ?: 0
    val sentenceCount = reader.sentences.size.coerceAtLeast(1)
    val posInChapter = when {
        play.chapter == reader.chapter && play.curSentence >= 0 -> play.curSentence
        else -> {
            val ps = if (reader.paragraphs.isNotEmpty()) reader.paragraphs
            else listOf(0 until reader.sentences.size)
            ps.getOrNull(listState.firstVisibleItemIndex)?.first ?: 0
        }
    }.coerceIn(0, sentenceCount - 1)
    // 分页模式用真实页码，滚动模式用全书估算页码
    var pagerPage by remember { mutableStateOf(1 to 1) }
    var pagerSentence by remember(reader.chapter) {
        mutableStateOf(
            progress.textProgress(bookId)
                ?.takeIf { it.first == reader.chapter }?.second ?: 0
        )
    }
    val isPaged = readMode >= 1 && !hearMode
    val context = LocalContext.current

    // 章内进度：分页模式按页算，滚动模式按句子算
    val withinChapter = if (isPaged) {
        (pagerPage.first.toFloat() / pagerPage.second.coerceAtLeast(1)).coerceIn(0f, 1f)
    } else {
        (posInChapter + 1f) / sentenceCount
    }
    val bookPct = if (totalChapters > 0)
        (((reader.chapter + withinChapter) / totalChapters) * 100).toInt().coerceIn(0, 100) else 0

    // 页脚：整本 TXT 的估算页码（随字号变化）
    val totalChars = remember(bookMeta) { bookMeta?.chapters?.sumOf { it.chars } ?: 0 }
    val readChars = remember(bookMeta, reader.chapter, withinChapter) {
        val before = bookMeta?.chapters?.take(reader.chapter)?.sumOf { it.chars } ?: 0
        val curLen = bookMeta?.chapters?.getOrNull(reader.chapter)?.chars ?: 0
        before + (withinChapter * curLen).toInt()
    }
    val charsPerPage = (fontSize * 24).coerceAtLeast(240)
    val curPage = (readChars / charsPerPage) + 1
    val totalPage = ((totalChars + charsPerPage - 1) / charsPerPage).coerceAtLeast(curPage)

    val progressText = buildString {
        append("第 ").append(reader.chapter + 1)
        if (totalChapters > 0) append("/").append(totalChapters)
        append(" 章 · 全书 ").append(bookPct).append("%")
    }

    // 上拉抽屉
    var sheetOpen by remember { mutableStateOf(false) }
    var pendingSentence by remember { mutableStateOf(-1) }
    // 长按选中的那一行（右侧弹出「从此处播放」）
    var selectedSentence by remember { mutableStateOf(-1) }

    // 长按气泡
    var bubbleSentence by remember { mutableStateOf(-1) }
    var bubbleX by remember { mutableStateOf(0f) }
    var bubbleY by remember { mutableStateOf(0f) }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val chapterTitles = remember(bookMeta) {
        bookMeta?.chapters?.map { it.title } ?: emptyList()
    }
    val sleepNow = HearBookSession.sleepMinutes.collectAsState()

    val palette = READ_THEMES[themeIdx.coerceIn(0, READ_THEMES.size - 1)]
    var fontPath by remember { mutableStateOf(progress.fontPath()) }
    // 关键：必须 remember。Typeface.createFromFile 很贵，
    // 而且新 FontFamily 会让分页器的 remember key 每帧变化 → 每帧重排全书
    val fontFamily = remember(fontPath, fontIdx) {
        HearBookFonts.family(fontPath)
            ?: READ_FONTS[fontIdx.coerceIn(0, READ_FONTS.size - 1)].second
    }

    // 把正在朗读的句子滚到屏幕中央：一次动画到位（先滚到顶部再回补会来回抽搐）
    var lastCentered by remember { mutableStateOf(-1) }
    val density = LocalDensity.current
    val centerOnSentence: suspend (Int) -> Unit = { index ->
        if (index != lastCentered) {
            lastCentered = index
            runCatching {
                autoScrolling = true
                val vh = listState.layoutInfo.let { it.viewportEndOffset - it.viewportStartOffset }
                if (vh > 0) {
                    val itemH = with(density) { lineHeight.sp.toPx() + 12.dp.toPx() }.toInt()
                    val offset = -((vh - itemH) / 2).coerceAtLeast(0)
                    listState.animateScrollToItem(index, offset)
                } else {
                    listState.animateScrollToItem(index)
                }
            }
            autoScrolling = false
        }
    }

    // 进章定位
    LaunchedEffect(reader.chapter) {
        val saved = progress.textProgress(bookId)
            ?.takeIf { it.first == reader.chapter }?.second ?: 0
        val target = saved.coerceIn(0, (reader.sentences.size - 1).coerceAtLeast(0))
        runCatching {
            autoScrolling = true
            val ps = if (reader.paragraphs.isNotEmpty()) reader.paragraphs
            else listOf(0 until reader.sentences.size)
            val pi = TxtParser.paragraphIndexOf(ps, target).let { if (it < 0) 0 else it }
            listState.scrollToItem(pi)
        }
        autoScrolling = false
        lastCentered = -1
    }

    // 切换阅读方式（滚动 ⇄ 分页 ↔ 听书）时，把位置带到当前那一句
    LaunchedEffect(isPaged) {
        val target = when {
            play.chapter == reader.chapter && play.curSentence >= 0 -> play.curSentence
            pagerSentence > 0 -> pagerSentence
            else -> progress.textProgress(bookId)
                ?.takeIf { it.first == reader.chapter }?.second ?: return@LaunchedEffect
        }
        val ps = if (reader.paragraphs.isNotEmpty()) reader.paragraphs
        else listOf(0 until reader.sentences.size)
        val pi = TxtParser.paragraphIndexOf(ps, target).let { if (it < 0) 0 else it }
        runCatching { listState.scrollToItem(pi) }
    }

    // 章内阅读百分比落盘（目录里显示「已读 x%」）
    LaunchedEffect(reader.chapter, bookId) {
        snapshotFlow { (withinChapter * 100).toInt() }
            .debounce(800)
            .collect { pct -> progress.saveChapterPercent(bookId, reader.chapter, pct) }
    }

    // 阅读 / 收听时长统计（已抽到 HearBookReadingStats.kt）
    ReadingStatsTracker(bookId)

    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling && !autoScrolling) lastUserScrollAt = SystemClock.elapsedRealtime()
        }
    }

    // 阅读进度落盘：滚动模式看列表，分页模式看当前页首句
    LaunchedEffect(reader.chapter, bookId, isPaged) {
        if (isPaged) {
            snapshotFlow { pagerSentence }
                .drop(1)   // 丢掉首帧，避免覆盖已保存的位置
                .debounce(500)
                .collect { s -> HearBookSession.saveReadingPosition(reader.chapter, s) }
        } else {
            snapshotFlow { listState.firstVisibleItemIndex }
                .debounce(700)
                .collect { item ->
                    val ps = if (reader.paragraphs.isNotEmpty()) reader.paragraphs
                    else listOf(0 until reader.sentences.size)
                    HearBookSession.saveReadingPosition(reader.chapter, ps.getOrNull(item)?.first ?: 0)
                }
        }
    }

    val playingHere = play.chapter == reader.chapter && play.playing
    val curSentence = if (play.chapter == reader.chapter) play.curSentence else -1
    val curGroupRange = if (play.chapter == reader.chapter) reader.groups.getOrNull(play.curGroup) else null

    LaunchedEffect(play.curGroup, play.curSentence, playingHere) {
        if (!playingHere) return@LaunchedEffect
        if (SystemClock.elapsedRealtime() - lastUserScrollAt < 4000) return@LaunchedEffect
        val target = when {
            curSentence >= 0 -> curSentence
            curGroupRange != null -> curGroupRange.first
            else -> return@LaunchedEffect
        }
        // 句子 → 所在段落，滚动定位按段落来
        val paraList = if (reader.paragraphs.isNotEmpty()) reader.paragraphs
        else listOf(0 until reader.sentences.size)
        val paraIdx = TxtParser.paragraphIndexOf(paraList, target).let { if (it < 0) 0 else it }
        centerOnSentence(paraIdx)
    }

    // 屏幕常亮：看书时常亮，听书时正常灭屏（省电）
    val hostActivity = LocalContext.current as? android.app.Activity
    DisposableEffect(hearMode) {
        val keepOn = !hearMode
        if (keepOn) {
            hostActivity?.window?.addFlags(
                android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }
        onDispose {
            if (keepOn) hostActivity?.window?.clearFlags(
                android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }
    }

    // 自动滚动：纯阅读 + 滚动模式，按倍速匀速下滚（40dp/s 为 1.0 倍基准）
    LaunchedEffect(autoPage, autoScrollSpeed, isPaged, playingHere) {
        // 用 isPaged 而不是 readMode：听书时固定滚动，readMode 可能还停在 1/2
        if (!autoPage || playingHere || isPaged) return@LaunchedEffect
        val pxPerSec = with(density) { 40.dp.toPx() } * autoScrollSpeed
        val tick = 50L
        while (true) {
            kotlinx.coroutines.delay(tick)
            runCatching { listState.scrollBy(pxPerSec * tick / 1000f) }
        }
    }

    // 段落：优先用解析时保留的段落边界，没有就整章一段
    val paras = remember(reader.chapter, reader.paragraphs, reader.sentences) {
        if (reader.paragraphs.isNotEmpty()) reader.paragraphs
        else if (reader.sentences.isNotEmpty()) listOf(0 until reader.sentences.size)
        else emptyList()
    }

    fun paraOfSentence(s: Int): Int =
        TxtParser.paragraphIndexOf(paras, s).let { if (it < 0) 0 else it }

    fun firstSentenceOfPara(p: Int): Int = paras.getOrNull(p)?.first ?: 0

    Box(Modifier.fillMaxSize().background(palette.bg)) {
        Column(Modifier.fillMaxSize()) {
            // 顶部工具栏：常驻显示，和正文之间留出间距
            Row(
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.Rounded.KeyboardArrowLeft, "返回目录",
                        tint = palette.sub
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        reader.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        progressText,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.sub,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = { showSearch = true }) {
                    Icon(Icons.Rounded.Search, "书内搜索", tint = palette.sub)
                }
            }

            val showPager = isPaged
            if (showPager) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    // 换章必须重建分页器：否则页码会停在上一章的页数上，
                    // 新章页数更少时就越界 → 空白/半屏无字
                    androidx.compose.runtime.key(reader.chapter) {
                        PagedReader(
                        chapter = reader.chapter,
                        sentences = reader.sentences,
                        paragraphs = reader.paragraphs,
                        fontSize = fontSize,
                        lineHeight = lineHeight,
                        fontFamily = fontFamily,
                        textColor = palette.text,
                        paletteBg = palette.bg,
                        highlightColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                        playingHere = playingHere,
                        curSentence = curSentence,
                        selectedSentence = selectedSentence,
                        initialSentence = progress.textProgress(bookId)
                            ?.takeIf { it.first == reader.chapter }?.second ?: 0,
                        autoPageSec = if (autoPage) autoPageSec else 0,
                        pageMode = readMode,
                        paraGap = paraGap,
                        startAtEnd = HearBookSession.startAtChapterEnd,
                        onCenterTap = { sheetOpen = true },
                        onLongPress = { s, x, y ->
                            // 长按自动选中：和滚动模式一样有浅色底
                            pendingSentence = s
                            selectedSentence = s
                            bubbleSentence = s
                            bubbleX = x
                            bubbleY = y
                        },
                        // 翻到本章头/尾时切章：直接按「当前正在看的章节」走，
                        // 不依赖播放状态（纯阅读时 curCh 是 -1，调 prevChapter/nextChapter 没反应）
                        onPrevChapter = {
                            if (reader.chapter > 0) {
                                // 切上一章：看它的结尾，不是开头
                                HearBookSession.openChapterForReading(
                                    reader.chapter - 1,
                                    atEnd = true
                                )
                            } else {
                                android.widget.Toast.makeText(
                                    context, "已经是全书开头了",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        onNextChapter = {
                            val total = HearBookSession.book.value?.chapters?.size ?: 0
                            if (reader.chapter + 1 < total) {
                                HearBookSession.openChapterForReading(reader.chapter + 1)
                            } else {
                                android.widget.Toast.makeText(
                                    context, "已经是全书最后一章了",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        onPageInfo = { c, t, sent ->
                            pagerPage = c to t
                            pagerSentence = sent
                        },
                    )
                    }
                }
            } else {
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    // 双指缩放字号：只在两指时吞事件，单指滚动不受影响
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            do {
                                val event = awaitPointerEvent()
                                if (event.changes.size >= 2) {
                                    val zoom = event.calculateZoom()
                                    if (zoom != 1f && zoom > 0f) {
                                        fontSize = (fontSize * zoom).toInt().coerceIn(14, 30)
                                        progress.setFontSize(fontSize)
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    },
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 12.dp),
                // 段间距必须和分页模式一致（分页是每段 .padding(vertical = 9.dp) = 18dp），
                // 否则切换阅读/听书时正文密度会突然变化，看起来像被"压缩"了
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                itemsIndexed(paras) { pi, range ->
                    // 把整段拼成一条富文本，当前朗读句/选中句在段内高亮
                    // 颜色先在组合期读出来：buildAnnotatedString 的 lambda 不是 @Composable，
                    // 在里面读 MaterialTheme 会报 "Composable invocations can only happen..."
                    val hlActive = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                    val hlChosen = MaterialTheme.colorScheme.primary.copy(alpha = 0.07f)
                    val paraText = remember(pi, curSentence, selectedSentence, playingHere, hlActive, hlChosen) {
                        buildAnnotatedString {
                            for (si in range) {
                                val s = reader.sentences.getOrNull(si) ?: continue
                                val active = playingHere && (si == curSentence ||
                                        (curSentence < 0 && curGroupRange != null && si in curGroupRange))
                                val chosen = selectedSentence == si
                                withStyle(
                                    SpanStyle(
                                        background = when {
                                            active -> hlActive
                                            chosen -> hlChosen
                                            else -> Color.Transparent
                                        }
                                    )
                                ) { append(s) }
                            }
                        }
                    }
                    var layout by remember(pi) { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
                    var rootPos by remember(pi) { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }

                    Text(
                        text = paraText,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = (paraGap / 2).dp)
                            .onGloballyPositioned { coords ->
                                rootPos = coords.positionInRoot()
                            }
                            .pointerInput(range.first, range.last, hearMode, readMode) {
                                detectTapGestures(
                                    onTap = { pos ->
                                        // 中间区域单击调抽屉（阅读 / 听书都一样）
                                        val frac =
                                            if (size.width > 0) pos.x / size.width else 0.5f
                                        // 左 30% / 中 40% / 右 30%，和分页模式保持一致
                                        if (frac > 0.30f && frac < 0.70f) {
                                            sheetOpen = true
                                        }
                                        selectedSentence = -1
                                    },
                                    onLongPress = { pos ->
                                        val lr = layout ?: return@detectTapGestures
                                        val off = lr.getOffsetForPosition(pos)
                                        var acc = 0
                                        var found = range.first
                                        for (si in range) {
                                            val len = reader.sentences.getOrNull(si)?.length ?: 0
                                            if (off <= acc + len) {
                                                found = si
                                                break
                                            }
                                            acc += len
                                        }
                                        pendingSentence = found
                                        selectedSentence = found
                                        bubbleSentence = found
                                        bubbleX = rootPos.x + pos.x
                                        bubbleY = rootPos.y + pos.y
                                    }
                                )
                            },
                        style = readerTextStyle(fontSize, lineHeight, fontFamily),
                        color = palette.text,
                        onTextLayout = { layout = it },
                    )
                }
            }
                // 底部渐变：正文在页脚处自然淡出，不硬切
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(32.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, palette.bg)
                            )
                        )
                )
            }
            }

            // 页脚：左下 页码/总页数，右下 时间 + 电量
            ReaderFooter(
                pageText = if (showPager) "${pagerPage.first}/${pagerPage.second}"
                else "$curPage/$totalPage",
                color = palette.text
            )
        }

        // 长按气泡
        if (bubbleSentence >= 0) {
            val bs = reader.sentences.getOrNull(bubbleSentence) ?: ""
            ReaderBubble(
                x = bubbleX,
                y = bubbleY,
                hearMode = hearMode,
                onDismiss = { bubbleSentence = -1 },
                onCopy = {
                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(bs))
                    bubbleSentence = -1
                },
                onBookmark = {
                    progress.addBookmark(
                        bookId,
                        HearBookmark(
                            chapter = reader.chapter,
                            sentence = bubbleSentence,
                            text = bs,
                            time = System.currentTimeMillis(),
                        )
                    )
                    bookmarks = progress.bookmarks(bookId)
                    bubbleSentence = -1
                },
                onJump = {
                    HearBookSession.playFromSentence(bubbleSentence)
                    bubbleSentence = -1
                },
            )
        }
    }

    if (sheetOpen) {
        ReaderDrawer(
            hearMode = hearMode,
            readMode = readMode,
            nightMode = themeIdx == 2,
            fontSize = fontSize,
            lineHeight = lineHeight,
            themeIdx = themeIdx,
            fontIdx = fontIdx,
            fontPath = fontPath,
            speed = speed,
            autoPage = autoPage,
            autoPageSec = autoPageSec,
            autoScrollSpeed = autoScrollSpeed,
            bookmarks = bookmarks,
            skipBrackets = skipBrackets,
            dialogVoice = dialogVoice,
            chapter = reader.chapter,
            chapterTitles = chapterTitles,
            playing = play.playing,
            sleepMinutes = sleepNow.value,
            onDismiss = { sheetOpen = false },
            onFontSize = { v -> fontSize = v; progress.setFontSize(v) },
            onLineHeight = { v -> lineHeight = v; progress.setLineHeight(v) },
            paraGap = paraGap,
            onParaGap = { v -> paraGap = v; progress.setParaGap(v) },
            onTheme = { v -> themeIdx = v; progress.setReadTheme(v) },
            onFont = { v -> fontIdx = v; progress.setReadFont(v) },
            onFontPath = { p -> fontPath = p; progress.setFontPath(p) },
            onReadMode = { v -> readMode = v; progress.setReadMode(v) },
            onHearMode = onHearMode,
            onSpeed = { v -> speed = v; HearBookSession.setSpeed(v) },
            onAutoPage = { v -> autoPage = v; progress.setAutoPage(v) },
            onAutoPageSec = { v -> autoPageSec = v; progress.setAutoPageSec(v) },
            onAutoScrollSpeed = { v -> autoScrollSpeed = v; progress.setAutoScrollSpeed(v) },
            onBookmarkJump = { bm ->
                HearBookSession.saveReadingPosition(bm.chapter, bm.sentence)
                if (bm.chapter == reader.chapter) {
                    paneScope.launch { runCatching { listState.scrollToItem(bm.sentence) } }
                } else {
                    HearBookSession.openChapter(bm.chapter)
                }
            },
            onBookmarkDelete = { bm ->
                progress.removeBookmark(bookId, bm)
                bookmarks = progress.bookmarks(bookId)
            },
            onOpenChapters = {
                sheetOpen = false
                HearBookSession.closeReader()
            },
            onSeekChapter = { ch -> HearBookSession.openChapter(ch) },
            onTogglePlay = { HearBookSession.togglePlayPause() },
            onSleep = { m -> HearBookSession.setSleepTimer(m) },
            onSkipBrackets = { v ->
                skipBrackets = v
                progress.setSkipBrackets(v)
                HearBookTts.skipBrackets = v
            },
            onPrevChapter = { HearBookSession.prevChapter() },
            onNextChapter = { HearBookSession.nextChapter() },
            onDialogVoice = { v ->
                dialogVoice = v
                progress.setDialogVoice(v)
                HearBookTts.dialogVoice = v
                HearBookTts.invalidate()
            },
            onNightToggle = {
                themeIdx = if (themeIdx == 2) 0 else 2
                progress.setReadTheme(themeIdx)
            },
        )
    }

    if (showSearch) {
        val bk = bookMeta   // 用组合里已经 collectAsState 好的，别再读 StateFlow.value
        if (bk != null) {
            HearBookSearchDialog(
                book = bk,
                chapter = reader.chapter,
                chapterSentences = reader.sentences,
                onDismiss = { showSearch = false },
                onJump = { ch, sent ->
                    HearBookSession.saveReadingPosition(ch, sent)
                    if (ch == reader.chapter) {
                        paneScope.launch {
                            runCatching {
                                listState.scrollToItem(sent.coerceIn(0, (reader.sentences.size - 1).coerceAtLeast(0)))
                            }
                        }
                    } else {
                        HearBookSession.openChapter(ch)
                    }
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderSheet(
    reader: HearBookSession.ReaderState,
    play: HearBookSession.PlayState,
    pendingSentence: Int,
    fontSize: Int,
    lineHeight: Int,
    themeIdx: Int,
    fontIdx: Int,
    fontPath: String,
    onFontPath: (String) -> Unit,
    speed: Float,
    readMode: Int,
    hearMode: Boolean,
    onDismiss: () -> Unit,
    onFontSize: (Int) -> Unit,
    onLineHeight: (Int) -> Unit,
    onTheme: (Int) -> Unit,
    onFont: (Int) -> Unit,
    onSpeed: (Float) -> Unit,
    onReadMode: (Int) -> Unit,
    onHearMode: (Boolean) -> Unit,
    autoPage: Boolean,
    autoPageSec: Int,
    autoScrollSpeed: Float,
    bookmarks: List<HearBookmark>,
    onAutoPage: (Boolean) -> Unit,
    onAutoPageSec: (Int) -> Unit,
    onAutoScrollSpeed: (Float) -> Unit,
    onJumpBookmark: (HearBookmark) -> Unit,
    onDeleteBookmark: (HearBookmark) -> Unit,
) {
    var speedMenu by remember { mutableStateOf(false) }
    var sleepDialog by remember { mutableStateOf(false) }
    var showFontDialog by remember { mutableStateOf(false) }
    val sleepMin by HearBookSession.sleepMinutes.collectAsState()
    val hasAudio = play.chapter == reader.chapter && play.totalGroups > 0
    val total = play.totalGroups

    // 无遮罩：沉浸式阅读时，顶栏和抽屉要能同时看到正文
    ModalBottomSheet(onDismissRequest = onDismiss, scrimColor = Color.Transparent) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
        ) {
            // ===== 播放（纯阅读模式下整块隐藏，只看阅读设置）=====
            if (hearMode) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "播放",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    if (pendingSentence >= 0) "第 ${pendingSentence + 1} 句起播" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(8.dp))

            if (hasAudio) {
                Slider(
                    value = play.curGroup.coerceIn(0, total - 1).toFloat(),
                    onValueChange = { HearBookSession.seekTo(it.toInt(), 0) },
                    valueRange = 0f..(total - 1).coerceAtLeast(1).toFloat(),
                    steps = (total - 2).coerceAtLeast(0),
                    modifier = Modifier.fillMaxWidth().height(24.dp)
                )
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(fmt(play.elapsedMs), style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.weight(1f))
                    Text(
                        "已生成 ${if (total > 0) play.generated * 100 / total else 0}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.weight(1f))
                    Text(fmt(play.knownMs), style = MaterialTheme.typography.labelSmall)
                }
            } else {
                Text(
                    "本章音频还没生成，点播放会边生成边播",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                IconButton(onClick = { HearBookSession.prevChapter() }) {
                    Icon(Icons.Rounded.SkipPrevious, "上一章")
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .clickable {
                            if (play.playing) {
                                HearBookSession.pause()
                            } else if (pendingSentence >= 0) {
                                HearBookSession.playFromSentence(pendingSentence)
                            } else {
                                HearBookSession.resume()
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (play.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = "播放",
                        Modifier.size(30.dp),
                        tint = MaterialTheme.colorScheme.onPrimary
                    )
                }
                Spacer(Modifier.width(10.dp))
                IconButton(onClick = { HearBookSession.nextChapter() }) {
                    Icon(Icons.Rounded.SkipNext, "下一章")
                }
                Spacer(Modifier.weight(1f))
                Box {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { speedMenu = true }
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Speed, "倍速", Modifier.size(17.dp))
                        Spacer(Modifier.width(3.dp))
                        Text(
                            speedText(speed),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                    DropdownMenu(expanded = speedMenu, onDismissRequest = { speedMenu = false }) {
                        SPEEDS.forEach { sp ->
                            DropdownMenuItem(
                                text = { Text(speedText(sp)) },
                                trailingIcon = {
                                    if (speed == sp) Icon(Icons.Rounded.Check, null, Modifier.size(16.dp))
                                },
                                onClick = {
                                    speedMenu = false
                                    onSpeed(sp)
                                }
                            )
                        }
                    }
                }
                Row(
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { sleepDialog = true }
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (sleepMin > 0) "${sleepMin}分" else "定时",
                        style = MaterialTheme.typography.labelMedium
                    )
                }
                IconButton(onClick = { HearBookSession.stopAll() }) {
                    Icon(Icons.Rounded.Stop, "停止", Modifier.size(20.dp))
                }
            }
            }

            Spacer(Modifier.height(6.dp))
            HorizontalDivider()
            Spacer(Modifier.height(10.dp))

            // ===== 阅读设置 =====
            Text(
                "阅读设置",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(6.dp))

            // 听书 / 纯阅读 切换：只在这里，不放设置页
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("听书模式", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        if (hearMode) "可以听声音，自动生成音频" else "只阅读，不出声也不生成",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = hearMode, onCheckedChange = onHearMode)
            }

            Spacer(Modifier.height(6.dp))

            // 阅读模式：只有纯阅读能用翻页，听书必须连续滚动
            if (!hearMode) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("阅读模式", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("滚动", "翻页").forEachIndexed { i, label ->
                        val on = readMode == i
                        Text(
                            label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (on) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (on) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.surfaceContainerHighest
                                )
                                .clickable { onReadMode(i) }
                                .padding(horizontal = 14.dp, vertical = 6.dp)
                        )
                    }
                }
            }
            }

            Spacer(Modifier.height(6.dp))
            StepperRow("字号", "${fontSize}sp", onMinus = {
                onFontSize((fontSize - 1).coerceAtLeast(14))
            }, onPlus = {
                onFontSize((fontSize + 1).coerceAtMost(30))
            })
            StepperRow("行距", "${lineHeight}sp", onMinus = {
                onLineHeight((lineHeight - 2).coerceAtLeast(20))
            }, onPlus = {
                onLineHeight((lineHeight + 2).coerceAtMost(56))
            })

            Spacer(Modifier.height(8.dp))
            Text(
                "主题",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                READ_THEMES.forEachIndexed { i, p ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier
                                .size(46.dp)
                                .clip(CircleShape)
                                .background(p.bg)
                                .border(
                                    width = if (themeIdx == i) 2.dp else 1.dp,
                                    color = if (themeIdx == i) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outlineVariant,
                                    shape = CircleShape
                                )
                                .clickable { onTheme(i) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text("文", color = p.text, fontSize = 15.sp)
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            p.name,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (themeIdx == i) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Text(
                "字体",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                READ_FONTS.forEachIndexed { i, (name, family) ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (fontIdx == i && fontPath.isEmpty()) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerHighest
                    ) {
                        Text(
                            name,
                            fontFamily = family,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (fontIdx == i && fontPath.isEmpty()) MaterialTheme.colorScheme.onPrimaryContainer
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .clickable {
                                    onFont(i)
                                    onFontPath("")
                                }
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (fontPath.isNotEmpty()) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainerHighest
                ) {
                    Text(
                        if (fontPath.isNotEmpty()) java.io.File(fontPath).nameWithoutExtension
                        else "系统字体…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (fontPath.isNotEmpty()) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clickable { showFontDialog = true }
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }

            if (!hearMode) {
                Spacer(Modifier.height(10.dp))
                // 自动翻页
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (readMode == 0) "自动滚动" else "自动翻页",
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Text(
                            if (readMode == 0) "按倍速匀速往下滚"
                            else "每 $autoPageSec 秒自动翻一页",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = autoPage, onCheckedChange = onAutoPage)
                }
                if (autoPage) {
                    Spacer(Modifier.height(6.dp))
                    if (readMode == 0) {
                        // 滚动模式：倍速
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).forEach { sp ->
                                val on = autoScrollSpeed == sp
                                Text(
                                    speedText(sp),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (on) MaterialTheme.colorScheme.onPrimary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(
                                            if (on) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.surfaceContainerHighest
                                        )
                                        .clickable { onAutoScrollSpeed(sp) }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    } else {
                        // 翻页模式：秒数
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(5, 10, 15, 30, 60).forEach { sec ->
                                val on = autoPageSec == sec
                                Text(
                                    "${sec}s",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (on) MaterialTheme.colorScheme.onPrimary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(
                                            if (on) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.surfaceContainerHighest
                                        )
                                        .clickable { onAutoPageSec(sec) }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }

            // ===== 书签 =====
            if (bookmarks.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                HorizontalDivider()
                Spacer(Modifier.height(10.dp))
                Text(
                    "书签（${bookmarks.size}）",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(6.dp))
                bookmarks.take(30).forEach { bm ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            Modifier.weight(1f).clickable { onJumpBookmark(bm) }
                        ) {
                            Text(
                                "第 ${bm.chapter + 1} 章 · 第 ${bm.sentence + 1} 句",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                bm.text,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            "删除",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.clickable { onDeleteBookmark(bm) }
                        )
                    }
                }
            }
        }

        if (showFontDialog) {
            val fonts = remember { HearBookFonts.systemFonts() }
            AlertDialog(
                onDismissRequest = { showFontDialog = false },
                title = { Text("系统字体") },
                text = {
                    if (fonts.isEmpty()) {
                        Text(
                            "这台机器读不到 /system/fonts，只能用上面的内置字体。",
                            style = MaterialTheme.typography.bodySmall
                        )
                    } else {
                        LazyColumn(Modifier.height(360.dp)) {
                            itemsIndexed(fonts) { _, f ->
                                Text(
                                    f.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            showFontDialog = false
                                            onFontPath(f.path)
                                        }
                                        .padding(vertical = 10.dp)
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showFontDialog = false }) { Text("关闭") }
                },
                dismissButton = {
                    if (fontPath.isNotEmpty()) {
                        TextButton(onClick = {
                            showFontDialog = false
                            onFontPath("")
                        }) { Text("恢复内置") }
                    }
                }
            )
        }

        if (sleepDialog) {
            SleepTimerDialog(
                current = sleepMin,
                onDismiss = { sleepDialog = false },
                onStart = { m ->
                    sleepDialog = false
                    HearBookSession.setSleepTimer(m)
                },
            )
        }
    }
}

@Composable
private fun SleepTimerDialog(
    current: Int,
    onDismiss: () -> Unit,
    onStart: (Int) -> Unit,
) {
    var hours by remember { mutableStateOf("") }
    var minutes by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("睡眠定时") },
        text = {
            Column {
                Text(
                    if (current > 0) "当前还有 $current 分钟" else "到点自动暂停播放",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(15, 30, 60).forEach { m ->
                        Text(
                            "$m 分钟",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                                .clickable { onStart(m) }
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = hours,
                        onValueChange = { v -> hours = v.filter { it.isDigit() }.take(2) },
                        label = { Text("小时") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(10.dp))
                    OutlinedTextField(
                        value = minutes,
                        onValueChange = { v -> minutes = v.filter { it.isDigit() }.take(2) },
                        label = { Text("分钟") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val total = (hours.toIntOrNull() ?: 0) * 60 + (minutes.toIntOrNull() ?: 0)
                if (total > 0) onStart(total) else onDismiss()
            }) { Text("开始") }
        },
        dismissButton = {
            TextButton(onClick = {
                HearBookSession.setSleepTimer(0)
                onDismiss()
            }) { Text("关闭定时") }
        }
    )
}

@Composable
private fun StepperRow(
    label: String,
    value: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(56.dp))
        Spacer(Modifier.weight(1f))
        StepButton("-", onMinus)
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.width(64.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        StepButton("+", onPlus)
    }
}

@Composable
private fun StepButton(text: String, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest
    ) {
        Text(
            text,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 4.dp)
        )
    }
}

// =====================================================================
// 设置面板
// =====================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HearBookSettingsSheet(
    hearMode: Boolean,
    bgPlay: Boolean,
    onDismiss: () -> Unit,
    onHearMode: (Boolean) -> Unit,
    onBgPlay: (Boolean) -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            Text(
                "听书设置",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(14.dp))

            SettingSwitchRow(
                title = "听书模式",
                subtitle = if (hearMode) "长按正文某句或点播放才出声，音频在后台按段落生成"
                else "纯阅读，不合成音频也不出声",
                checked = hearMode,
                onChange = onHearMode,
            )
            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            SettingSwitchRow(
                title = "后台播放",
                subtitle = "锁屏/切到别的应用继续播，通知栏可暂停、切章",
                checked = bgPlay,
                onChange = onBgPlay,
            )

            Spacer(Modifier.height(18.dp))
            Text(
                "音频按段落生成：首段 120 字保证秒开，之后每段 400 字减少调用次数。当前章往后自动补 5 章。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(14.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer
            ) {
                Row(
                    Modifier.fillMaxWidth()
                        .clickable { HearBookSession.panicStop() }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "立即停止所有声音",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        "引擎也会被强制销毁",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onChange(!checked) }
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

// =====================================================================
// 空态
// =====================================================================

@Composable
private fun EmptyHint(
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

private fun bookNameFromUri(uri: Uri): String? {
    val s = uri.lastPathSegment ?: return null
    val name = s.substringAfterLast('/').substringBefore('?')
    if (name.isBlank()) return null
    return name.substringBeforeLast('.').ifBlank { name }
}

