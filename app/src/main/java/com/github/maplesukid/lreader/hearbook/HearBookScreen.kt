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



internal val COVER_COLORS = listOf(
    Color(0xFF6D8B74), Color(0xFF9A7B4F), Color(0xFF7A6C9D),
    Color(0xFF4F7C9A), Color(0xFFA6706C), Color(0xFF5F7A6B),
    Color(0xFF8A6D8B), Color(0xFF6B7F8C),
)

internal fun coverColor(name: String): Color =
    COVER_COLORS[abs(name.hashCode()) % COVER_COLORS.size]

/** 封面位图缓存：滚动书架时不用反复解码 */
internal val coverCache = android.util.LruCache<String, android.graphics.Bitmap>(8)

// ---------------- 阅读外观 ----------------

internal data class ReadPalette(val name: String, val bg: Color, val text: Color, val sub: Color)

internal val READ_THEMES = listOf(
    ReadPalette("纸白", Color(0xFFFAFAF7), Color(0xFF1F1F1F), Color(0xFF8A8A85)),
    ReadPalette("护眼", Color(0xFFF2E9D8), Color(0xFF3B3326), Color(0xFF8C8271)),
    ReadPalette("夜间", Color(0xFF15171A), Color(0xFFC9CDD4), Color(0xFF767C85)),
)

internal val READ_FONTS = listOf(
    "默认" to FontFamily.Default,
    "衬线" to FontFamily.Serif,
    "等宽" to FontFamily.Monospace,
)

/**
 * 听书/阅读主页（书架 → 目录 → 正文 三级，都在书架 tab 内）
 * - 正文点中间区域 = 呼出抽屉（播放控制 + 阅读设置），长按某句才"从这句播"
 * - 全局开关（听书模式/后台播放/倍速）从 HearBookSession 单一来源读，
 *   不在各页面镜像状态，避免设置页改了书架页不跟着变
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
    LaunchedEffect(context) { HearBookSession.init(context) }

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

    // 全局开关一律从会话单一来源读，不再每个页面实例各镜像一份
    // （以前设置页改了书架页不跟着变，就是镜像状态导致的）
    val hearMode by HearBookSession.hearMode.collectAsState()
    val bgPlay by HearBookSession.bgPlay.collectAsState()
    val bookScreen by HearBookSession.screen.collectAsState()
    var books by remember { mutableStateOf<List<BookMeta>>(emptyList()) }
    /** 书架「继续第 X 章」：reloadBooks 时一次性预取，别在 item 里查库 */
    var lastReadMap by remember { mutableStateOf<Map<String, Pair<Int, Int>>>(emptyMap()) }
    var toast by remember { mutableStateOf("") }
    /** 正在导入：任务 + (已导入章数, 总章数)，null = 没在导入 */
    var importJob by remember { mutableStateOf<Job?>(null) }
    var importProgress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var showEnginePicker by remember { mutableStateOf(false) }
    var selectMode by remember { mutableStateOf(false) }
    val selected = remember { mutableStateMapOf<Int, Boolean>() }
    // 换书/回书架时清掉多选，避免旧选择带到下一本
    LaunchedEffect(book?.id) {
        selectMode = false
        selected.clear()
    }
    var renameTarget by remember { mutableStateOf<BookMeta?>(null) }
    var renameText by remember { mutableStateOf("") }

    fun reloadBooks() {
        scope.launch(Dispatchers.IO) {
            val list = repo.books()
            val reads = HashMap<String, Pair<Int, Int>>(list.size)
            for (b in list) progress.textProgress(b.id)?.let { reads[b.id] = it }
            withContext(Dispatchers.Main) {
                books = list
                lastReadMap = reads
            }
        }
    }

    // 只刷阅读进度：回目录时「上次读到」和每章百分比不能是旧快照
    fun reloadReads() {
        scope.launch(Dispatchers.IO) {
            val reads = HashMap<String, Pair<Int, Int>>()
            for (b in repo.books()) progress.textProgress(b.id)?.let { reads[b.id] = it }
            withContext(Dispatchers.Main) { lastReadMap = reads }
        }
    }

    LaunchedEffect(Unit) { reloadBooks() }
    LaunchedEffect(bookScreen) {
        if (bookScreen == ReadingSession.Screen.Catalog) reloadReads()
    }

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
    }

    // 返回键：正文 → 目录 → 书架，不退出 App。
    // 只有书架 tab 实例注册：设置 tab 也存活着同一份会话状态，
    // 不判 tab 的话在设置页按返回会误关正在读的书
    androidx.activity.compose.BackHandler(enabled = tab == 0 && (reader != null || book != null)) {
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
            var tmp: File? = null
            try {
                tmp = File(context.cacheDir, "import_${System.currentTimeMillis()}.txt")
                context.contentResolver.openInputStream(uri)?.use { ins ->
                    tmp.outputStream().use { ins.copyTo(it) }
                }
                val name = bookNameFromUri(uri) ?: tmp.nameWithoutExtension
                val meta = repo.importTxt(
                    tmp, name, progress.groupSize(),
                    onProgress = { done, total ->
                        // 导入进度：大书要好几秒，让用户知道在干嘛、能取消
                        importProgress = done to total
                    },
                )
                tmp.delete()
                importJob = null
                importProgress = null
                HearBookLog.info("导入", "「${meta.name}」${meta.chapters.size} 章")
                withContext(Dispatchers.Main) {
                    toast = "已导入「${meta.name}」共 ${meta.chapters.size} 章"
                    reloadBooks()
                    HearBookSession.openBook(meta.id)
                }
            } catch (e: CancellationException) {
                // 用户取消：删掉半成品，别在书架留一本缺章的书
                runCatching { tmp?.delete() }
                throw e
            } catch (e: Exception) {
                HearBookLog.error("导入", e.message ?: "未知错误")
                importJob = null
                importProgress = null
                withContext(Dispatchers.Main) { toast = "导入失败：${e.message}" }
            }
        }.also { importJob = it }
    }

    val hint = if (toast.isNotEmpty()) toast else status
    val importing = importProgress
    // 操作提示 2.5 秒后自动消失，不长期挂在顶部
    LaunchedEffect(toast) {
        if (toast.isNotEmpty()) {
            delay(2500)
            toast = ""
        }
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        when (tab) {
            // ---------------- 设置 ----------------
            2 -> HearBookSettingsPane(
                hearMode = hearMode,
                bgPlay = bgPlay,
                onHearMode = { HearBookSession.setHearMode(it) },
                onBgPlay = { on ->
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
                // repo.books() 已经按 book.lastReadAt DESC 排序，不用再在这里重排
                books = books,
                hint = hint,
                importing = importing,
                onCancelImport = {
                    importJob?.cancel()
                    importJob = null
                    importProgress = null
                    toast = "已取消导入"
                },                onOpen = { b ->
                    toast = ""
                    scope.launch { progress.touchBook(b.id) }
                    // 点书 = 进目录，不再直接跳正文
                    HearBookSession.openBook(b.id)
                },
                onContinue = { b ->
                    toast = ""
                    scope.launch { progress.touchBook(b.id) }
                    // 旁边的「继续」= 直接回到上次读到的地方
                    val last = lastReadMap[b.id]
                    if (last != null) {
                        HearBookSession.openBookChapter(b.id, last.first)
                    } else {
                        HearBookSession.openBook(b.id)
                    }
                },
                lastReadOf = { id -> lastReadMap[id] },
                coverPathOf = { id -> coverPaths[id] },
                onPickCover = { b ->
                    pendingCover = b
                    pickCover.launch("image/*")
                },
                onImport = { pickTxt.launch("text/plain") },
                onSettings = { onSwitchTab(com.github.maplesukid.lreader.compose.PagerDestination.Settings.index) },
                onRename = { b ->
                    renameTarget = b
                    renameText = b.name
                },
                onClearAudio = { b ->
                    scope.launch(Dispatchers.IO) {
                        HearBookSession.quiesceAudioTasks()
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
                    ChapterPane(
                        book = b,
                        engineLabel = HearBookSession.voiceLabel,
                        tasks = tasks,
                        readySet = readySet,
                        hearMode = hearMode,
                        hint = hint,
                        selectMode = selectMode,
                        selected = selected,
                        textProgress = lastReadMap[b.id],
                        playingChapter = play.chapter,
                        progress = progress,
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
                        onSettings = { onSwitchTab(com.github.maplesukid.lreader.compose.PagerDestination.Settings.index) },
                        onEngineClick = { showEnginePicker = true },
                        onOpenChapter = { ci ->
                            toast = ""
                            if (hearMode) HearBookSession.openChapter(ci)
                            else HearBookSession.openChapterForReading(ci)
                        },
                        onContinue = { ci ->
                            toast = ""
                            if (hearMode) HearBookSession.openChapter(ci)
                            else HearBookSession.openChapterForReading(ci)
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
                        onHearMode = { HearBookSession.setHearMode(it) },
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
            onHearMode = { HearBookSession.setHearMode(it) },
            onBgPlay = { on ->
                HearBookSession.setBgPlay(on)
                if (on && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    runCatching { notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS) }
                }
            },
        )
    }

    // ---------------- 朗读音色（Melo / Kokoro，多角色）----------------
    if (showEnginePicker) {
        var vs by remember { mutableStateOf(HearBookSession.voiceState()) }
        val curModel = com.github.maplesukid.tts.local.TtsModels.byId(vs.first)
        AlertDialog(
            onDismissRequest = { showEnginePicker = false },
            title = { Text("朗读音色") },
            text = {
                Column {
                    Text("模型", style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        com.github.maplesukid.tts.local.TtsModels.all.forEach { m ->
                            val on = m.id == curModel.id
                            Text(
                                m.name,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (on) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .background(
                                        if (on) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.surfaceContainerHighest,
                                        RoundedCornerShape(8.dp)
                                    )
                                    .clickable {
                                        HearBookSession.setVoice(m.id, m.voices.first().id, -1)
                                        vs = HearBookSession.voiceState()
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Text("音色", style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        curModel.voices.forEach { voice ->
                            val on = voice.id == vs.second
                            Text(
                                voice.name,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (on) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .background(
                                        if (on) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.surfaceContainerHighest,
                                        RoundedCornerShape(8.dp)
                                    )
                                    .clickable {
                                        HearBookSession.setVoice(vs.first, voice.id, vs.third)
                                        vs = HearBookSession.voiceState()
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Text("多角色朗读（引号里的对白换声音）", style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val off = vs.third < 0
                        Text(
                            "关闭",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (off) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .background(
                                    if (off) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.surfaceContainerHighest,
                                    RoundedCornerShape(8.dp)
                                )
                                .clickable {
                                    HearBookSession.setVoice(vs.first, vs.second, -1)
                                    vs = HearBookSession.voiceState()
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                        curModel.voices.forEach { voice ->
                            val on = voice.id == vs.third
                            Text(
                                voice.name,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (on) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .background(
                                        if (on) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.surfaceContainerHighest,
                                        RoundedCornerShape(8.dp)
                                    )
                                    .clickable {
                                        HearBookSession.setVoice(vs.first, vs.second, voice.id)
                                        vs = HearBookSession.voiceState()
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                    if (curModel.voices.size <= 1) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Melo 只有一个音色，多角色需要切到 Kokoro。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showEnginePicker = false }) { Text("完成") }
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

private fun bookNameFromUri(uri: Uri): String? {
    val s = uri.lastPathSegment ?: return null
    val name = s.substringAfterLast('/').substringBefore('?')
    if (name.isBlank()) return null
    return name.substringBeforeLast('.').ifBlank { name }
}

