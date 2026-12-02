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

    // 全局开关一律从会话单一来源读，不再每个页面实例各镜像一份
    // （以前设置页改了书架页不跟着变，就是镜像状态导致的）
    val hearMode by HearBookSession.hearMode.collectAsState()
    val bgPlay by HearBookSession.bgPlay.collectAsState()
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

@Composable
private fun ReadingEmptyHint() {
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
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, contentDescription = "返回")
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

// =====================================================================
// 书架
// =====================================================================

@Composable
private fun ShelfPane(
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
    playingChapter: Int,
    progress: HearBookProgress,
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
    // 划线列表：和目录同级的一个 tab。进页面/切章后异步读库，保证刚画的线也在
    var annotations by remember(book.id) { mutableStateOf(emptyList<HearAnnotation>()) }
    // 每章「已读 %」：和划线一起异步读，组合期不碰数据库
    var chapterPercents by remember(book.id) { mutableStateOf(IntArray(0)) }
    // false = 目录，true = 划线
    var showAnnotations by remember { mutableStateOf(false) }
    val paneScope = rememberCoroutineScope()

    LaunchedEffect(book.id, textProgress) {
        annotations = progress.annotationsOf(book.id)
        val cur = textProgress?.first
        chapterPercents = IntArray(book.chapters.size) { i ->
            when {
                cur == null -> 0
                i < cur -> 100
                i == cur -> progress.chapterPercent(book.id, i).coerceAtLeast(1)
                else -> 0
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        HearTopBar(
            title = book.name,
            subtitle = "共 ${book.chapters.size} 章",
            onBack = onBack,
            actions = {
            }
        )

        // 目录 / 划线 切换
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PaneTab("目录", !showAnnotations) { showAnnotations = false }
            PaneTab("标注 ${annotations.size}", showAnnotations) { showAnnotations = true }
            Spacer(Modifier.weight(1f))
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

        if (showAnnotations) {
            // ===== 标注列表：和目录同级，点击跳转到划线所在位置 =====
            if (annotations.isEmpty()) {
                Text(
                    "还没有标注。\n在正文里长按选中文字，操作栏点「划线」。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp),
                )
            } else {
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 8.dp),
                ) {
                    // key 含起止段+起止字符+时间：只靠「章+起点」在
                    // 一条划线是另一条子集时（起点相同）会重复 → Compose 直接崩
                    itemsIndexed(
                        annotations,
                        key = { _, a ->
                            "${a.chapter}_${a.startParagraph}_${a.startChar}_${a.endParagraph}_${a.endChar}_${a.time}"
                        },
                    ) { _, an ->
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clickable {
                                        // 跳转到划线所在位置：读一章拿到段落结构，
                                        // 把阅读位置落到起点段的首句，再开章
                                        paneScope.launch {
                                            val ch = HearBookSession
                                                .readChapterForPrefetch(book.id, an.chapter)
                                            val firstSentence = if (ch != null) {
                                                val (_, paras) = TxtParser.splitByParagraph(ch.content)
                                                paras.getOrNull(an.startParagraph)?.first ?: 0
                                            } else 0
                                            HearBookSession.saveReadingPosition(an.chapter, firstSentence)
                                            HearBookSession.openChapter(an.chapter)
                                        }
                                    }
                            ) {
                                Text(
                                    "第 ${an.chapter + 1} 章 · 第${an.startParagraph + 1}段",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    an.text,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                "删除",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        paneScope.launch {
                                            progress.removeAnnotation(book.id, an)
                                            annotations = progress.annotationsOf(book.id)
                                        }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    }
                }
            }
        } else {
        // 章内阅读百分比由上面的 LaunchedEffect 一次性读好（原先是每行打 lambda 现查库）。
        // key 里不能带 tasks：生成期间 tasks 每秒变好几次，会拖着全章目重排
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
                    // 编号与章节名之间空一格，和阅读页页头一致
                    title = splitChapterTitle(c.title),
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
        } // end: 目录分支（showAnnotations == false）

        // 底部批量条：多选时一定要出现，否则没法退出
        if (!showAnnotations && (hearMode || selectMode)) {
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

/** 目录/划线 顶部小切换按钮 */@Composable
private fun PaneTab(text: String, active: Boolean, onClick: () -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = if (active) MaterialTheme.colorScheme.onPrimary
        else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(
                if (active) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceContainerHighest
            )
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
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
        // 多选时才显示勾选框；平时不显示序号列——章节名里本来就带「第X章」，
        // 再补一列数字变成「111 第111章 …」，又丑又冗余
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
    // 列表首个可见段落：只能从 snapshotFlow 拿。
    // 原来在组合期直接读 listState.firstVisibleItemIndex，
    // 等于让整个阅读页订阅了滚动状态 → 每滚动一帧重组一次整页
    var firstVisiblePara by remember { mutableStateOf(0) }

    // 阅读外观（即时生效 + 持久化）
    var fontSize by remember { mutableStateOf(progress.fontSize()) }
    var lineHeight by remember { mutableStateOf(progress.lineHeight()) }
    var paraGap by remember { mutableStateOf(progress.paraGap()) }
    var themeIdx by remember { mutableStateOf(progress.readTheme()) }
    var fontIdx by remember { mutableStateOf(progress.readFont()) }
    // 倍速从会话读：抽屉里改了这里要跟着变，不再镜像一份
    val speed by HearBookSession.speed.collectAsState()
    var readMode by remember { mutableStateOf(progress.readMode()) }
    var showSearch by remember { mutableStateOf(false) }
    var autoPage by remember { mutableStateOf(progress.autoPage()) }
    var autoPageSec by remember { mutableStateOf(progress.autoPageSec()) }
    var autoScrollSpeed by remember { mutableStateOf(progress.autoScrollSpeed()) }
    var skipBrackets by remember { mutableStateOf(progress.skipBrackets()) }
    /** 本书全部标注（书签/划线/笔记），抽屉列表 + 正文着色都读它 */
    var annotations by remember { mutableStateOf(emptyList<HearAnnotation>()) }
    /** 当前章保存到第几句：LaunchedEffect 异步读，组合期不查库 */
    var savedSentence by remember(bookId, reader.chapter) { mutableStateOf(0) }
    var jumpTick by remember(reader.chapter) { mutableStateOf(0) }
    val paneScope = rememberCoroutineScope()

    // ===== 选区：长按选一句，拖两端手柄精确到字 =====
    var selStart by remember { mutableStateOf<TextPos?>(null) }
    var selEnd by remember { mutableStateOf<TextPos?>(null) }
    val selectionActive = selStart != null && selEnd != null
    // 可见文本块注册表：段落下标 -> (root 坐标, 布局, 块首绝对偏移)。
    // 手柄定位和拖动命中都靠它
    val blockLayouts = remember { mutableStateMapOf<Int, BlockLayout>() }

    fun clearSelection() {
        selStart = null
        selEnd = null
    }

    // 切章/切书后选区失效
    LaunchedEffect(reader.chapter, bookId) {
        clearSelection()
        annotations = progress.annotationsOf(bookId)
    }

    // ===== 阅读进度：第几章 / 全书百分比 / 约剩多久 =====
    val bookMeta = HearBookSession.book.collectAsState().value
    val totalChapters = bookMeta?.chapters?.size ?: 0
    val sentenceCount = reader.sentences.size.coerceAtLeast(1)
    val posInChapter = when {
        play.chapter == reader.chapter && play.curSentence >= 0 -> play.curSentence
        else -> {
            val ps = if (reader.paragraphs.isNotEmpty()) reader.paragraphs
            else listOf(0 until reader.sentences.size)
            ps.getOrNull(firstVisiblePara)?.first ?: 0
        }
    }.coerceIn(0, sentenceCount - 1)
    // 分页模式用真实页码，滚动模式用全书估算页码
    var pagerPage by remember { mutableStateOf(1 to 1) }
    var pagerSentence by remember(reader.chapter) { mutableStateOf(0) }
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

    // 上拉抽屉
    var sheetOpen by remember { mutableStateOf(false) }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val chapterTitles = remember(bookMeta) {
        bookMeta?.chapters?.map { it.title } ?: emptyList()
    }
    val sleepNow = HearBookSession.sleepMinutes.collectAsState()
    // 组内播放位置：单独一条流，只有抽屉进度滑块订阅，不触发正文重组
    val positionMs by HearBookSession.positionMs.collectAsState()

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
        savedSentence = saved
        pagerSentence = saved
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

    // 滚动状态只走 snapshotFlow：进度换算成"当前段落号"这一个状态，
    // 整页不再订阅滚动本身（否则每帧重组）
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex }
            .collect { firstVisiblePara = it }
    }

    // 听书跟读（分页模式自动翻页）：开播 4 秒后才允许自动翻页，
    // 用户一手动翻页/滚动就关掉，避免用户往回翻页查看时被朗读进度拽回去
    var followOk by remember { mutableStateOf(false) }

    // 滚动/翻页后，旧段落的布局注册就是脏数据（root 坐标还是滚走前的位置），
    // 长按命中会按 y 坐标找到已滚走的段落 → 选区/划线整体偏移。
    // 这里在滚动/翻页时清掉，可见内容会通过 onGloballyPositioned/onTextLayout 重新注册
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex }
            .collect { blockLayouts.clear() }
    }
    LaunchedEffect(pagerPage.first) {
        blockLayouts.clear()
    }

    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling && !autoScrolling) {
                lastUserScrollAt = SystemClock.elapsedRealtime()
                followOk = false
            }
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

    // ===== 流式页数：分页测量器 / 视口 / 章页数表 =====
    val measurer = rememberTextMeasurer()
    var viewportW by remember { mutableStateOf(0f) }
    var viewportH by remember { mutableStateOf(0f) }
    val pageCountTick by HearBookSession.pageCountTick.collectAsState()
    // 本章页数入表 + 通知页脚刷新
    val onChapterPageCount: (Int) -> Unit = { count ->
        if (count > 0) {
            ChapterPages.put(bookId, reader.chapter, count)
            HearBookSession.bumpPageCount()
        }
    }
    // 打开书籍后后台静默分页最前几章填表：不显示任何"计算中"，用户无感
    val densityNow = LocalDensity.current
    LaunchedEffect(bookId, viewportH, fontIdx, fontPath, fontSize, lineHeight, paraGap) {
        if (viewportH <= 0f) return@LaunchedEffect
        val b = bookMeta ?: return@LaunchedEffect
        val pr = progress
        val w = viewportW
        val h = viewportH
        val gapPx = with(densityNow) { pr.paraGap().dp.toPx() }
        withContext(Dispatchers.Default) {
            val head = readerTextStyle(pr.fontSize(), pr.lineHeight(), fontFamily)
            val body = head.copy(textIndent = TextIndent.None)
            for (i in 0 until minOf(4, b.chapters.size)) {
                if (ChapterPages.has(bookId, i)) continue
                val ch = HearBookSession.readChapterForPrefetch(bookId, i) ?: continue
                val (sents, paras) = TxtParser.splitByParagraph(ch.content)
                val pages = paginate(
                    sentences = sents, paras = paras, measurer = measurer,
                    styleHead = head, styleBody = body,
                    widthPx = w, heightPx = h, blockGapPx = gapPx,
                )
                ChapterPages.put(bookId, i, pages.size)
                HearBookSession.bumpPageCount()
            }
        }
    }
    // 排版参数变化 → 页数表作废（下次翻章/进章自然重算，同样是流式）
    LaunchedEffect(fontSize, lineHeight, paraGap, fontIdx, fontPath, readMode) {
        ChapterPages.clear(bookId)
        HearBookSession.bumpPageCount()
    }
    // 页头标题：把「第X章」编号和章节名拆开，中间空一格
    val headerTitle = remember(reader.title) { splitChapterTitle(reader.title) }
    // 页脚：已读页数 / 全书总页数（未读部分按平均每页字数估算，越读越准）
    val footerPages = remember(bookMeta, reader.chapter, pagerPage, pagerSentence, firstVisiblePara, pageCountTick) {
        val b = bookMeta
        if (b == null || b.chapters.isEmpty()) 0 to 0
        else {
            val curPages = ChapterPages.pagesOf(bookId)[reader.chapter]
                ?: ChapterPages.pagesBetween(bookId, b.chapters, reader.chapter, reader.chapter)
            val before = ChapterPages.pagesBetween(bookId, b.chapters, 0, reader.chapter - 1)
            val inChapter = if (isPaged) {
                pagerPage.first.coerceIn(1, curPages.coerceAtLeast(1))
            } else {
                // 滚动模式按当前段落比例折算
                val total = reader.sentences.size.coerceAtLeast(1)
                val ps = if (reader.paragraphs.isNotEmpty()) reader.paragraphs
                else listOf(0 until reader.sentences.size)
                val sent = ps.getOrNull(firstVisiblePara)?.first ?: 0
                ((sent.toFloat() / total) * curPages).toInt().coerceIn(0, curPages)
            }
            val total = ChapterPages.pagesBetween(bookId, b.chapters, 0, b.chapters.size - 1)
            (before + inChapter) to total
        }
    }

    // 跟读开关跟着播放状态走：开始播 4 秒后才允许自动翻页（刚开播别抢用户的滚动）
    LaunchedEffect(playingHere) {
        followOk = false
        if (playingHere) {
            delay(4000)
            followOk = true
        }
    }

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

    // 本章划线 → 段落下标 → 段内字符区间。
    // 和选区用同一个 posRangesInParas 计算，保证“选中的”和“划出来的”永远一致。
    // 每条线带一个「重叠层数」：与几条别的线重叠，就整条换色 + 下移几像素
    val annotSegmentsByPara = remember(annotations, reader.chapter, paras, reader.sentences) {
        val m = HashMap<Int, MutableList<Triple<Int, Int, Int>>>()
        annotations.forEach { a ->
            if (a.chapter != reader.chapter) return@forEach
            val depth = overlapDepth(a, annotations)
            posRangesInParas(a.start, a.end, paras, reader.sentences).forEach { (pi, r) ->
                m.getOrPut(pi) { mutableListOf() }.add(Triple(r.first, r.last, depth))
            }
        }
        m
    }
    // 选区 -> 段落下标 -> 段内绝对字符区间（同一函数，同一条路径）
    val selPartsByPara = remember(selStart, selEnd, paras, reader.sentences) {
        val s = selStart
        val e = selEnd
        if (s == null || e == null) emptyMap()
        else posRangesInParas(s, e, paras, reader.sentences)
            .groupBy({ it.first }, { it.second })
    }
    // 选区底色：固定肉色（主题色 16% 透明度在纸白背景上淡到看不见）
    val selSpanStyle = androidx.compose.ui.text.SpanStyle(
        background = androidx.compose.ui.graphics.Color(0x66FFAB91)
    )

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
                        Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "返回目录",
                        tint = palette.sub
                    )
                }
                Column(Modifier.weight(1f)) {
                    // 页头只留章节名（编号与名字之间空一格），进度信息看页脚
                    Text(
                        headerTitle,
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.text,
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
                    androidx.compose.runtime.key(reader.chapter, jumpTick) {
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
                        initialSentence = savedSentence,
                        autoPageSec = if (autoPage) autoPageSec else 0,
                        pageMode = readMode,
                        paraGap = paraGap,
                        // 是否停在章尾随 ReaderState 传来，不再读可写全局变量
                        startAtEnd = reader.atEnd,
                        onCenterTap = { sheetOpen = true },
                        onLongPress = { paraIdx, absChar ->
                            // 长按 = 从按下那个字开始选（两端手柄出现，可拖）
                            selStart = TextPos(paraIdx, absChar)
                            selEnd = TextPos(paraIdx, absChar)
                        },
                        // 听书跟读：朗读翻出当前页时自动翻页；用户手动翻页后暂停跟读
                        followPlaying = playingHere && followOk,
                        onUserPageTurn = { followOk = false },
                        // 双指缩放字号：和滚动模式一致的手势
                        onFontZoom = { z ->
                            fontSize = (fontSize * z).toInt().coerceIn(14, 30)
                            progress.setFontSize(fontSize)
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
                        // 章首页顶部显示章节标题
                        chapterTitle = headerTitle,
                        // 划线/选区：字符级区间 + 布局注册（手柄定位用）
                        annotSegmentsByPara = annotSegmentsByPara,
                        selPartsByPara = selPartsByPara,
                        selStyle = selSpanStyle,
                        onBlockLayout = { pi, block ->
                            blockLayouts[pi] = block
                        },
                        // 本章页数入表（流式页数统计）
                        onPageCount = onChapterPageCount,
                        // 测量器与视口：上层创建，后台预分页其他章要用
                        measurer = measurer,
                        onViewport = { w, h ->
                            viewportW = w
                            viewportH = h
                        },
                    )
                    }
                }
            } else {
                // 滚动（听书）模式：章节标题常驻在正文上方，切章后更新
                Text(
                    headerTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.text,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                )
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
                    // 把整段拼成一条富文本，当前朗读句在段内高亮
                    // 颜色先在组合期读出来：buildAnnotatedString 的 lambda 不是 @Composable，
                    // 在里面读 MaterialTheme 会报 "Composable invocations can only happen..."
                    val hlActive = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                    // 高亮 key 只跟"本段内的当前句"走：
                    // 原来 key 用全局 curSentence，每换一句所有可见段落都重建富文本
                    val hlInPara = when {
                        !playingHere -> -1
                        curSentence in range -> curSentence
                        // 句还没定位到时按组高亮（整组一个 key 就够）
                        curSentence < 0 && curGroupRange != null &&
                                range.first <= curGroupRange.last && range.last >= curGroupRange.first ->
                            Int.MIN_VALUE
                        else -> -1
                    }
                    // 本段的选区区间（用于 remember key）。划线不走底色，只画波浪线
                    val selRanges = selPartsByPara[pi] ?: emptyList()
                    val annotSegments = annotSegmentsByPara[pi] ?: emptyList()
                    // 滚动模式一个 item 就是整段，段内绝对偏移从 0 起
                    val paraAbsBase = 0
                    val paraText = remember(
                        pi, reader.chapter, range, hlInPara, hlActive,
                        selRanges
                    ) {
                        buildAnnotatedString {
                            var abs = paraAbsBase
                            for (si in range) {
                                val s = reader.sentences.getOrNull(si) ?: continue
                                val active = playingHere && (si == curSentence ||
                                        (curSentence < 0 && curGroupRange != null && si in curGroupRange))
                                if (active) {
                                    withStyle(SpanStyle(background = hlActive)) { append(s) }
                                } else {
                                    // 选区高亮按绝对字符区间精确到字；划线走波浪线，不着色
                                    appendMarked(
                                        piece = s,
                                        absStart = abs,
                                        selection = selRanges,
                                        annotations = emptyList(),
                                        selectionStyle = selSpanStyle,
                                        annotationStyle = SpanStyle(),
                                    )
                                }
                                abs += s.length
                            }
                        }
                    }
                    var layout by remember(pi, reader.chapter) { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
                    var rootPos by remember(pi) { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }

                    Text(
                        text = paraText,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = (paraGap / 2).dp)
                            .onGloballyPositioned { coords ->
                                rootPos = coords.positionInRoot()
                                // 注册进布局表：手柄定位/拖动命中要用
                                layout?.let { blockLayouts[pi] = BlockLayout(rootPos, it, paraAbsBase) }
                            }
                            // 划线：波浪下划线（按覆盖层数换色，重叠处自动变色）
                            .drawBehind {
                                val lr = layout
                                if (lr != null && annotSegments.isNotEmpty()) {
                                    drawWavyUnderlines(lr, annotSegments)
                                }
                            }
                            .pointerInput(range.first, range.last, hearMode, readMode) {
                                detectTapGestures(
                                    onTap = { pos ->
                                        // 中间区域单击调抽屉（阅读 / 听书都一样）。
                                        // 有选区时最上层的选区浮层会吞掉点击，到不了这里
                                        val frac =
                                            if (size.width > 0) pos.x / size.width else 0.5f
                                        // 左 30% / 中 40% / 右 30%，和分页模式保持一致
                                        if (frac > 0.30f && frac < 0.70f) {
                                            sheetOpen = true
                                        }
                                    },
                                    onLongPress = { pos ->
                                        // 几何计算全部防御：拿不到位置就算了，绝不能崩
                                        runCatching {
                                            val lr = layout ?: return@runCatching
                                            // 段内字符偏移即选区位置（滚动模式一块就是整段）
                                            val abs = lr.getOffsetForPosition(pos)
                                                .coerceIn(0, lr.getLineEnd(lr.lineCount - 1))
                                            selStart = TextPos(pi, abs)
                                            selEnd = TextPos(pi, abs)
                                        }
                                    }
                                )
                            },
                        style = readerTextStyle(fontSize, lineHeight, fontFamily),
                        color = palette.text,
                        onTextLayout = { lr ->
                            layout = lr
                            blockLayouts[pi] = BlockLayout(rootPos, lr, paraAbsBase)
                        },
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

            // 页脚：左下 已读页数/全书总页数，右下 时间 + 电量
            ReaderFooter(
                pageText = "${footerPages.first}/${footerPages.second}",
                color = palette.text,
            )
        }

        // ===== 选区浮层 + 操作条 =====
        // 浮层在最上层且消费所有点击/拖动：选中状态下不会误触发翻页或呼出抽屉
        val s0 = selStart
        val e0 = selEnd
        if (s0 != null && e0 != null) {
            val selText = remember(s0, e0, paras, reader.sentences) {
                val (lo, hi) = if (s0 <= e0) s0 to e0 else e0 to s0
                val sb = StringBuilder()
                for (pi in lo.paragraph..hi.paragraph) {
                    val text = paras.getOrNull(pi)
                        ?.joinToString("") { reader.sentences.getOrNull(it) ?: "" }
                        ?: continue
                    val from = if (pi == lo.paragraph) lo.char.coerceIn(0, text.length) else 0
                    val to = if (pi == hi.paragraph) hi.char.coerceIn(0, text.length) else text.length
                    if (to > from) sb.append(text, from, to)
                }
                sb.toString()
            }
            SelectionLayer(
                layouts = blockLayouts,
                paras = paras,
                sentences = reader.sentences,
                selStart = s0,
                selEnd = e0,
                handleColor = MaterialTheme.colorScheme.primary,
                modifier = Modifier.align(Alignment.TopStart),
                onDragHandle = { isStart, pos ->
                    val curS = selStart
                    val curE = selEnd
                    if (curS != null && curE != null) {
                        if (isStart) {
                            // 左手柄不许越过右手柄：越界就交换（拖着走）
                            if (pos <= curE) selStart = pos else { selStart = curE; selEnd = pos }
                        } else {
                            if (pos >= curS) selEnd = pos else { selEnd = curS; selStart = pos }
                        }
                    }
                },
                // 点正文/空白 = 取消选区（调整范围只能靠拖手柄）
                onDismiss = { clearSelection() },
            )
            SelectionActionBar(
                charCount = selText.length,
                hearMode = hearMode,
                modifier = Modifier.align(Alignment.BottomCenter),
                onUnderline = {
                    val (lo, hi) = if (s0 <= e0) s0 to e0 else e0 to s0
                    val an = HearAnnotation(
                        chapter = reader.chapter,
                        startParagraph = lo.paragraph, startChar = lo.char,
                        endParagraph = hi.paragraph, endChar = hi.char,
                        text = reader.sentences.getOrNull(
                            paras.getOrNull(lo.paragraph)?.first ?: 0
                        ) ?: "",
                        time = System.currentTimeMillis(),
                    )
                    // 划了多少、存在哪：反馈划线位置不对时，直接对照这条日志
                    HearBookLog.info(
                        "标注",
                        "划线 第${reader.chapter + 1}章 " +
                                "段${lo.paragraph} 字${lo.char} → 段${hi.paragraph} 字${hi.char}" +
                                "（共${selText.length}字）"
                    )
                    paneScope.launch {
                        progress.addAnnotation(bookId, an)
                        annotations = progress.annotationsOf(bookId)
                    }
                    clearSelection()
                },
                onCopy = {
                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(selText))
                    clearSelection()
                },
                onPlayFrom = {
                    // 从选区起点所在的第一句开始播
                    val si = paras.getOrNull(s0.paragraph)?.first ?: 0
                    HearBookSession.playFromSentence(si)
                    clearSelection()
                },
                onCancel = { clearSelection() },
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
            skipBrackets = skipBrackets,
            chapter = reader.chapter,
            chapterTitles = chapterTitles,
            playing = play.playing,
            sleepMinutes = sleepNow.value,
            play = play,
            positionMs = positionMs,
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
            onSpeed = { HearBookSession.setSpeed(it) },
            onAutoPage = { v -> autoPage = v; progress.setAutoPage(v) },
            onAutoPageSec = { v -> autoPageSec = v; progress.setAutoPageSec(v) },
            onAutoScrollSpeed = { v -> autoScrollSpeed = v; progress.setAutoScrollSpeed(v) },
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
                HearBookSession.onAudioOptionChanged()
            },
            onPrevChapter = { HearBookSession.prevChapter() },
            onNextChapter = { HearBookSession.nextChapter() },
            onNightToggle = {
                themeIdx = if (themeIdx == 2) 0 else 2
                progress.setReadTheme(themeIdx)
            },
            onSeekTo = { group, offset -> HearBookSession.seekTo(group, offset) },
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
                        if (isPaged) {
                            // 分页模式：用新起点重建分页器，落到包含该句的那一页
                            savedSentence = sent
                            jumpTick++
                        } else {
                            // 滚动模式：列表项是「段」不是「句」，要先把句号映射到段号
                            val para = reader.paragraphs.indexOfFirst { sent in it }.coerceAtLeast(0)
                            paneScope.launch {
                                runCatching { listState.scrollToItem(para) }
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

/** 选区操作条：划线 / 复制 / 从此播 / 取消 */
@Composable
private fun SelectionActionBar(
    charCount: Int,
    hearMode: Boolean,
    modifier: Modifier = Modifier,
    onUnderline: () -> Unit,
    onCopy: () -> Unit,
    onPlayFrom: () -> Unit,
    onCancel: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 4.dp,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(
                "已选 $charCount 字（拖两端手柄可调整）",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SelAction("划线", onUnderline)
                SelAction("复制", onCopy)
                if (hearMode) SelAction("从此播", onPlayFrom)
                SelAction("取消", onCancel)
            }
        }
    }
}

@Composable
private fun SelAction(text: String, onClick: () -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

/** 「第909章第九场」→「第909章 第九场」：编号和章节名之间空一格 */
private fun splitChapterTitle(title: String): String {
    val t = title.trim()
    if (t.isEmpty()) return t
    val m = CHAPTER_NO_PREFIX.find(t) ?: return t
    val name = m.groupValues[2].trim()
    return if (name.isEmpty()) m.groupValues[1] else "${m.groupValues[1]} $name"
}

private val CHAPTER_NO_PREFIX =
    Regex("""^(第\s*[0-9一二三四五六七八九十百千万零〇两]+\s*[章回节卷集部篇])\s*(.+)$""")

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

