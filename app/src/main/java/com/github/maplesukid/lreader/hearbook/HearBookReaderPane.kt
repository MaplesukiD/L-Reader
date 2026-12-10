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
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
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
import androidx.compose.foundation.lazy.items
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
import androidx.compose.material.icons.rounded.BookmarkBorder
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.viewmodel.compose.viewModel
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
import kotlin.math.roundToInt

@Composable
internal fun HearTopBar(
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

/**
 * 阅读页窗口效果：亮度 / 屏幕方向 / 全屏。
 * 全部是窗口级属性，退出阅读页（dispose）时逐项恢复，不污染系统设置和其他页面。
 * 亮度 null = 跟随系统；方向 0 跟随系统 1 竖屏 2 横屏（见 [AppSettings.orientation]）。
 */
@Composable
private fun ReaderWindowEffects(
    brightness: Float?,
    orientation: Int,
    fullscreen: Boolean,
    nightMode: Boolean,
) {
    val view = LocalView.current
    DisposableEffect(brightness, orientation, fullscreen, nightMode) {
        val window = (view.context as? android.app.Activity)?.window ?: return@DisposableEffect onDispose {}
        // 亮度：只改本窗口，退出恢复 -1（跟随系统）
        val attrs = window.attributes
        val oldBrightness = attrs.screenBrightness
        if (brightness != null) {
            attrs.screenBrightness = brightness.coerceIn(0.05f, 1f)
            window.attributes = attrs
        }
        // 方向：只在阅读页生效，退出恢复到来之前的值
        val activity = view.context as? android.app.Activity
        val oldOrientation = activity?.requestedOrientation
        activity?.requestedOrientation = when (orientation) {
            1 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            2 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            else -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        // 全屏与系统栏明暗联动：阅读夜间主题时强制浅色系统栏图标，防止黑字隐身在黑底上
        val controller = WindowCompat.getInsetsController(window, view)
        val oldBehavior = controller.systemBarsBehavior
        val oldLightStatus = controller.isAppearanceLightStatusBars
        val oldLightNav = controller.isAppearanceLightNavigationBars
        controller.isAppearanceLightStatusBars = !nightMode
        controller.isAppearanceLightNavigationBars = !nightMode
        if (fullscreen) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            val a = window.attributes
            a.screenBrightness = oldBrightness
            window.attributes = a
            if (oldOrientation != null) activity?.requestedOrientation = oldOrientation
            controller.systemBarsBehavior = oldBehavior
            controller.isAppearanceLightStatusBars = oldLightStatus
            controller.isAppearanceLightNavigationBars = oldLightNav
            if (fullscreen) controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

// =====================================================================
// 书架
// =====================================================================

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ReaderPane(
    reader: HearBookSession.ReaderState,
    hearMode: Boolean,
    bookId: String,
    progress: HearBookProgress,
    onBack: () -> Unit,
    onSettings: () -> Unit,
    onHearMode: (Boolean) -> Unit,
    /** 二级页是否打开：打开时音量键交还系统，不再翻页 */
    contentBlocked: Boolean = false,
) {
    val vm: HearBookViewModel = viewModel()
    // 播放状态只让正文自己订阅：放顶层会跟着每句播放位置重跑整个页面
    val play by vm.play.collectAsState()
    // 句级高亮/跟读只订阅这一条：phase/组号变化不经过它，正文少重组
    val playingSentence by vm.curSentence.collectAsState()
    // 设置单一来源：各页面不再镜像 remember，设置页改了这里自动跟
    val settingsContext = LocalContext.current
    val settings = remember(settingsContext) { AppSettings.get(settingsContext) }
    val pageCountTick by vm.pageCountTick.collectAsState()
    val orientation by settings.orientation.collectAsState()
    val themeIdx by settings.readTheme.collectAsState()
    val bgTexture by settings.bgTexture.collectAsState()
    val textureOpacity by settings.textureOpacity.collectAsState()
    val textureAlpha = textureOpacity / 100f
    val bgImagePath by settings.bgImagePath.collectAsState()
    val bgOpacity by settings.bgOpacity.collectAsState()
    val bgAlpha = bgOpacity / 100f
    val bgBitmap by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, bgImagePath) {
        value = if (bgImagePath.isBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                runCatching {
                    val f = File(bgImagePath)
                    if (!f.isFile) return@runCatching null
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeFile(f.absolutePath, bounds)
                    val maxSide = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
                    var sample = 1
                    while (maxSide / sample > 1920) sample *= 2
                    val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                    android.graphics.BitmapFactory.decodeFile(f.absolutePath, opts)?.asImageBitmap()
                }.getOrNull()
            }
        }
    }
    val paneScope = rememberCoroutineScope()
    val pickBgImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            paneScope.launch(Dispatchers.IO) {
                runCatching {
                    val out = File(settingsContext.filesDir, "reader_bg_image.jpg")
                    settingsContext.contentResolver.openInputStream(uri)?.use { ins ->
                        out.outputStream().use { ins.copyTo(it) }
                    }
                    if (out.isFile && out.length() > 0) {
                        val stamp = File(settingsContext.filesDir, "reader_bg_${System.currentTimeMillis()}.jpg")
                        out.copyTo(stamp, overwrite = true)
                        runCatching { out.delete() }
                        settingsContext.filesDir.listFiles()?.forEach { old ->
                            if (old.name.startsWith("reader_bg_") && old.name != stamp.name) old.delete()
                        }
                        settings.setBgImagePath(stamp.absolutePath)
                    }
                }
            }
        }
    }
    // 亮度 null = 跟随系统；退出阅读页恢复系统亮度（DisposableEffect 里复位）
    var brightness by rememberSaveable { mutableStateOf<Float?>(null) }
    // 全屏：隐藏状态栏 + 导航栏，退出阅读页恢复
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    ReaderWindowEffects(
        brightness = brightness,
        orientation = orientation,
        fullscreen = fullscreen,
        nightMode = themeIdx == 2,
    )
    // 滚动位置：rememberSaveable 跨旋转保留，listState 用它做初始位置；
    // 流里每章前面多一个标题 item，新流长度 = 段数 + 1，上限按这个钳。
    // 章节切换时 key 变化自动清零（进章定位会再按锚点滚到正确位置）。
    // 不保存的话，旋转后列表从 0 开始，700ms 防抖一过还会把"读到第 0 段"写进进度。
    var firstVisiblePara by rememberSaveable(bookId, reader.chapter) { mutableStateOf(0) }
    var scrollItemFrac by remember(bookId, reader.chapter) { mutableStateOf(0f) }
    val paraCount =
        if (reader.paragraphs.isNotEmpty()) reader.paragraphs.size
        else if (reader.sentences.isNotEmpty()) 1
        else 0
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = firstVisiblePara.coerceIn(0, paraCount.coerceAtLeast(0))
    )
    var lastUserScrollAt by remember { mutableStateOf(0L) }
    var autoScrolling by remember { mutableStateOf(false) }
    // 列表首个可见段落：只能从 snapshotFlow 拿（上面已声明，这里只订阅）。
    // 原来在组合期直接读 listState.firstVisibleItemIndex，
    // 等于让整个阅读页订阅了滚动状态 → 每滚动一帧重组一次整页

    // 阅读外观（即时生效 + 持久化）
    val committedFont by settings.fontSize.collectAsState()
    // 捏合期间只改本地字号，松手才落库：
    // 每帧写设置会触发全章重排 + 清页数表 + 写 SP，手感直接卡死
    var previewFont by remember { mutableStateOf<Int?>(null) }
    val fontSize = previewFont ?: committedFont
    // 捏合手势的 Float 累加器：逐帧乘 zoom 后再取整，避免小幅度捏合被取整吞掉
    var fontZoomAccum by remember { mutableStateOf(fontSize.toFloat()) }
    // 抽屉 ± 按钮改了字号时同步累加器；手势进行中不覆盖累加器
    LaunchedEffect(committedFont) {
        if (previewFont == null && committedFont != fontZoomAccum.roundToInt()) {
            fontZoomAccum = committedFont.toFloat()
        }
    }
    fun commitFontZoom() {
        val v = previewFont ?: return
        previewFont = null
        settings.setFontSize(v)
    }
    val lineHeight by settings.lineHeight.collectAsState()
    val paraGap by settings.paraGap.collectAsState()
    val fontIdx by settings.readFont.collectAsState()
    // 倍速从会话读：抽屉里改了这里要跟着变，不再镜像一份
    val speed by vm.speed.collectAsState()
    val readMode by settings.readMode.collectAsState()
    // 听书不再强制滚动：保留用户选的翻页方式，跟读靠 followPlaying 自动翻页
    val isPaged = readMode >= 1
    // 搜索框开关：旋转后保持打开（查询词在对话框内部同样 rememberSaveable）
    var showSearch by rememberSaveable { mutableStateOf(false) }
    val autoPage by settings.autoPage.collectAsState()
    val autoPageSec by settings.autoPageSec.collectAsState()
    val autoScrollSpeed by settings.autoScrollSpeed.collectAsState()
    val skipBrackets by settings.skipBrackets.collectAsState()
    /** 本书全部标注（书签/划线/笔记），抽屉列表 + 正文着色都读它 */
    var annotations by remember { mutableStateOf(emptyList<HearAnnotation>()) }
    /** 当前章保存到第几句：听书连播进章优先对齐正在朗读的位置，防止瞬间跳回旧阅读锚点 */
    var savedSentence by remember(bookId, reader.chapter) {
        val isListeningHere = hearMode && (play.playing || play.preparing || play.chapter == reader.chapter)
        val initSent = if (isListeningHere) {
            playingSentence.takeIf { it >= 0 }
                ?: (if (play.chapter == reader.chapter) reader.groups.getOrNull(play.curGroup)?.first else null)
                ?: 0
        } else {
            vm.anchorFor(reader.chapter) ?: 0
        }
        mutableStateOf(initSent)
    }
    var jumpTick by remember(reader.chapter) { mutableStateOf(0) }
    /** 搜索跳转后短暂锁住锚点：别让滚动位置的段首立刻覆盖精确句号 */
    var holdAnchor by remember(bookId, reader.chapter) { mutableStateOf(false) }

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
    val bookMeta = vm.book.collectAsState().value
    val totalChapters = bookMeta?.chapters?.size ?: 0
    val sentenceCount = reader.sentences.size.coerceAtLeast(1)

    // ===== 连续章节流（滚动模式无缝续读）：打开章 + 按需追加的相邻章 =====
    // 滚动列表装的不是"当前章段落"，而是摊平的流 item（每章一个标题 item + 若干段落 item）。
    // 高亮/选区/划线仍只作用于 reader.chapter 的段落；跨到新章只更新会话章号，不重载正文。
    var stream by remember(bookId, reader.chapter) {
        mutableStateOf(
            listOf(
                StreamChapter(
                    chapter = reader.chapter,
                    title = reader.title,
                    sentences = reader.sentences,
                    paras = if (reader.paragraphs.isNotEmpty()) reader.paragraphs
                    else if (reader.sentences.isNotEmpty()) listOf(0 until reader.sentences.size)
                    else emptyList(),
                )
            )
        )
    }
    var loadingStream by remember(bookId) { mutableStateOf(false) }

    /** 流 item 摊平：每章先一个标题 item，再是段落 item（key 带章号，跨章不冲突） */
    val streamItems = remember(stream) {
        val out = ArrayList<StreamItem>(stream.sumOf { it.paras.size + 1 })
        for (sc in stream) {
            out.add(StreamItem.Title(sc.chapter, splitChapterTitle(sc.title)))
            sc.paras.forEachIndexed { pi, r -> out.add(StreamItem.Para(sc.chapter, pi, r)) }
        }
        out
    }

    /** 可见首 item 所在的章（滚动模式的"当前可见章"） */
    val streamChapter: Int = streamItems.getOrNull(firstVisiblePara)?.chapter ?: reader.chapter
    val streamData: StreamChapter? = remember(stream, streamChapter) {
        stream.firstOrNull { it.chapter == streamChapter }
    }
    /** 可见首 item 在该章内的首句号（标题 item = 0） */
    val streamSentence: Int = remember(streamData, firstVisiblePara, streamItems) {
        val v = streamItems.getOrNull(firstVisiblePara)
        if (v is StreamItem.Para) streamData?.paras?.getOrNull(v.paraIdx)?.first ?: 0 else 0
    }
    val streamCount: Int = (streamData?.sentences?.size ?: 0).coerceAtLeast(1)
    /** 滚动模式的进度章号（分页仍用打开章） */
    val progressChapter = if (isPaged) reader.chapter else streamChapter

    /** (章, 段) → 流 item 下标，找不到返回 -1 */
    fun streamItemIndex(chapter: Int, paraIdx: Int): Int =
        streamItems.indexOfFirst { it is StreamItem.Para && it.chapter == chapter && it.paraIdx == paraIdx }

    /** 章正文解析（流式追加用）：和打开章同一份规则/分组口径，解析放后台线程 */
    suspend fun parseStreamChapter(next: Int, b: BookMeta): StreamChapter? {
        val ch = vm.readChapterForPrefetch(bookId, next) ?: return null
        val rules = vm.replaceRules()
        val parsed = withContext(Dispatchers.Default) {
            ChapterLoader.parse(
                ch.title, ch.content,
                b.firstGroupSize.takeIf { it > 0 } ?: 120,
                b.groupSize.takeIf { it > 0 } ?: 400,
                rules,
            )
        }
        return StreamChapter(
            chapter = next, title = parsed.title, sentences = parsed.sentences,
            paras = parsed.paragraphs.ifEmpty {
                if (parsed.sentences.isNotEmpty()) listOf(0 until parsed.sentences.size) else emptyList()
            },
        )
    }

    /** 把下一章接进流里；流尾变化/已在流里就跳过 */
    fun loadNextIntoStream() {
        if (loadingStream || isPaged) return
        val b = bookMeta ?: return
        val next = (stream.lastOrNull()?.chapter ?: reader.chapter) + 1
        if (next >= b.chapters.size) return
        if (stream.any { it.chapter == next }) return
        loadingStream = true
        paneScope.launch {
            try {
                val sc = parseStreamChapter(next, b) ?: return@launch
                if ((stream.lastOrNull()?.chapter ?: reader.chapter) + 1 == next &&
                    stream.none { it.chapter == next }
                ) {
                    stream = stream + sc
                }
            } finally {
                loadingStream = false
            }
        }
    }

    /** 把上一章接进流头；前面加了若干 item，滚回原位置保持视觉不动 */
    fun loadPrevIntoStream(fromItem: Int) {
        if (loadingStream || isPaged) return
        val prev = (stream.firstOrNull()?.chapter ?: reader.chapter) - 1
        if (prev < 0) return
        if (stream.any { it.chapter == prev }) return
        val b = bookMeta ?: return
        loadingStream = true
        paneScope.launch {
            try {
                val sc = parseStreamChapter(prev, b) ?: return@launch
                if ((stream.firstOrNull()?.chapter ?: reader.chapter) - 1 == prev &&
                    stream.none { it.chapter == prev }
                ) {
                    val added = sc.paras.size + 1
                    stream = listOf(sc) + stream
                    try {
                        autoScrolling = true
                        runCatching { listState.scrollToItem((fromItem + added).coerceAtLeast(0)) }
                    } finally {
                        autoScrolling = false
                    }
                }
            } finally {
                loadingStream = false
            }
        }
    }

    /** 只保留 reader.chapter 与可见章 ±1；删掉头部的旧章后把滚动位置前移同样数量 */
    fun trimStream(vis: Int) {
        if (stream.size <= 1) return
        val keep = { c: Int -> c == reader.chapter || c in (vis - 1)..(vis + 1) }
        val dropHead = stream.takeWhile { !keep(it.chapter) }
        val tailDropped = stream.drop(dropHead.size).any { !keep(it.chapter) }
        if (dropHead.isEmpty() && !tailDropped) return
        val k = dropHead.sumOf { it.paras.size + 1 }
        stream = stream.drop(dropHead.size).filter { keep(it.chapter) }
        if (k > 0) paneScope.launch {
            try {
                autoScrolling = true
                runCatching { listState.scrollToItem((firstVisiblePara - k).coerceAtLeast(0)) }
            } finally {
                autoScrolling = false
            }
        }
    }
    val posInChapter = when {
        play.chapter == reader.chapter && playingSentence >= 0 ->
            playingSentence.coerceIn(0, sentenceCount - 1)
        isPaged -> {
            val ps = if (reader.paragraphs.isNotEmpty()) reader.paragraphs
            else listOf(0 until reader.sentences.size)
            (ps.getOrNull(firstVisiblePara)?.first ?: 0).coerceIn(0, sentenceCount - 1)
        }
        else -> streamSentence.coerceIn(0, streamCount - 1)
    }
    // 分页模式用真实页码，滚动模式用全书估算页码
    var pagerPage by remember { mutableStateOf(1 to 1) }
    var pagerSentence by remember(reader.chapter) { mutableStateOf(0) }
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current

    // 章内进度：分页模式按页算，滚动模式精确到段内滚动像素比例
    val density = LocalDensity.current
    val scrollWithinChapter = remember(streamData, firstVisiblePara, scrollItemFrac, streamItems) {
        val sd = streamData ?: return@remember 0f
        val totalC = sd.sentences.sumOf { it.length }.coerceAtLeast(1)
        val v = streamItems.getOrNull(firstVisiblePara)
        if (v !is StreamItem.Para || v.chapter != sd.chapter) return@remember 0f
        var before = 0
        for (p in 0 until v.paraIdx.coerceAtMost(sd.paras.size)) {
            before += sd.paras[p].sumOf { sd.sentences.getOrNull(it)?.length ?: 0 }
        }
        val curParaChars = sd.paras.getOrNull(v.paraIdx)
            ?.sumOf { sd.sentences.getOrNull(it)?.length ?: 0 } ?: 0
        ((before + scrollItemFrac * curParaChars) / totalC.toFloat()).coerceIn(0f, 1f)
    }
    val withinChapter = if (isPaged) {
        (pagerPage.first.toFloat() / pagerPage.second.coerceAtLeast(1)).coerceIn(0f, 1f)
    } else {
        scrollWithinChapter
    }
    val bookPct = if (totalChapters > 0)
        (((progressChapter + withinChapter) / totalChapters) * 100).toInt().coerceIn(0, 100) else 0

    // ===== 流式页数：分页测量器 / 视口 / 章页数表（移到此处以便页脚统计精确使用） =====
    val measurer = rememberTextMeasurer()
    val prefetchMeasurer = rememberTextMeasurer()
    var viewportW by remember { mutableStateOf(0f) }
    var viewportH by remember { mutableStateOf(0f) }

    // 真实每页字数估算：优先取已真实排版章节均值，其次按当前视口尺寸/字号/行距推算
    val estCharsPerPage = remember(bookMeta, pageCountTick, viewportW, viewportH, fontSize, lineHeight) {
        val chs = bookMeta?.chapters.orEmpty()
        val pagesMap = ChapterPages.pagesOf(bookId)
        var knownChars = 0
        var knownPages = 0
        for (i in chs.indices) {
            val p = pagesMap[i]
            if (p != null && p > 0) {
                knownChars += chs[i].chars
                knownPages += p
            }
        }
        if (knownPages > 0 && knownChars > 0) {
            (knownChars / knownPages).coerceAtLeast(120)
        } else if (viewportW > 0f && viewportH > 0f) {
            val padPx = with(density) { 40.dp.toPx() }
            val vPadPx = with(density) { 24.dp.toPx() }
            val fPx = with(density) { fontSize.sp.toPx() }.coerceAtLeast(10f)
            val lPx = with(density) { lineHeight.sp.toPx() }.coerceAtLeast(14f)
            val cols = ((viewportW - padPx) / fPx).coerceAtLeast(10f)
            val rows = ((viewportH - vPadPx) / lPx).coerceAtLeast(6f)
            (cols * rows * 0.85f).toInt().coerceAtLeast(140)
        } else {
            (fontSize * 22).coerceAtLeast(220)
        }
    }
    val chPageCounts = remember(bookMeta, pageCountTick, estCharsPerPage) {
        val chs = bookMeta?.chapters.orEmpty()
        val pagesMap = ChapterPages.pagesOf(bookId)
        IntArray(chs.size) { i ->
            pagesMap[i]
                ?: ((chs[i].chars + estCharsPerPage - 1) / estCharsPerPage).coerceAtLeast(1)
        }
    }
    val totalPage = remember(chPageCounts) { chPageCounts.sum().coerceAtLeast(1) }
    val pagesBeforeCur = remember(chPageCounts, progressChapter) {
        var s = 0
        for (i in 0 until progressChapter.coerceIn(0, chPageCounts.size)) s += chPageCounts[i]
        s
    }
    val curChPages = if (isPaged) {
        pagerPage.second.coerceAtLeast(1)
    } else {
        chPageCounts.getOrElse(progressChapter) { 1 }.coerceAtLeast(1)
    }
    val curPage = if (isPaged) {
        (pagesBeforeCur + pagerPage.first).coerceIn(1, totalPage)
    } else {
        val inCh = (1 + (withinChapter * (curChPages - 1)).roundToInt()).coerceIn(1, curChPages)
        (pagesBeforeCur + inCh).coerceIn(1, totalPage)
    }

    // 上拉抽屉与专注听书开关：旋转后保持当前视图
    var sheetOpen by rememberSaveable { mutableStateOf(false) }
    val focusListenMode by vm.focusListenMode.collectAsState()
    LaunchedEffect(hearMode) {
        if (!hearMode) vm.setFocusListenMode(false)
    }
    DisposableEffect(focusListenMode, sheetOpen, selectionActive, showSearch) {
        vm.suppressFloatingPill = focusListenMode || sheetOpen || selectionActive || showSearch
        onDispose { vm.suppressFloatingPill = false }
    }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val chapterTitles = remember(bookMeta) {
        bookMeta?.chapters?.map { it.title } ?: emptyList()
    }
    val sleepNow = vm.sleepMinutes.collectAsState()
    val statusText by vm.status.collectAsState()
    // 组内播放位置：单独一条流，只有抽屉进度滑块订阅，不触发正文重组

    val palette = READ_THEMES[themeIdx.coerceIn(0, READ_THEMES.size - 1)]
    val fontPath by settings.fontPath.collectAsState()
    // 关键：必须 remember。Typeface.createFromFile 很贵，
    // 而且新 FontFamily 会让分页器的 remember key 每帧变化 → 每帧重排全书
    val fontFamily = remember(fontPath, fontIdx) {
        HearBookFonts.family(fontPath)
            ?: READ_FONTS[fontIdx.coerceIn(0, READ_FONTS.size - 1)].second
    }

    // 把正在朗读的句子滚到屏幕中央：一次动画到位（先滚到顶部再回补会来回抽搐）
    var lastCentered by remember { mutableStateOf(-1) }
    // 听书跟读开关：开播 4 秒后才允许自动翻页，用户手动翻页/滚动就关掉
    var followOk by remember { mutableStateOf(false) }
    val centerOnSentence: suspend (Int) -> Unit = { index ->
        if (index >= 0 && index != lastCentered) {
            lastCentered = index
            try {
                autoScrolling = true
                val vh = listState.layoutInfo.let { it.viewportEndOffset - it.viewportStartOffset }
                if (vh > 0) {
                    val itemH = with(density) { lineHeight.sp.toPx() + 12.dp.toPx() }.toInt()
                    val offset = -((vh - itemH) * 0.42f).toInt().coerceAtLeast(0)
                    listState.animateScrollToItem(index, offset)
                } else {
                    listState.animateScrollToItem(index)
                }
            } catch (_: Throwable) {
            } finally {
                autoScrolling = false
            }
        }
    }

    // 进章定位（听书连播进章禁止被文本历史进度拉走瞬移，直接对齐播放起句）
    LaunchedEffect(reader.chapter) {
        val isListeningHere = hearMode && (play.playing || play.preparing || play.chapter == reader.chapter)
        val saved = if (isListeningHere) {
            playingSentence.takeIf { it >= 0 }
                ?: (if (play.chapter == reader.chapter) reader.groups.getOrNull(play.curGroup)?.first else null)
                ?: 0
        } else {
            vm.anchorFor(reader.chapter)
                ?: progress.textProgress(bookId)?.takeIf { it.first == reader.chapter }?.second
                ?: 0
        }
        savedSentence = saved
        pagerSentence = saved
        val target = saved.coerceIn(0, (reader.sentences.size - 1).coerceAtLeast(0))
        try {
            autoScrolling = true
            val ps = if (reader.paragraphs.isNotEmpty()) reader.paragraphs
            else listOf(0 until reader.sentences.size)
            val pi = TxtParser.paragraphIndexOf(ps, target).let { if (it < 0) 0 else it }
            val idx = streamItemIndex(reader.chapter, pi).takeIf { it >= 0 } ?: (pi + 1)
            listState.scrollToItem(idx)
        } catch (_: Throwable) {
        } finally {
            autoScrolling = false
        }
        lastCentered = -1
        if (isListeningHere) followOk = true
    }

    // 切换阅读方式（滚动 ⇄ 分页 ↔ 听书）时，把位置带到当前那一句
    LaunchedEffect(isPaged) {
        val target = when {
            play.chapter == reader.chapter && playingSentence >= 0 -> playingSentence
            pagerSentence > 0 -> pagerSentence
            else -> progress.textProgress(bookId)
                ?.takeIf { it.first == reader.chapter }?.second ?: return@LaunchedEffect
        }
        val ps = if (reader.paragraphs.isNotEmpty()) reader.paragraphs
        else listOf(0 until reader.sentences.size)
        val pi = TxtParser.paragraphIndexOf(ps, target).let { if (it < 0) 0 else it }
        val idx = streamItemIndex(reader.chapter, pi)
        if (idx >= 0) {
            try {
                autoScrolling = true
                listState.scrollToItem(idx)
            } catch (_: Throwable) {
            } finally {
                autoScrolling = false
            }
        }
    }

    // 章内阅读百分比落盘（目录里显示「已读 x%」）：滚动模式跟可见章走
    LaunchedEffect(reader.chapter, streamChapter, bookId) {
        snapshotFlow { (withinChapter * 100).toInt() }
            .debounce(800)
            .collect { pct -> progress.saveChapterPercent(bookId, progressChapter, pct) }
    }

    // 阅读 / 收听时长统计（已抽到 HearBookReadingStats.kt）
    ReadingStatsTracker(bookId)

    // 滚动状态只走 snapshotFlow：按视口上方 18% 探测线锚定当前可见章节及段内偏移，
    // 滑入新章立即更新页头章名并实时推进左下角页数统计
    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val vh = (info.viewportEndOffset - info.viewportStartOffset).coerceAtLeast(1)
            val probeY = info.viewportStartOffset + (vh * 0.18f).toInt()
            val anchor = info.visibleItemsInfo.firstOrNull { it.offset + it.size >= probeY }
                ?: info.visibleItemsInfo.firstOrNull()
            if (anchor != null) {
                val frac = ((-anchor.offset).toFloat() / anchor.size.coerceAtLeast(1)).coerceIn(0f, 1f)
                anchor.index to frac
            } else {
                listState.firstVisibleItemIndex to 0f
            }
        }.collect { (idx, frac) ->
            firstVisiblePara = idx
            scrollItemFrac = frac
        }
    }

    // 听书跟读（分页模式自动翻页）：用户一手动翻页/滚动就关掉，
    // 避免用户往回翻页查看时被朗读进度拽回去

    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling && !autoScrolling) {
                lastUserScrollAt = SystemClock.elapsedRealtime()
                followOk = false
            }
        }
    }

    // 搜索跳转后锁 5 秒锚点，避免防抖保存把精确句号覆盖成段首
    LaunchedEffect(holdAnchor) {
        if (holdAnchor) {
            kotlinx.coroutines.delay(5_000)
            holdAnchor = false
        }
    }

    // 快滑到底了就把下一章接进来；滑到流头就把上一章接进来（只滚动模式）
    LaunchedEffect(listState, stream.size, bookId, reader.chapter, isPaged) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { last ->
                if (isPaged || loadingStream) return@collect
                if (last >= streamItems.size - 6) loadNextIntoStream()
            }
    }
    LaunchedEffect(listState, stream.size, bookId, reader.chapter, isPaged) {
        snapshotFlow { listState.firstVisibleItemIndex }
            .collect { first ->
                if (isPaged || loadingStream) return@collect
                if (first == 0) loadPrevIntoStream(first)
            }
    }

    // 跨过章界：正在播音时只看上下文不抢切会话章节（否则 curCh 漂移导致下一波跟读乱跳）；
    // 纯阅读或暂停时才更新会话章号并裁掉远离章。
    LaunchedEffect(streamChapter, bookId) {
        if (isPaged || streamChapter == reader.chapter) return@LaunchedEffect
        clearSelection()
        if (play.playing && play.chapter >= 0) return@LaunchedEffect
        vm.saveReadingPosition(streamChapter, streamSentence)
        vm.setChapterWithoutReload(streamChapter, streamSentence)
        trimStream(streamChapter)
    }

    // 阅读进度落盘：滚动模式看列表，分页模式看当前页首句
    LaunchedEffect(reader.chapter, bookId, isPaged, stream.size) {
        if (isPaged) {
            snapshotFlow { pagerSentence }
                .drop(1)   // 丢掉首帧，避免覆盖已保存的位置
                .debounce(500)
                .collect { s ->
                    if (!holdAnchor) vm.saveReadingPosition(reader.chapter, s)
                }
        } else {
            snapshotFlow { listState.firstVisibleItemIndex }
                .debounce(700)
                .collect { item ->
                    if (holdAnchor) return@collect
                    val vi = streamItems.getOrNull(item) ?: return@collect
                    // 标题 item：保持上次位置，不覆盖
                    if (vi is StreamItem.Para) {
                        val sc = stream.firstOrNull { it.chapter == vi.chapter }
                        vm.saveReadingPosition(vi.chapter, sc?.paras?.getOrNull(vi.paraIdx)?.first ?: 0)
                    }
                }
        }
    }

    val playingHere = play.chapter == reader.chapter && play.playing
    val curSentence = if (play.chapter == reader.chapter) playingSentence else -1
    val curGroupRange = if (play.chapter == reader.chapter) reader.groups.getOrNull(play.curGroup) else null

    // ===== 流式页数视口回调已提前到 estCharsPerPage 之前 =====

    // 音量键归属：仅纯阅读模式且正文无遮挡时归阅读页翻页；
    // 听书模式 / 专注听 / 搜索 / 抽屉 / 选区 / 二级页打开时交还系统控制媒体音量。
    DisposableEffect(hearMode, focusListenMode, showSearch, sheetOpen, selectionActive, contentBlocked) {
        vm.volumeKeysArmed =
            !hearMode && !focusListenMode && !showSearch && !sheetOpen && !selectionActive && !contentBlocked
        onDispose { vm.volumeKeysArmed = false }
    }

    // 专注听书时按返回先退出专注回正文
    androidx.activity.compose.BackHandler(enabled = hearMode && focusListenMode && !sheetOpen) {
        vm.setFocusListenMode(false)
    }
    // 选区激活时按返回先清选区，不直接退出阅读页
    androidx.activity.compose.BackHandler(enabled = selectionActive) {
        clearSelection()
    }
    // 滚动模式音量键翻页：一次平滑滚一屏（分页模式由 PagedReader 自己消费同一份请求）
    LaunchedEffect(isPaged) {
        if (isPaged) return@LaunchedEffect
        vm.pageTurnRequests.collect { dir ->
            val dist = (if (viewportH > 0f) viewportH * 0.85f else 900f) * dir
            runCatching { listState.animateScrollBy(dist) }
        }
    }
    // 本章页数入表 + 通知页脚刷新
    val onChapterPageCount: (Int) -> Unit = { count ->
        if (count > 0) {
            ChapterPages.put(bookId, reader.chapter, count)
            vm.bumpPageCount()
        }
    }
    // 打开书籍后后台静默分页最前几章填表：不显示任何"计算中"，用户无感
    val densityNow = LocalDensity.current
    LaunchedEffect(bookId, reader.chapter, viewportH, fontIdx, fontPath, fontSize, lineHeight, paraGap) {
        if (viewportH <= 0f) return@LaunchedEffect
        val b = bookMeta ?: return@LaunchedEffect
        // 设置/捏合连续变化时只跑最后一次：否则点一下"＋"就会整章重排好几遍
        delay(350)
        val w = viewportW
        val h = viewportH
        val gapPx = with(densityNow) { paraGap.dp.toPx() }
        val rules = vm.replaceRules()
        withContext(Dispatchers.Default) {
            val styles = paginateStyles(fontSize, lineHeight, fontFamily)
            // 预排上一章、当前章与下一章：上下翻章可直接命中缓存无缝切出动画
            val cur = reader.chapter.coerceIn(0, (b.chapters.size - 1).coerceAtLeast(0))
            val from = (cur - 1).coerceAtLeast(0)
            val to = minOf(cur + 1, b.chapters.size - 1)
            for (i in from..to) {
                if (ChapterPages.has(bookId, i)) continue
                val ch = vm.readChapterForPrefetch(bookId, i) ?: continue
                // 与 BookOpener/PagedReader 共用同一替换规则解析口径，保证 PagerCache key 一致
                val parsed = ChapterLoader.parse(
                    ch.title, ch.content,
                    b.firstGroupSize.takeIf { it > 0 } ?: 80,
                    b.groupSize.takeIf { it > 0 } ?: 140,
                    rules,
                )
                val title = splitChapterTitle(parsed.title)
                val key = PagerCache.key(
                    i, parsed.sentences, parsed.paragraphs, fontSize, lineHeight, paraGap,
                    fontFamily, w.toInt(), h.toInt(), title,
                )
                val pages = PagerCache.getOrPut(key) {
                    paginate(
                        sentences = parsed.sentences, paras = parsed.paragraphs, measurer = prefetchMeasurer,
                        styleHead = styles.head, styleBody = styles.body,
                        widthPx = w, heightPx = h, blockGapPx = gapPx,
                        title = title,
                        titleStyle = styles.title,
                    )
                }
                ChapterPages.put(bookId, i, pages.size)
                vm.bumpPageCount()
            }
        }
    }
    // 排版参数变化 → 页数表作废（下次翻章/进章自然重算，同样是流式）
    LaunchedEffect(fontSize, lineHeight, paraGap, fontIdx, fontPath, readMode) {
        ChapterPages.clear(bookId)
        vm.bumpPageCount()
    }
    // 页头标题：跟随当前可见章（滚动模式下可能已经滚进下一章）
    val headerTitle = remember(reader.chapter, streamChapter, reader.title, streamData, bookMeta) {
        if (isPaged) splitChapterTitle(reader.title)
        else {
            val t = streamData?.title
                ?: bookMeta?.chapters?.getOrNull(streamChapter)?.title
                ?: reader.title
            splitChapterTitle(t)
        }
    }
    // 页脚页码：只按字数估，滚动/分页都跟着当前位置走，不会再"不动"
    val footerPages = curPage to totalPage

    // 跟读开关跟着播放状态走：没有近期手动滑走时立即跟读，刚手动滑过就等 3 秒回正倒计时
    LaunchedEffect(playingHere) {
        if (!playingHere) {
            followOk = false
        } else if (SystemClock.elapsedRealtime() - lastUserScrollAt >= 3000L) {
            followOk = true
        }
    }

    LaunchedEffect(play.curGroup, playingSentence, playingHere, selectionActive, followOk, streamItems.size) {
        if (!playingHere || selectionActive || isPaged || !followOk) return@LaunchedEffect
        if (SystemClock.elapsedRealtime() - lastUserScrollAt < 3000) return@LaunchedEffect
        val target = when {
            curSentence >= 0 -> curSentence
            curGroupRange != null -> curGroupRange.first
            else -> return@LaunchedEffect
        }
        // 只定位真实存在于当前流里的 (play.chapter, paraIdx)，找不到绝不拿 paraIdx+1 误跳到别的章
        val ps = if (reader.paragraphs.isNotEmpty()) reader.paragraphs
        else listOf(0 until reader.sentences.size)
        val paraIdx = TxtParser.paragraphIndexOf(ps, target).let { if (it < 0) 0 else it }
        val idx = streamItemIndex(reader.chapter, paraIdx)
        if (idx >= 0) centerOnSentence(idx)
    }

    // 手动滑走/翻走后超过 3 秒无操作：自动恢复跟读并回到正在播的那一章/那一句
    LaunchedEffect(lastUserScrollAt, followOk, play.playing, play.chapter, reader.chapter, selectionActive, sheetOpen, showSearch) {
        if (!hearMode || !play.playing || play.chapter < 0) return@LaunchedEffect
        if (selectionActive || sheetOpen || showSearch) return@LaunchedEffect
        if (followOk && reader.chapter == play.chapter) return@LaunchedEffect
        val elapsed = SystemClock.elapsedRealtime() - lastUserScrollAt
        val waitMs = (3000L - elapsed).coerceAtLeast(150L)
        delay(waitMs)
        if (!hearMode || !play.playing || selectionActive || sheetOpen || showSearch) return@LaunchedEffect
        if (reader.chapter != play.chapter) {
            vm.returnToPlayingReader()
        } else {
            lastCentered = -1
            followOk = true
            if (!isPaged) {
                val target = when {
                    curSentence >= 0 -> curSentence
                    curGroupRange != null -> curGroupRange.first
                    else -> -1
                }
                if (target >= 0) {
                    val ps = if (reader.paragraphs.isNotEmpty()) reader.paragraphs
                    else listOf(0 until reader.sentences.size)
                    val paraIdx = TxtParser.paragraphIndexOf(ps, target).let { if (it < 0) 0 else it }
                    val idx = streamItemIndex(reader.chapter, paraIdx)
                    if (idx >= 0) centerOnSentence(idx)
                }
            }
        }
    }

    // 取消长按选区时立即滚回/翻回正在听的句子，恢复跟随播放位置
    var wasSelecting by remember { mutableStateOf(false) }
    LaunchedEffect(selectionActive) {
        if (selectionActive) {
            wasSelecting = true
        } else if (wasSelecting) {
            wasSelecting = false
            lastCentered = -1
            if (playingHere) {
                lastUserScrollAt = 0L
                followOk = true
                val target = when {
                    curSentence >= 0 -> curSentence
                    curGroupRange != null -> curGroupRange.first
                    else -> -1
                }
                if (target >= 0 && !isPaged) {
                    val ps = if (reader.paragraphs.isNotEmpty()) reader.paragraphs
                    else listOf(0 until reader.sentences.size)
                    val paraIdx = TxtParser.paragraphIndexOf(ps, target).let { if (it < 0) 0 else it }
                    val idx = streamItemIndex(reader.chapter, paraIdx)
                    if (idx >= 0) centerOnSentence(idx)
                }
            }
        }
    }

    // 屏幕常亮：看书时常亮，听书时正常灭屏（省电）
    val hostActivity = androidx.activity.compose.LocalActivity.current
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

    // 用户一拖就停 3 秒自动滚动，别和手指抢
    val userDragging by listState.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(userDragging) {
        if (userDragging) lastUserScrollAt = SystemClock.elapsedRealtime()
    }
    // 自动滚动：纯阅读 + 滚动模式，按倍速匀速下滚（40dp/s 为 1.0 倍基准）
    LaunchedEffect(autoPage, autoScrollSpeed, isPaged, playingHere, streamChapter) {
        if (!autoPage || playingHere || isPaged) return@LaunchedEffect
        val pxPerSec = with(density) { 40.dp.toPx() } * autoScrollSpeed
        val tick = 50L
        while (true) {
            kotlinx.coroutines.delay(tick)
            if (SystemClock.elapsedRealtime() - lastUserScrollAt < 3000) continue
            // 到书尾：自动接下一章，而不是原地空转（流会自动追加）
            if (!listState.canScrollForward) {
                val total = vm.book.value?.chapters?.size ?: 0
                if (streamChapter + 1 < total) {
                    vm.openChapterForReading(streamChapter + 1)
                }
                return@LaunchedEffect
            }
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
                m.getOrPut(pi) { mutableListOf() }.add(Triple(r.first, r.exclusiveEnd(), depth))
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

    // 进度条拖动中：值为正在预览的位置，null = 没在拖。松手才真正 seek。
    var scrubChapter by remember { mutableStateOf<Float?>(null) }
    var scrubBook by remember { mutableStateOf<Float?>(null) }

    /** 本章内跳句（进度条松手/搜索框同章跳转共用）：分页重建到该句，滚动滚到该句所在段 */
    fun seekToSentence(sent: Int) {
        val s = sent.coerceIn(0, maxOf(0, reader.sentences.size - 1))
        holdAnchor = true
        paneScope.launch {
            vm.saveReadingPosition(reader.chapter, s)
            if (isPaged) {
                savedSentence = s
                jumpTick++
            } else {
                val pi = paraOfSentence(s)
                val idx = streamItemIndex(reader.chapter, pi)
                if (idx >= 0) {
                    try {
                        autoScrolling = true
                        listState.scrollToItem(idx)
                    } catch (_: Throwable) {
                    } finally {
                        autoScrolling = false
                    }
                }
            }
        }
    }

    fun addBookmarkAtCurrent() {
        val bmPlaying = play.chapter == reader.chapter && playingSentence >= 0
        val bmChapter = if (isPaged || bmPlaying) reader.chapter else streamChapter
        val bmSents = if (bmChapter == reader.chapter) reader.sentences
        else streamData?.takeIf { it.chapter == bmChapter }?.sentences ?: reader.sentences
        val sent = posInChapter.coerceIn(0, (bmSents.size - 1).coerceAtLeast(0))
        val off = bmSents.take(sent).sumOf { it.length }
        val snip = bmSents.getOrNull(sent).orEmpty()
        paneScope.launch {
            progress.addBookmark(
                bookId,
                HearBookmark(bmChapter, off, snip, System.currentTimeMillis()),
            )
            withContext(Dispatchers.Main) {
                android.widget.Toast.makeText(context, "已添加书签", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** 长按正文：阅读与听书均进入标准文本选区（上下角标，点击别处自动取消），听书模式操作条含「从此句朗读」 */
    fun handleLongPress(paraIdx: Int, absChar: Int) {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        val (lo, hi) = sentenceSelectionAt(paraIdx, absChar, paras, reader.sentences)
        selStart = lo
        selEnd = hi
    }

    var chapterNavDir by remember { mutableStateOf(0) }
    var lastAnimChapter by remember { mutableStateOf(reader.chapter) }
    LaunchedEffect(reader.chapter) {
        chapterNavDir = when {
            reader.chapter > lastAnimChapter -> 1
            reader.chapter < lastAnimChapter -> -1
            else -> 0
        }
        lastAnimChapter = reader.chapter
    }

    androidx.activity.compose.BackHandler(enabled = sheetOpen) {
        sheetOpen = false
    }

    Box(Modifier.fillMaxSize()) {
        ReaderBackgroundSurface(
            bgColor = palette.bg,
            bgTexture = bgTexture,
            textureAlpha = textureAlpha,
            bgBitmap = bgBitmap,
            bgAlpha = bgAlpha,
            isNight = themeIdx == 2,
        )
        Column(Modifier.fillMaxSize()) {
            // 沉浸式阅读页头：仅静默展示当前章名（无多余固定图标按钮，点中心再唤出操作栏）
            Text(
                text = headerTitle,
                style = MaterialTheme.typography.labelSmall,
                color = palette.sub.copy(alpha = 0.72f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 2.dp),
            )

            val showPager = isPaged
            if (showPager) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    // 上下章切换保留顺滑横向/淡入翻页过渡；无动画模式则直接瞬切
                    AnimatedContent(
                        targetState = reader.chapter to jumpTick,
                        transitionSpec = {
                            val dir = when {
                                targetState.first > initialState.first -> 1
                                targetState.first < initialState.first -> -1
                                else -> 0
                            }
                            if (readMode == 3 || dir == 0) {
                                fadeIn(tween(1)) togetherWith fadeOut(tween(1))
                            } else {
                                (slideInHorizontally(tween(220)) { w -> dir * w / 3 } + fadeIn(tween(180))) togetherWith
                                    (slideOutHorizontally(tween(200)) { w -> -dir * w / 3 } + fadeOut(tween(160)))
                            }
                        },
                        label = "chapterTransition",
                    ) { _ ->
                        PagedReader(
                        chapter = progressChapter,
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
                            handleLongPress(paraIdx, absChar)
                        },
                        onPageLayouts = { layoutsMap ->
                            blockLayouts.clear()
                            blockLayouts.putAll(layoutsMap)
                        },
                        // 听书跟读：朗读翻出当前页时自动翻页；用户手动翻页或正在长按选字时锁定画面不跳页
                        followPlaying = playingHere && followOk && !selectionActive,
                        onUserPageTurn = {
                            followOk = false
                            lastUserScrollAt = SystemClock.elapsedRealtime()
                        },
                        // 双指缩放字号：Float 累加后再取整，<3% 的捏合也不会被吞
                        onFontZoom = { z ->
                            fontZoomAccum = (fontZoomAccum * z).coerceIn(
                                AppSettings.FONT_MIN.toFloat(),
                                AppSettings.FONT_MAX.toFloat(),
                            )
                            previewFont = fontZoomAccum.roundToInt()
                        },
                        onFontZoomEnd = { commitFontZoom() },
                        // 翻到本章头/尾时切章：直接按「当前正在看的章节」走，
                        // 不依赖播放状态（纯阅读时 curCh 是 -1，调 prevChapter/nextChapter 没反应）
                        onPrevChapter = {
                            if (reader.chapter > 0) {
                                if (hearMode) {
                                    // 听书中：切章要连播放一起换，否则文字走了声音还在原章
                                    vm.open(reader.chapter - 1, HearBookSession.OpenIntent.Listen(0))
                                } else {
                                    // 切上一章：看它的结尾，不是开头
                                    vm.openChapterForReading(
                                        reader.chapter - 1,
                                        atEnd = true
                                    )
                                }
                            } else {
                                android.widget.Toast.makeText(
                                    context, "已经是全书开头了",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        onNextChapter = {
                            val total = vm.book.value?.chapters?.size ?: 0
                            if (reader.chapter + 1 < total) {
                                if (hearMode) {
                                    vm.open(reader.chapter + 1, HearBookSession.OpenIntent.Listen(0))
                                } else {
                                    vm.openChapterForReading(reader.chapter + 1)
                                }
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
                        bgTexture = bgTexture,
                        textureAlpha = textureAlpha,
                        bgBitmap = bgBitmap,
                        bgAlpha = bgAlpha,
                        isNight = themeIdx == 2,
                    )
                    }
                }
            } else {
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .onSizeChanged { sz ->
                        viewportW = sz.width.toFloat()
                        viewportH = sz.height.toFloat()
                    }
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
                                        fontZoomAccum = (fontZoomAccum * zoom).coerceIn(
                                            AppSettings.FONT_MIN.toFloat(),
                                            AppSettings.FONT_MAX.toFloat(),
                                        )
                                        previewFont = fontZoomAccum.roundToInt()
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                            // 松手才落库：捏合结束统一写一次设置
                            commitFontZoom()
                        }
                    },
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 12.dp),
                // 段间距必须和分页模式一致（分页是每段 .padding(vertical = 9.dp) = 18dp），
                // 否则切换阅读/听书时正文密度会突然变化，看起来像被"压缩"了
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                // 连续章节流：每章一个标题 item + 若干段落 item，读完一章直接接出下一章。
                // 只有打开章（reader.chapter）的段落才有高亮/选区/划线/长按，其他章纯展示。
                items(streamItems.size, key = { i -> streamItems[i].key }) { idx ->
                    val item = streamItems[idx]
                    if (item is StreamItem.Title) {
                        // 番茄式章名：左对齐、比正文大一点、加粗，上下留白拉开章界；同样响应点击唤出菜单
                        Text(
                            item.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontSize = (fontSize + 2).sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.text,
                            textAlign = TextAlign.Start,
                            modifier = Modifier
                                .fillMaxWidth()
                                .pointerInput(item) {
                                    detectTapGestures(onTap = { sheetOpen = true })
                                }
                                .padding(top = 22.dp, bottom = 10.dp),
                        )
                    } else if (item is StreamItem.Para && item.chapter == reader.chapter) {
                        val pi = item.paraIdx
                        val range = item.range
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
                    // 手势回调不随播放态重启：用 updatedState 读最新值，避免闭包过期
                    val playingHereState = rememberUpdatedState(playingHere)
                    val playingSentenceState = rememberUpdatedState(curSentence)
                    var rootPos by remember(pi) { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }

                    DisposableEffect(pi, reader.chapter) {
                        onDispose { blockLayouts.remove(pi) }
                    }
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
                                        val frac =
                                            if (size.width > 0) pos.x / size.width else 0.5f
                                        when {
                                            frac < 0.24f -> paneScope.launch {
                                                val dist = if (viewportH > 0f) viewportH * 0.78f else 600f
                                                runCatching { listState.animateScrollBy(-dist) }
                                            }
                                            frac > 0.76f -> paneScope.launch {
                                                val dist = if (viewportH > 0f) viewportH * 0.78f else 600f
                                                runCatching { listState.animateScrollBy(dist) }
                                            }
                                            else -> sheetOpen = true
                                        }
                                    },
                                    onLongPress = { pos ->
                                        runCatching {
                                            val lr = layout ?: return@runCatching
                                            val abs = lr.getOffsetForPosition(pos)
                                                .coerceIn(0, lr.getLineEnd(lr.lineCount - 1))
                                            handleLongPress(pi, abs)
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
                    } else if (item is StreamItem.Para) {
                        // 相邻章段落：纯展示，不高亮不选区（点中间可开菜单，点左右平滑翻滚）
                        val sc = stream.firstOrNull { it.chapter == item.chapter }
                        val text = remember(item, sc) {
                            buildString {
                                for (si in item.range) append(sc?.sentences?.getOrNull(si).orEmpty())
                            }
                        }
                        Text(
                            text = text,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = (paraGap / 2).dp)
                                .pointerInput(item) {
                                    detectTapGestures(
                                        onTap = { pos ->
                                            val frac =
                                                if (size.width > 0) pos.x / size.width else 0.5f
                                            when {
                                                frac < 0.25f -> paneScope.launch {
                                                    val dist = if (viewportH > 0f) viewportH * 0.78f else 600f
                                                    runCatching { listState.animateScrollBy(-dist) }
                                                }
                                                frac > 0.75f -> paneScope.launch {
                                                    val dist = if (viewportH > 0f) viewportH * 0.78f else 600f
                                                    runCatching { listState.animateScrollBy(dist) }
                                                }
                                                else -> sheetOpen = true
                                            }
                                        }
                                    )
                                },
                            style = readerTextStyle(fontSize, lineHeight, fontFamily),
                            color = palette.text,
                        )
                    }
                }
            }
                // 底部渐变：正文在页脚处自然淡出（有自定义背景图时保持透明避免遮挡图片）
                if (bgBitmap == null) {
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
            }

            // 页脚：左下 已读页数/全书总页数，右下 时间 + 电量
            ReaderFooter(
                pageText = "${footerPages.first}/${footerPages.second}",
                color = palette.text,
            )
        }

        // 听书快捷状态（共享给专注听书页）
        val voiceState by vm.voice.collectAsState()
        val sleepModeVal by vm.sleepMode.collectAsState()
        val sleepLabel = sleepLabelOf(sleepModeVal, sleepNow.value)

        // 专注听书全屏播控视图（居中滚动歌词 + 右上角退出专注 / 退出听书）
        AnimatedVisibility(
            visible = hearMode && focusListenMode,
            enter = fadeIn(tween(180)) + slideInVertically { it / 8 },
            exit = fadeOut(tween(150)) + slideOutVertically { it / 8 },
            modifier = Modifier.fillMaxSize(),
        ) {
            val activeFocusSent = when {
                curSentence >= 0 -> curSentence
                curGroupRange != null -> curGroupRange.first
                else -> savedSentence
            }
            FocusListeningOverlay(
                bookName = bookMeta?.name.orEmpty(),
                chapterTitle = headerTitle,
                chapterIndex = reader.chapter,
                totalChapters = totalChapters,
                sentences = reader.sentences,
                activeSentence = activeFocusSent,
                palette = palette,
                playing = play.playing,
                preparing = play.preparing,
                speed = speed,
                sleepLabel = sleepLabel,
                modelId = voiceState.modelId,
                statusText = statusText,
                onBackToText = { vm.setFocusListenMode(false) },
                onExitHear = {
                    vm.setFocusListenMode(false)
                    onHearMode(false)
                },
                onTogglePlay = {
                    if (play.playing) vm.pause()
                    else if (play.chapter == reader.chapter && play.readyGroups > play.playBase) vm.resume()
                    else vm.playFromSentence(activeFocusSent)
                },
                onPrevChapter = {
                    if (reader.chapter > 0) vm.open(reader.chapter - 1, HearBookSession.OpenIntent.Listen(0))
                },
                onNextChapter = {
                    if (reader.chapter + 1 < totalChapters) vm.open(reader.chapter + 1, HearBookSession.OpenIntent.Listen(0))
                },
                onPlaySentence = { sentIdx -> vm.playFromSentence(sentIdx) },
                onCycleSpeed = { vm.setSpeed(nextQuickSpeedValue(speed)) },
                onCycleSleep = { cycleSleepTimer(vm, sleepModeVal, sleepNow.value, play.curGroup) },
                onSelectVoice = { mid, vid -> vm.setVoice(mid, vid, -1) },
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
                onSelectAll = {
                    // 全选本章：起点第 0 段第 0 字，终点最后一段末尾
                    val lastPi = paras.lastIndex.coerceAtLeast(0)
                    val lastLen = paras.getOrNull(lastPi)
                        ?.sumOf { reader.sentences.getOrNull(it)?.length ?: 0 } ?: 0
                    selStart = TextPos(0, 0)
                    selEnd = TextPos(lastPi, lastLen)
                },
                onShare = {
                    runCatching {
                        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(android.content.Intent.EXTRA_TEXT, selText)
                        }
                        context.startActivity(
                            android.content.Intent.createChooser(intent, "分享选区")
                        )
                    }
                    clearSelection()
                },
                onUnderline = {
                    val (lo, hi) = if (s0 <= e0) s0 to e0 else e0 to s0
                    val an = HearAnnotation(
                        chapter = progressChapter,
                        startParagraph = lo.paragraph, startChar = lo.char,
                        endParagraph = hi.paragraph, endChar = hi.char,
                        text = selText,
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
                onBookmark = {
                    // 书签记在"选区起点所在句"：跳转时按句落位，和搜索/目录行为一致
                    val lo = if (s0 <= e0) s0 else e0
                    val firstSent = paras.getOrNull(lo.paragraph)?.first ?: 0
                    val off = reader.sentences.take(firstSent).sumOf { it.length } + lo.char
                    val snip = reader.sentences.getOrNull(firstSent).orEmpty()
                    paneScope.launch {
                        progress.addBookmark(
                            bookId,
                            HearBookmark(reader.chapter, off, snip, System.currentTimeMillis()),
                        )
                        withContext(Dispatchers.Main) {
                            android.widget.Toast.makeText(context, "已添加书签", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                    clearSelection()
                },
                onPlayFrom = {
                    val lo = if (s0 <= e0) s0 else e0
                    val si = sentenceIndexAt(lo.paragraph, lo.char, paras, reader.sentences)
                    vm.playFromSentence(si)
                    clearSelection()
                },
                onCancel = { clearSelection() },
            )
        }

        // ===== 阅读器沉浸式菜单浮层（顶栏 + 底部面板联动动画，不挤压正文导致重排）=====
        val chapterChars = bookMeta?.chapters?.map { it.chars } ?: emptyList()
        // 与下方 locateBookPosition(chapterChars, frac) 保持同一套按字数换算口径，拖动时不会与松手落点错位
        val bookFrac = if (chapterChars.any { it > 0 }) {
            val curChChars = chapterChars.getOrElse(progressChapter) { 0 }.coerceAtLeast(0)
            val curOff = (withinChapter * curChChars).roundToInt().coerceIn(0, curChChars)
            ReadingProgress.bookFraction(chapterChars, progressChapter, curOff)
        } else if (totalPage > 0) {
            (curPage - 1).toFloat() / totalPage
        } else {
            0f
        }
        val scrubLabel = when {
            scrubBook != null -> {
                val (ch, _) = ReadingProgress.locateBookPosition(chapterChars, scrubBook!!)
                val t = bookMeta?.chapters?.getOrNull(ch)?.title?.take(10).orEmpty()
                "第${ch + 1}章 $t"
            }
            scrubChapter != null -> "第${reader.chapter + 1}章 ${(scrubChapter!! * 100).toInt()}%"
            else -> null
        }

        if (sheetOpen) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { sheetOpen = false }
            )
        }

        AnimatedVisibility(
            visible = sheetOpen,
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 4.dp,
                shadowElevation = 4.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .heightIn(min = 44.dp)
                        .padding(start = 2.dp, end = 6.dp, top = 2.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = { sheetOpen = false; onBack() },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                            contentDescription = "返回目录",
                        )
                    }
                    Row(
                        Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = headerTitle.ifEmpty { bookMeta?.name.orEmpty() },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Text(
                            text = "${progressChapter + 1}/${totalChapters.coerceAtLeast(1)}章",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    IconButton(
                        onClick = { addBookmarkAtCurrent() },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            Icons.Rounded.BookmarkBorder,
                            contentDescription = "加书签",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(
                        onClick = { sheetOpen = false; showSearch = true },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Search,
                            contentDescription = "书内搜索",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = sheetOpen,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            val lastSentence = (reader.sentences.size - 1).coerceAtLeast(0)
            Surface(
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 4.dp,
                shadowElevation = 8.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
            ) {
                ReaderDrawerContent(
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
                    chapter = progressChapter,
                    chapterTitles = chapterTitles,
                    chapterFraction = scrubChapter ?: withinChapter,
                    bookFraction = scrubBook ?: bookFrac,
                    chapterChars = chapterChars,
                    scrubLabel = scrubLabel,
                    onChapterScrub = { v ->
                        if (scrubChapter == null) holdAnchor = true
                        scrubChapter = v
                    },
                    onChapterScrubEnd = {
                        val frac = scrubChapter
                        scrubChapter = null
                        if (frac != null) {
                            val sent = (frac * reader.sentences.size).toInt()
                                .coerceIn(0, maxOf(0, reader.sentences.size - 1))
                            seekToSentence(sent)
                        }
                    },
                    onBookScrub = { v ->
                        if (scrubBook == null) holdAnchor = true
                        scrubBook = v
                    },
                    onBookScrubEnd = {
                        val frac = scrubBook
                        scrubBook = null
                        if (frac != null && chapterChars.isNotEmpty()) {
                            val (ch, off) = ReadingProgress.locateBookPosition(chapterChars, frac)
                            paneScope.launch {
                                if (ch == reader.chapter) {
                                    seekToSentence(ReadingProgress.sentenceAtOffset(reader.sentences, off))
                                } else {
                                    vm.jumpToOffset(
                                        ch, off,
                                        if (hearMode) HearBookSession.OpenIntent.Listen()
                                        else HearBookSession.OpenIntent.Read(),
                                    )
                                }
                            }
                        }
                    },
                    playing = play.playing,
                    sleepLabel = sleepLabel,
                    play = play,
                    positionMs = 0,
                    onFontSize = { v -> settings.setFontSize(v) },
                    onLineHeight = { v -> settings.setLineHeight(v) },
                    paraGap = paraGap,
                    onParaGap = { v -> settings.setParaGap(v) },
                    onTheme = { v -> settings.setReadTheme(v) },
                    onFont = { v -> settings.setReadFont(v) },
                    onFontPath = { p -> settings.setFontPath(p) },
                    onReadMode = { v -> settings.setReadMode(v) },
                    onHearMode = onHearMode,
                    onSpeed = { vm.setSpeed(it) },
                    onAutoPage = { v -> settings.setAutoPage(v) },
                    onAutoPageSec = { v -> settings.setAutoPageSec(v) },
                    onAutoScrollSpeed = { v -> settings.setAutoScrollSpeed(v) },
                    onOpenChapters = {
                        sheetOpen = false
                        vm.closeReader()
                    },
                    onSeekChapter = { ch ->
                        vm.open(
                            ch,
                            if (hearMode) HearBookSession.OpenIntent.Listen()
                            else HearBookSession.OpenIntent.Read(),
                        )
                    },
                    onTogglePlay = { vm.togglePlayPause() },
                    onSleepNext = { cycleSleepTimer(vm, sleepModeVal, sleepNow.value, play.curGroup) },
                    onSkipBrackets = { v ->
                        settings.setSkipBrackets(v)
                        vm.onAudioOptionChanged()
                    },
                    onPrevChapter = { vm.prevChapter() },
                    onNextChapter = { vm.nextChapter() },
                    onPrevSentence = {
                        if (play.chapter == reader.chapter) {
                            vm.playFromSentence((playingSentence - 1).coerceIn(0, lastSentence))
                        }
                    },
                    onNextSentence = {
                        if (play.chapter == reader.chapter) {
                            vm.playFromSentence((playingSentence + 1).coerceIn(0, lastSentence))
                        }
                    },
                    onNightToggle = {
                        settings.setReadTheme(if (themeIdx == 2) 1 else 2)
                    },
                    onSeekTo = { group, offset -> vm.seekTo(group, offset) },
                    brightness = brightness,
                    onBrightness = { brightness = it },
                    orientation = orientation,
                    onOrientation = { v -> settings.setOrientation(v) },
                    fullscreen = fullscreen,
                    onFullscreen = { fullscreen = it },
                    script = bookMeta?.script ?: ScriptConverter.ORIG,
                    statusText = statusText,
                    bgTexture = bgTexture,
                    onBgTexture = { v -> settings.setBgTexture(v) },
                    textureOpacity = textureOpacity,
                    onTextureOpacity = { v -> settings.setTextureOpacity(v) },
                    bgImagePath = bgImagePath,
                    onPickBgImage = { pickBgImage.launch("image/*") },
                    onClearBgImage = {
                        val p = bgImagePath
                        settings.setBgImagePath("")
                        if (p.isNotEmpty()) paneScope.launch(Dispatchers.IO) { runCatching { File(p).delete() } }
                    },
                    bgOpacity = bgOpacity,
                    onBgOpacity = { v -> settings.setBgOpacity(v) },
                    onScript = { v ->
                        paneScope.launch {
                            vm.switchScript(bookId, v)
                            withContext(Dispatchers.Main) {
                                android.widget.Toast.makeText(
                                    context,
                                    "已切换为${ScriptConverter.label(v)}，旧划线位置可能轻微漂移",
                                    android.widget.Toast.LENGTH_LONG,
                                ).show()
                            }
                        }
                    },
                )
            }
        }
    }

    if (showSearch) {
        val bk = bookMeta   // 用组合里已经 collectAsState 好的，别再读 StateFlow.value
        if (bk != null) {
            HearBookSearchDialog(
                book = bk,
                chapter = progressChapter,
                chapterSentences = reader.sentences,
                onDismiss = { showSearch = false },
                onJump = { ch, sent ->
                    holdAnchor = true
                    if (ch == reader.chapter) {
                        vm.saveReadingPosition(ch, sent)
                        if (isPaged) {
                            // 分页模式：用新起点重建分页器，落到包含该句的那一页
                            savedSentence = sent
                            jumpTick++
                        } else {
                            // 滚动模式：列表项是流 item（每章一个标题 item + 段落），先映射下标
                            val para = reader.paragraphs.indexOfFirst { sent in it }.coerceAtLeast(0)
                            paneScope.launch {
                                runCatching {
                                    listState.scrollToItem(
                                        streamItemIndex(ch, para).takeIf { it >= 0 } ?: (para + 1)
                                    )
                                }
                            }
                        }
                    } else {
                        // 跨章：先按目标章正文换算偏移，否则会落到章首
                        paneScope.launch {
                            vm.jumpTo(
                                ch, sent,
                                if (hearMode) HearBookSession.OpenIntent.Listen()
                                else HearBookSession.OpenIntent.Read(),
                            )
                        }
                    }
                }
            )
        }
    }
}

/** 选区操作条：阅读模式展示「划线/复制/书签」，听书模式增加「从此句朗读」；点别处自动取消 */
@Composable
internal fun SelectionActionBar(
    charCount: Int,
    hearMode: Boolean,
    modifier: Modifier = Modifier,
    onUnderline: () -> Unit,
    onBookmark: () -> Unit,
    onCopy: () -> Unit,
    onPlayFrom: () -> Unit,
    onCancel: () -> Unit = {},
    onShare: () -> Unit = {},
    onSelectAll: () -> Unit = {},
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp,
        shadowElevation = 6.dp,
        shape = RoundedCornerShape(18.dp),
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(
                "已选 $charCount 字 · 拖动首尾角标微调",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
            Spacer(Modifier.height(4.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                SelAction("划线", onUnderline, Modifier.weight(1f))
                SelAction("复制", onCopy, Modifier.weight(1f))
                SelAction("书签", onBookmark, Modifier.weight(1f))
                if (hearMode) {
                    SelAction("从此句朗读", onPlayFrom, Modifier.weight(1.25f))
                }
            }
        }
    }
}

@Composable
internal fun SelAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .sizeIn(minWidth = 44.dp, minHeight = 44.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClickLabel = text, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = text }
            .padding(horizontal = 4.dp, vertical = 6.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 连续章节流里的一章：解析好的句子 + 段落，可直接渲染 */
internal data class StreamChapter(
    val chapter: Int,
    val title: String,
    val sentences: List<String>,
    val paras: List<IntRange>,
)

/** 滚动列表的摊平 item：每章先一个标题 item，再是段落 item（key 带章号，跨章不冲突） */
internal sealed interface StreamItem {
    val key: String
    val chapter: Int
    data class Title(override val chapter: Int, val title: String) : StreamItem {
        override val key: String get() = "t_$chapter"
    }
    data class Para(override val chapter: Int, val paraIdx: Int, val range: IntRange) : StreamItem {
        override val key: String get() = "${chapter}_$paraIdx"
    }
}

/** 「第909章第九场」→「第909章 第九场」：编号和章节名之间空一格 */
internal fun splitChapterTitle(title: String): String {
    val t = title.trim()
    if (t.isEmpty()) return t
    val m = CHAPTER_NO_PREFIX.find(t) ?: return t
    val name = m.groupValues[2].trim()
    return if (name.isEmpty()) m.groupValues[1] else "${m.groupValues[1]} $name"
}

internal val CHAPTER_NO_PREFIX =
    Regex("""^(第\s*[0-9一二三四五六七八九十百千万零〇两]+\s*[章回节卷集部篇])\s*(.+)$""")

internal val READ_BG_TEXTURES = listOf("纯净", "柔光书页", "宣纸微噪")

/**
 * 阅读背景统一层（三层正交解耦）：
 * 1) [bgColor]：仅决定底色；
 * 2) [bgBitmap] + [bgAlpha]：自定义背景图与图片透明度；
 * 3) [bgTexture] + [textureAlpha]：书籍质感与独立质感透明度，可与底色自由组合。
 */
@Composable
internal fun ReaderBackgroundSurface(
    bgColor: Color,
    bgTexture: Int,
    textureAlpha: Float,
    bgBitmap: androidx.compose.ui.graphics.ImageBitmap?,
    bgAlpha: Float,
    isNight: Boolean,
) {
    val paperGrainTile = remember(bgTexture, isNight) {
        if (bgTexture != 2) null
        else {
            val size = 128
            val pixels = IntArray(size * size)
            var seed = if (isNight) 0x5A17C931 else 0x3B91E4A7
            val inkRgb = if (isNight) 0x00FFFFFF else 0x00524330
            for (i in pixels.indices) {
                seed = seed * 1664525 + 1013904223
                val rnd = (seed ushr 24) and 0xFF
                val a = when {
                    rnd < 22 -> (22 - rnd)
                    rnd > 236 -> (rnd - 236)
                    else -> 0
                }
                pixels[i] = (a shl 24) or inkRgb
            }
            android.graphics.Bitmap.createBitmap(pixels, size, size, android.graphics.Bitmap.Config.ARGB_8888)
                .asImageBitmap()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(bgColor)
    ) {
        if (bgBitmap != null) {
            Image(
                bitmap = bgBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = bgAlpha.coerceIn(0.05f, 0.95f),
                modifier = Modifier.fillMaxSize(),
            )
            // 按背景图可见度动态叠加主题半透遮罩，保障任何相册照片都能清晰读字
            val veilAlpha = ((1f - bgAlpha) * 0.45f).coerceIn(0.08f, 0.55f)
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        if (isNight) Color.Black.copy(alpha = (veilAlpha + 0.25f).coerceAtMost(0.72f))
                        else bgColor.copy(alpha = veilAlpha)
                    )
            )
        }
        if (bgTexture > 0) {
            val strength = textureAlpha.coerceIn(0.05f, 1f)
            if (paperGrainTile != null) {
                val brush = remember(paperGrainTile) {
                    androidx.compose.ui.graphics.ShaderBrush(
                        androidx.compose.ui.graphics.ImageShader(
                            paperGrainTile,
                            androidx.compose.ui.graphics.TileMode.Repeated,
                            androidx.compose.ui.graphics.TileMode.Repeated,
                        )
                    )
                }
                Box(Modifier.fillMaxSize().background(brush, alpha = strength))
            }
            // 柔光书页 / 宣纸微噪共享的中心阅读柔光 + 极轻四周暗角（完全随质感透明度变化）
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                val centerHighlight = if (isNight) Color.White.copy(alpha = 0.04f * strength)
                else Color.White.copy(alpha = 0.28f * strength)
                val edgeShade = if (isNight) Color.Black.copy(alpha = 0.28f * strength)
                else Color(0xFF4A3D2C).copy(alpha = 0.11f * strength)
                drawRect(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to centerHighlight,
                            0.58f to Color.Transparent,
                            1.0f to edgeShade,
                        ),
                        center = androidx.compose.ui.geometry.Offset(size.width * 0.5f, size.height * 0.46f),
                        radius = maxOf(size.width, size.height) * 0.78f,
                    )
                )
            }
        }
    }
}

