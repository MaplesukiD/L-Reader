@file:OptIn(kotlinx.coroutines.FlowPreview::class)

package com.github.maplesukid.lreader.hearbook.reader

import com.github.maplesukid.lreader.core.data.AppSettings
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
import androidx.compose.runtime.Immutable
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import com.github.maplesukid.lreader.core.data.BookMeta
import com.github.maplesukid.lreader.core.data.ChapterCatalog
import com.github.maplesukid.lreader.core.data.ChapterContent
import com.github.maplesukid.lreader.core.data.ChapterLoader
import com.github.maplesukid.lreader.hearbook.ui.FocusListeningOverlay
import com.github.maplesukid.lreader.core.data.HearAnnotation
import com.github.maplesukid.lreader.core.data.HearBookLog
import com.github.maplesukid.lreader.core.data.HearBookProgress
import com.github.maplesukid.lreader.hearbook.ui.HearBookSearchDialog
import com.github.maplesukid.lreader.hearbook.session.HearBookSession
import com.github.maplesukid.lreader.hearbook.audio.HearBookTts
import com.github.maplesukid.lreader.hearbook.session.HearBookViewModel
import com.github.maplesukid.lreader.core.data.HearBookmark
import com.github.maplesukid.lreader.core.data.ReadingProgress
import com.github.maplesukid.lreader.core.data.ScriptConverter
import com.github.maplesukid.lreader.core.data.TextPos
import com.github.maplesukid.lreader.core.data.TxtParser
import com.github.maplesukid.lreader.hearbook.ui.cycleSleepTimer
import com.github.maplesukid.lreader.hearbook.ui.sleepLabelOf

// =====================================================================
// 正文阅读器
// =====================================================================

private data class ReaderPlaySnap(
    val chapter: Int = -1,
    val playing: Boolean = false,
    val preparing: Boolean = false,
    val curGroup: Int = 0,
    val readyGroups: Int = 0,
    val playBase: Int = 0,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
// 章节过渡的 AnimatedContent 内容 key 在外层 reader 状态上，不直接消费 targetState
@Suppress("UnusedContentLambdaTargetStateParameter")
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
    // 播放状态只投影正文关心的字段：合成进度/已知时长/groupBaseMs 变化不再触发整页 2000+ 行重组
    val play by remember(vm) {
        vm.play.map { st ->
            ReaderPlaySnap(
                chapter = st.chapter,
                playing = st.playing,
                preparing = st.preparing,
                curGroup = st.curGroup,
                readyGroups = st.readyGroups,
                playBase = st.playBase,
            )
        }.distinctUntilChanged()
    }.collectAsState(initial = ReaderPlaySnap())
    // 句级高亮/跟读只订阅这一条：phase/组号变化不经过它，正文少重组
    val playingSentence by vm.curSentence.collectAsState()
    // 设置单一来源：各页面不再镜像 remember，设置页改了这里自动跟
    val settingsContext = LocalContext.current
    val settings = remember(settingsContext) { AppSettings.get(settingsContext) }
    val pageCountTick by vm.pageCountTick.collectAsState()
    val orientation by settings.orientation.collectAsState()
    val themeIdxSetting by settings.readTheme.collectAsState()
    val themeAuto by settings.readThemeAuto.collectAsState()
    // 跟随系统深色：深色→水墨夜(2)，浅色→默认暖羊皮(1)；手动选主题会关掉自动
    val themeIdx = if (themeAuto) {
        if (androidx.compose.foundation.isSystemInDarkTheme()) 2 else 1
    } else {
        themeIdxSetting
    }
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
    // 滚动位置：rememberSaveable(bookId) 与 listState 同生命周期，切章时在 LaunchedEffect(reader.chapter) 显式复位。
    // 禁止把 reader.chapter 放进 key：否则切章会新建 MutableState，而 LaunchedEffect(listState) 仍往旧状态写入，
    // 导致新章 firstVisiblePara 永久卡在 0（页头章名不更新、抽屉「下一章」失效）。
    var firstVisiblePara by rememberSaveable(bookId) { mutableStateOf(0) }
    var scrollItemFrac by remember(bookId) { mutableStateOf(0f) }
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

    // ===== 选区：长按选一句，拖两端手柄精确到字（滚动模式支持边缘自动滚动与跨章连选） =====
    var selStart by remember { mutableStateOf<StreamTextPos?>(null) }
    var selEnd by remember { mutableStateOf<StreamTextPos?>(null) }
    var draggingSelHandle by remember { mutableStateOf(false) }
    var dragSelAnchor by remember { mutableStateOf<StreamTextPos?>(null) }
    val selectionActive = selStart != null && selEnd != null
    // 可见文本块注册表：分页模式存 blockLayouts；滚动模式按章分桶存快照表 streamBlockLayouts（新增章与重排均可实时触发选区角标更新）
    val blockLayouts = remember { mutableStateMapOf<Int, BlockLayout>() }
    val streamBlockLayouts = remember { mutableStateMapOf<Int, MutableMap<Int, BlockLayout>>() }

    fun clearSelection() {
        selStart = null
        selEnd = null
        draggingSelHandle = false
        dragSelAnchor = null
    }

    LaunchedEffect(bookId) {
        streamBlockLayouts.clear()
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

    // 流里每新增一章就登记该章精确的句首偏移（ChapterLoader.parse 的结果，含分隔符）。
    // 打开章由 ReadingSession.setContent 登记过；这里 starts 为空就跳过，
    // 绝不能拿句子长度累加去覆盖——那样每段少算分隔符，恢复位置会往回跳。
    LaunchedEffect(stream) {
        for (sc in stream) {
            if (sc.sentenceStarts.isNotEmpty()) vm.registerChapterStarts(sc.chapter, sc.sentenceStarts)
        }
    }

    val catalog = remember(bookMeta?.id, bookMeta?.chapters?.size, bookMeta?.script) {
        bookMeta?.let(ChapterCatalog::forBook)
    }

    /** 流 item 摊平：每章先一个标题 item，再是段落 item（key 带章号，跨章不冲突） */
    val streamItems = remember(stream, catalog) {
        ReaderStreamLogic.flatten(stream) { sc ->
            catalog?.displayTitle(sc.chapter) ?: splitChapterTitle(sc.title)
        }
    }

    /** 可见首 item 所在的章（滚动模式的"当前可见章"）；按流长钳位防止切章首帧读到旧章越界下标 */
    val safeFirstVisiblePara = firstVisiblePara.coerceIn(0, (streamItems.size - 1).coerceAtLeast(0))
    val streamChapter: Int = streamItems.getOrNull(safeFirstVisiblePara)?.chapter ?: reader.chapter
    val streamData: StreamChapter? = remember(stream, streamChapter) {
        stream.firstOrNull { it.chapter == streamChapter }
    }
    /** 可见首 item 在该章内的首句号（标题 item = 0） */
    val streamSentence: Int = remember(streamData, safeFirstVisiblePara, streamItems) {
        val v = streamItems.getOrNull(safeFirstVisiblePara)
        if (v is StreamItem.Para) streamData?.paras?.getOrNull(v.paraIdx)?.first ?: 0 else 0
    }
    val streamCount: Int = (streamData?.sentences?.size ?: 0).coerceAtLeast(1)
    /** 滚动模式的进度章号（分页仍用打开章） */
    val progressChapter = if (isPaged) reader.chapter else streamChapter

    /** 章标题 item 下标，找不到返回 -1 */
    fun streamTitleIndex(chapter: Int): Int =
        ReaderStreamLogic.titleIndex(streamItems, chapter)

    /** (章, 段) → 流 item 下标，找不到返回 -1 */
    fun streamItemIndex(chapter: Int, paraIdx: Int): Int =
        ReaderStreamLogic.paraIndex(streamItems, chapter, paraIdx)

    /** 章正文解析（流式追加用）：和打开章同一份规则/分组口径，解析放后台线程 */
    suspend fun parseStreamChapter(next: Int, b: BookMeta): StreamChapter? {
        val ch = vm.readChapterForPrefetch(bookId, next) ?: return null
        val rules = vm.replaceRules()
        val parsed = withContext(Dispatchers.Default) {
            ChapterLoader.parse(
                ch.title, ch.content,
                b.firstGroupSize.takeIf { it > 0 } ?: HearBookTts.DEFAULT_FIRST_GROUP_SIZE,
                b.groupSize.takeIf { it > 0 } ?: 400,
                rules,
            )
        }
        return StreamChapter(
            chapter = next, title = parsed.title, sentences = parsed.sentences,
            paras = parsed.paragraphs.ifEmpty {
                if (parsed.sentences.isNotEmpty()) listOf(0 until parsed.sentences.size) else emptyList()
            },
            sentenceStarts = parsed.sentenceStarts,
        )
    }

    /** 把下一章接进流里；流尾变化/已在流里就跳过 */
    fun loadNextIntoStream() {
        if (loadingStream || isPaged) return
        val b = bookMeta ?: return
        val next = ReaderStreamLogic.nextChapterToLoad(stream, reader.chapter, b.chapters.size) ?: return
        loadingStream = true
        paneScope.launch {
            try {
                val sc = parseStreamChapter(next, b) ?: return@launch
                ReaderStreamLogic.planAppend(stream, reader.chapter, sc)?.let { updated ->
                    stream = updated
                }
            } finally {
                loadingStream = false
            }
        }
    }

    /**
     * 把上一章接进流头并向上平滑露出上一章末尾（方案 A：无缝接着滑）：
     * 1. 等待重组带超时保护，彻底杜绝 loadingStream/autoScrolling 永久卡死；
     * 2. 先接管触摸过拉锁再精确定位到原当前章位置，避免 scrollToItem 被 UserInput 静默取消；
     * 3. 紧接着向上平滑滚出 [revealPx]，让上一章结尾自然露在当前章标题上方。
     */
    fun loadPrevIntoStream(revealPx: Float, onUserPrevTriggered: () -> Unit = {}) {
        if (loadingStream || isPaged) return
        val prev = ReaderStreamLogic.prevChapterToLoad(stream, reader.chapter) ?: return
        val b = bookMeta ?: return
        loadingStream = true
        paneScope.launch {
            try {
                val sc = parseStreamChapter(prev, b) ?: return@launch
                val plan = ReaderStreamLogic.planPrepend(
                    stream = stream,
                    fallbackChapter = reader.chapter,
                    prevChapter = sc,
                    currentFirstIndex = listState.firstVisibleItemIndex,
                    currentFirstOffset = listState.firstVisibleItemScrollOffset,
                ) ?: return@launch
                onUserPrevTriggered()
                stream = plan.newStream
                try {
                    autoScrolling = true
                    settlePrependedChapterAndReveal(
                        listState = listState,
                        plan = plan,
                        revealPx = revealPx,
                    ) { settledIdx ->
                        firstVisiblePara = settledIdx
                    }
                } finally {
                    autoScrolling = false
                }
            } finally {
                loadingStream = false
            }
        }
    }

    /** 只保留 reader.chapter 与可见章 ±1；选区激活期间暂缓裁切防止跨章选区被截断或列表下标突变 */
    fun trimStream(vis: Int) {
        if (selectionActive) return
        val plan = ReaderStreamLogic.planTrim(
            stream = stream,
            anchorChapter = reader.chapter,
            visibleChapter = vis,
            currentFirstIndex = listState.firstVisibleItemIndex,
            currentFirstOffset = listState.firstVisibleItemScrollOffset,
        ) ?: return
        val expectedTotal = ReaderStreamLogic.totalItems(plan.newStream)
        stream = plan.newStream
        if (plan.removedHeadItems > 0) paneScope.launch {
            try {
                autoScrolling = true
                withTimeoutOrNull(500L) {
                    snapshotFlow { listState.layoutInfo.totalItemsCount }
                        .first { it <= expectedTotal }
                }
                runCatching { listState.scrollToItem(plan.newFirstIndex, plan.newFirstOffset) }
                firstVisiblePara = plan.newFirstIndex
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
    val scrollWithinChapter = remember(streamData, safeFirstVisiblePara, scrollItemFrac, streamItems) {
        chapterScrollFraction(streamData, streamItems, safeFirstVisiblePara, scrollItemFrac)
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
    var scrollRootPos by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }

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
    val chPagePrefix = remember(chPageCounts) {
        IntArray(chPageCounts.size + 1).apply {
            for (i in chPageCounts.indices) this[i + 1] = this[i] + chPageCounts[i]
        }
    }
    val totalPage = (chPagePrefix.lastOrNull() ?: 0).coerceAtLeast(1)
    // 总页数 = 已实测章精确 + 未测章按平均字数估算。没测全时页脚加 ≈，
    // 否则页数会随着阅读不断跳变，看着像进度不准
    val pagesEstimated = remember(bookMeta, pageCountTick) {
        val n = bookMeta?.chapters?.size ?: 0
        n > 0 && ChapterPages.pagesOf(bookId).size < n
    }
    val pagesBeforeCur = chPagePrefix[progressChapter.coerceIn(0, chPageCounts.size)]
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
        loadingStream = false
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
            val idx = if (target <= 0) {
                // 章首（含上下章切换）必须定位到本章标题 item，让章节主标题完整露出来
                streamTitleIndex(reader.chapter).takeIf { it >= 0 } ?: 0
            } else {
                val ps = if (reader.paragraphs.isNotEmpty()) reader.paragraphs
                else listOf(0 until reader.sentences.size)
                val pi = TxtParser.paragraphIndexOf(ps, target).let { if (it < 0) 0 else it }
                streamItemIndex(reader.chapter, pi).takeIf { it >= 0 } ?: (pi + 1)
            }
            listState.scrollToItem(idx)
            firstVisiblePara = idx
            scrollItemFrac = 0f
        } catch (_: Throwable) {
        } finally {
            autoScrolling = false
        }
        lastCentered = -1
        if (isListeningHere && play.chapter == reader.chapter) {
            followOk = true
        } else if (hearMode && play.playing && play.chapter >= 0 && play.chapter != reader.chapter) {
            // 播音中通过目录/搜索等跳到其他章：刷新计时并关闭跟读，保证完整给足 3 秒浏览窗口，绝不 150ms 瞬拉回去
            lastUserScrollAt = SystemClock.elapsedRealtime()
            followOk = false
        }
    }

    // 切换阅读方式（滚动 ⇄ 分页 ↔ 听书）时，把位置带到当前那一句
    LaunchedEffect(isPaged) {
        val target = when {
            play.chapter == reader.chapter && playingSentence >= 0 -> playingSentence
            pagerSentence > 0 -> pagerSentence
            else -> progress.textProgress(bookId)
                ?.takeIf { it.first == reader.chapter }?.second ?: return@LaunchedEffect
        }
        val idx = if (target <= 0) {
            streamTitleIndex(reader.chapter)
        } else {
            val ps = if (reader.paragraphs.isNotEmpty()) reader.paragraphs
            else listOf(0 until reader.sentences.size)
            val pi = TxtParser.paragraphIndexOf(ps, target).let { if (it < 0) 0 else it }
            streamItemIndex(reader.chapter, pi)
        }
        if (idx >= 0) {
            try {
                autoScrolling = true
                listState.scrollToItem(idx)
                firstVisiblePara = idx
                scrollItemFrac = 0f
            } catch (_: Throwable) {
            } finally {
                autoScrolling = false
            }
        }
    }

    // 章内阅读百分比落盘（目录里显示「已读 x%」）：滚动模式跟可见章走。
    // 状态必须读在 snapshotFlow 里：withinChapter 是组合期算好的 val，
    // 捕获进 flow 只会拿到进这一章那一刻的值（之前「已读 %」永远不前进就是这个原因）。
    LaunchedEffect(bookId, isPaged, reader.chapter, streamChapter, streamData, streamItems) {
        val chapter = if (isPaged) reader.chapter else streamChapter
        snapshotFlow {
            val within = if (isPaged) {
                (pagerPage.first.toFloat() / pagerPage.second.coerceAtLeast(1)).coerceIn(0f, 1f)
            } else {
                chapterScrollFraction(streamData, streamItems, firstVisiblePara, scrollItemFrac)
            }
            (within * 100).toInt()
        }
            .debounce(800)
            .collect { pct -> if (chapter >= 0) progress.saveChapterPercent(bookId, chapter, pct) }
    }

    // 阅读 / 收听时长统计（已抽到 HearBookReadingStats.kt）
    ReadingStatsTracker(bookId)

    // 滚动状态只走 snapshotFlow：按视口上方 18% 探测线锚定当前可见章节及段内偏移，
    // 滑入新章立即更新页头章名并实时推进左下角页数统计
    LaunchedEffect(listState, bookId) {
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
            // 每帧写这两个状态会让 2100 行的 ReaderPane 每帧重组（快滑掉帧的主因之一）。
            // 段没变、滚动比例变化又不到 2% 就不刷新，页脚/进度条肉眼看不出差别。
            if (idx == firstVisiblePara && abs(frac - scrollItemFrac) < 0.02f) return@collect
            firstVisiblePara = idx
            scrollItemFrac = frac
        }
    }

    // 听书跟读（分页模式自动翻页）：用户一手动翻页/滚动就关掉，
    // 避免用户往回翻页查看时被朗读进度拽回去

    LaunchedEffect(listState, bookId) {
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

    // 快滑到底了就把下一章接进来（只滚动模式）；流头拼入上一章改为由顶部下拉 NestedScrollConnection 精确触发，
    // 避免章首向下阅读或轻触顶部时误加载上一章
    LaunchedEffect(listState, stream.size, bookId, reader.chapter, isPaged) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { last ->
                if (isPaged || loadingStream) return@collect
                if (last >= streamItems.size - 6) loadNextIntoStream()
            }
    }

    // 跨过章界：正在播音时只看上下文不抢切会话章节（否则 curCh 漂移导致下一波跟读乱跳）；
    // 纯阅读或暂停时先切会话章号并同步偏移表再落盘；选区激活时保留选区以支持跨章拖拽复制。
    LaunchedEffect(streamChapter, bookId) {
        if (isPaged || streamChapter == reader.chapter) return@LaunchedEffect
        if (play.playing && play.chapter >= 0) return@LaunchedEffect
        vm.setChapterWithoutReload(streamChapter, streamSentence)
        vm.saveReadingPosition(streamChapter, streamSentence)
        if (!selectionActive) trimStream(streamChapter)
    }

    // 退出阅读页 / App 退到后台（ON_PAUSE）立即兜底落盘一次，防止刚翻页 <500ms 未触发防抖时退出丢失进度
    val flushSaveCh = rememberUpdatedState(if (isPaged) reader.chapter else streamChapter)
    val flushSaveSent = rememberUpdatedState(if (isPaged) pagerSentence else streamSentence)
    DisposableEffect(bookId, context) {
        val owner = context as? androidx.lifecycle.LifecycleOwner
        val obs = androidx.lifecycle.LifecycleEventObserver { _, ev ->
            if (ev == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) {
                vm.saveReadingPosition(flushSaveCh.value, flushSaveSent.value)
            }
        }
        owner?.lifecycle?.addObserver(obs)
        onDispose {
            owner?.lifecycle?.removeObserver(obs)
            vm.saveReadingPosition(flushSaveCh.value, flushSaveSent.value)
        }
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
        // 滚动模式的视口是整块 Box（不是正文区），按它分页会把错误页数写进 ChapterPages，
        // 还会挤占 PagerCache，切到分页模式反而更容易看到"排版中…"
        if (!isPaged) return@LaunchedEffect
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
                    b.firstGroupSize.takeIf { it > 0 } ?: HearBookTts.DEFAULT_FIRST_GROUP_SIZE,
                    b.groupSize.takeIf { it > 0 } ?: 140,
                    rules,
                )
                val title = catalog?.displayTitle(i) ?: splitChapterTitle(parsed.title)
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
    // 排版参数变化 → 页数表作废（下次翻章/进章自然重算，同样是流式）。
    // key 用 committedFont：捏合过程中每帧的中间字号不作废已测页数，松手提交后清一次
    LaunchedEffect(committedFont, lineHeight, paraGap, fontIdx, fontPath, readMode) {
        if (previewFont != null) return@LaunchedEffect
        ChapterPages.clear(bookId)
        vm.bumpPageCount()
    }
    // 页头标题：跟随当前可见章（滚动模式下可能已经滚进下一章）
    val headerTitle = remember(isPaged, reader.chapter, streamChapter, reader.title, streamData, bookMeta, catalog) {
        val curCh = if (isPaged) reader.chapter else streamChapter
        catalog?.displayTitle(curCh) ?: if (isPaged) splitChapterTitle(reader.title)
        else {
            val t = streamData?.title
                ?: bookMeta?.chapters?.getOrNull(streamChapter)?.title
                ?: reader.title
            splitChapterTitle(t)
        }
    }
    // 页脚页码：只按字数估，滚动/分页都跟着当前位置走，不会再"不动"
    val footerPages = curPage to totalPage

    // 播放中显式跳转（跨章或跨多组 seek）时立刻把画面同步到新播放位置，不等 3 秒回正倒计时；
    // 仅在真正 playing 时触发：切章 preparing 期间 BookOpener 正在异步加载正文，此时绝不能抢调 returnToPlayingReader 撞废 openGen
    var lastTrackedPlayCh by remember { mutableStateOf(play.chapter) }
    var lastTrackedPlayGroup by remember { mutableStateOf(play.curGroup) }
    LaunchedEffect(play.chapter, play.curGroup, hearMode, play.playing) {
        val chChanged = play.chapter >= 0 && play.chapter != lastTrackedPlayCh
        val bigGroupJump = play.chapter == lastTrackedPlayCh &&
            kotlin.math.abs(play.curGroup - lastTrackedPlayGroup) > 1
        lastTrackedPlayCh = play.chapter
        lastTrackedPlayGroup = play.curGroup
        if (!hearMode || !play.playing) return@LaunchedEffect
        if (chChanged || bigGroupJump) {
            lastUserScrollAt = 0L
            lastCentered = -1
            followOk = true
            if (play.chapter >= 0 && play.chapter != reader.chapter) {
                vm.returnToPlayingReader()
            } else if (!isPaged) {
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
        if (SystemClock.elapsedRealtime() - lastUserScrollAt < 3000L) return@LaunchedEffect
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

    // 手动滑走/翻走/跳转后超过 3 秒无操作：自动恢复跟读并回到正在播的那一章/那一句（正在切章准备时不抢拉）
    LaunchedEffect(lastUserScrollAt, followOk, play.playing, play.preparing, play.chapter, reader.chapter, selectionActive, sheetOpen, showSearch) {
        if (!hearMode || !play.playing || play.preparing || play.chapter < 0) return@LaunchedEffect
        if (selectionActive || sheetOpen || showSearch) return@LaunchedEffect
        if (followOk && reader.chapter == play.chapter) return@LaunchedEffect
        val elapsed = SystemClock.elapsedRealtime() - lastUserScrollAt
        val waitMs = (3000L - elapsed).coerceAtLeast(150L)
        delay(waitMs)
        if (!hearMode || !play.playing || play.preparing || selectionActive || sheetOpen || showSearch) return@LaunchedEffect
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

    // 章节划线 → 段落下标 → 段内字符区间：分页模式缓存当前章，滚动模式按流内各章分别缓存
    val streamAnnotByCh = remember(annotations, stream, isPaged, reader.chapter, paras, reader.sentences) {
        val chaptersToMap: List<Triple<Int, List<IntRange>, List<String>>> = if (isPaged) {
            listOf(Triple(reader.chapter, paras, reader.sentences))
        } else {
            stream.map { sc -> Triple(sc.chapter, sc.paras, sc.sentences) }
        }
        buildMap {
            for ((chIdx, chParas, chSents) in chaptersToMap) {
                val chAnn = annotations.filter { it.chapter == chIdx }
                if (chAnn.isEmpty()) continue
                val m = HashMap<Int, MutableList<Triple<Int, Int, Int>>>()
                chAnn.forEach { a ->
                    val depth = overlapDepth(a, chAnn)
                    posRangesInParas(a.start, a.end, chParas, chSents).forEach { (pi, r) ->
                        m.getOrPut(pi) { mutableListOf() }.add(Triple(r.first, r.exclusiveEnd(), depth))
                    }
                }
                put(chIdx, m)
            }
        }
    }
    val annotSegmentsByPara = streamAnnotByCh[reader.chapter] ?: emptyMap()
    val scrollTextStyle = remember(fontSize, lineHeight, fontFamily) {
        readerTextStyle(fontSize, lineHeight, fontFamily)
    }
    // 选区 -> 各章各段字符区间（分页模式单章，滚动模式支持跨章连选）
    val streamSelPartsByCh = remember(selStart, selEnd, isPaged, stream) {
        val s = selStart
        val e = selEnd
        if (s == null || e == null || isPaged) emptyMap()
        else streamSelectionRanges(s, e, stream)
    }
    val selPartsByPara = remember(selStart, selEnd, isPaged, reader.chapter, paras, reader.sentences) {
        val s = selStart
        val e = selEnd
        if (s == null || e == null || !isPaged || s.chapter != reader.chapter || e.chapter != reader.chapter) emptyMap()
        else posRangesInParas(s.toTextPos(), e.toTextPos(), paras, reader.sentences)
            .groupBy({ it.first }, { it.second })
    }
    // 选区底色：固定肉色（主题色 16% 透明度在纸白背景上淡到看不见）
    val selSpanStyle = androidx.compose.ui.text.SpanStyle(
        background = androidx.compose.ui.graphics.Color(0x66FFAB91)
    )

    fun paraOfSentence(s: Int): Int =
        TxtParser.paragraphIndexOf(paras, s).let { if (it < 0) 0 else it }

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
    fun handleLongPress(chapter: Int, paraIdx: Int, absChar: Int) {
        val targetSc = if (!isPaged) stream.firstOrNull { it.chapter == chapter } else null
        val targetParas = targetSc?.paras ?: paras
        val targetSentences = targetSc?.sentences ?: reader.sentences
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        val (lo, hi) = sentenceSelectionAt(paraIdx, absChar, targetParas, targetSentences)
        selStart = StreamTextPos(chapter, lo.paragraph, lo.char)
        selEnd = StreamTextPos(chapter, hi.paragraph, hi.char)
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

            val pillAvoidBottomDp = if (hearMode && !focusListenMode && !vm.pillDocked) 86 else 0
            val showPager = isPaged
            if (showPager) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    // 入参快照：AnimatedContent 会把上一份 targetState 留到动画结束，
                    // 滑出的一侧就能渲染旧章正文。以前 content lambda 忽略 targetState、直接读外层
                    // reader.sentences，切章时新旧两侧都画新章，出现"新章首页复制一份滑走"的重影。
                    val pagerData = remember(reader.chapter, jumpTick) {
                        PagerSnapshot(
                            chapter = reader.chapter,
                            sentences = reader.sentences,
                            paragraphs = reader.paragraphs,
                            atEnd = reader.atEnd,
                        )
                    }
                    // 上下章切换跟随翻页方向（上下模式走纵滑、横翻模式走横滑、无动画瞬切）
                    AnimatedContent(
                        targetState = pagerData,
                        transitionSpec = {
                            val dir = when {
                                targetState.chapter > initialState.chapter -> 1
                                targetState.chapter < initialState.chapter -> -1
                                else -> 0
                            }
                            when {
                                readMode == 3 || dir == 0 ->
                                    fadeIn(tween(1)) togetherWith fadeOut(tween(1))
                                readMode == 4 ->
                                    (slideInVertically(tween(220)) { h -> dir * h / 3 } + fadeIn(tween(180))) togetherWith
                                        (slideOutVertically(tween(200)) { h -> -dir * h / 3 } + fadeOut(tween(160)))
                                else ->
                                    (slideInHorizontally(tween(220)) { w -> dir * w / 3 } + fadeIn(tween(180))) togetherWith
                                        (slideOutHorizontally(tween(200)) { w -> -dir * w / 3 } + fadeOut(tween(160)))
                            }
                        },
                        label = "chapterTransition",
                    ) { snap ->
                        PagedReader(
                        chapter = snap.chapter,
                        sentences = snap.sentences,
                        paragraphs = snap.paragraphs,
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
                        extraBottomPaddingDp = pillAvoidBottomDp,
                        paraGap = paraGap,
                        // 是否停在章尾随 ReaderState 传来，不再读可写全局变量
                        startAtEnd = snap.atEnd,
                        onCenterTap = { sheetOpen = true },
                        onLongPress = { paraIdx, absChar ->
                            handleLongPress(snap.chapter, paraIdx, absChar)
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
            // 滚动模式仅靠上下滑动浏览内容，单击正文任意区域只呼出菜单，不触发翻屏滚动
            val scrollRootPosNow = rememberUpdatedState(scrollRootPos)
            val scrollStreamNow = rememberUpdatedState(stream)
            val scrollLongPressNow = rememberUpdatedState(::handleLongPress)
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .onGloballyPositioned { coords ->
                        scrollRootPos = coords.positionInRoot()
                    }
                    .onSizeChanged { sz ->
                        viewportW = sz.width.toFloat()
                        viewportH = sz.height.toFloat()
                    }
                    // 统一点击与长按入口：正文、段间空隙、左右留白、文末空白全区域均可稳稳唤出选区或菜单
                    .pointerInput(viewportH) {
                        detectTapGestures(
                            onTap = {
                                sheetOpen = true
                            },
                            onLongPress = { pos ->
                                val rootPt = scrollRootPosNow.value + pos
                                var bestHit: Pair<Int, TextPos>? = null
                                var bestDist = Float.MAX_VALUE
                                for (sc in scrollStreamNow.value) {
                                    val layouts = streamBlockLayouts[sc.chapter] ?: continue
                                    if (layouts.isEmpty()) continue
                                    val hit = hitTestText(
                                        point = rootPt,
                                        layouts = layouts,
                                        paras = sc.paras,
                                        sentences = sc.sentences,
                                    ) ?: continue
                                    val b = layouts[hit.paragraph]
                                    val dist = if (b != null) {
                                        val top = b.root.y
                                        val bot = top + b.layout.size.height
                                        when {
                                            rootPt.y < top -> top - rootPt.y
                                            rootPt.y > bot -> rootPt.y - bot
                                            else -> 0f
                                        }
                                    } else Float.MAX_VALUE
                                    if (dist < bestDist) {
                                        bestDist = dist
                                        bestHit = sc.chapter to hit
                                        if (dist == 0f) break
                                    }
                                }
                                bestHit?.let { (hitCh, hit) ->
                                    scrollLongPressNow.value(hitCh, hit.paragraph, hit.char)
                                }
                            },
                        )
                    }
            ) {
            // 适度收敛滚动惯性（在系统默认 FlingBehavior 基础上微降初速度，划动更跟手不漂移）
            val defaultFling = androidx.compose.foundation.gestures.ScrollableDefaults.flingBehavior()
            val readerFling = remember(defaultFling) {
                object : androidx.compose.foundation.gestures.FlingBehavior {
                    override suspend fun androidx.compose.foundation.gestures.ScrollScope.performFling(
                        initialVelocity: Float,
                    ): Float = with(defaultFling) { performFling(initialVelocity * 0.82f) }
                }
            }
            val topPullThresholdPx = with(density) { 16.dp.toPx() }
            val topFlingVelocityPx = with(density) { 200.dp.toPx() }
            val minPrevRevealPx = with(density) { 96.dp.toPx() }
            val maxPrevRevealPx = with(density) { 260.dp.toPx() }
            val fallbackPrevRevealPx = with(density) { 160.dp.toPx() }
            val triggerLoadPrevNow = rememberUpdatedState {
                val revealPx = if (viewportH > 0f) {
                    (viewportH * 0.28f).coerceIn(minPrevRevealPx, maxPrevRevealPx)
                } else {
                    fallbackPrevRevealPx
                }
                loadPrevIntoStream(revealPx) {
                    if (hearMode && play.playing) {
                        lastUserScrollAt = SystemClock.elapsedRealtime()
                        followOk = false
                    }
                }
            }
            val readerChapterNow = rememberUpdatedState(reader.chapter)
            val topPullPrevConnection = remember(listState, topPullThresholdPx, topFlingVelocityPx) {
                createTopPullPrevConnection(
                    listState = listState,
                    pullThresholdPx = topPullThresholdPx,
                    flingVelocityThresholdPx = topFlingVelocityPx,
                    canTrigger = {
                        !autoScrolling &&
                            !loadingStream &&
                            ReaderStreamLogic.prevChapterToLoad(scrollStreamNow.value, readerChapterNow.value) != null
                    },
                    onTriggerPrev = { triggerLoadPrevNow.value() },
                )
            }
            LazyColumn(
                state = listState,
                flingBehavior = readerFling,
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(topPullPrevConnection),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = (12 + pillAvoidBottomDp).dp),
                // 段间距必须和分页模式一致（分页是每段 .padding(vertical = 9.dp) = 18dp），
                // 否则切换阅读/听书时正文密度会突然变化，看起来像被"压缩"了
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                // 连续章节流：每章一个标题 item + 若干段落 item，读完一章直接接出下一章。
                // 只有打开章（reader.chapter）的段落才有高亮/选区/划线/长按，其他章纯展示。
                items(streamItems.size, key = { i -> streamItems[i].key }) { idx ->
                    val item = streamItems[idx]
                    if (item is StreamItem.Title) {
                        // 番茄式章名：左对齐、比正文大一点、加粗，上下留白拉开章界；同样响应 30/40/30 点击分区
                        Text(
                            item.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontSize = (fontSize + 2).sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.text,
                            textAlign = TextAlign.Start,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 22.dp, bottom = 10.dp),
                        )
                    } else if (item is StreamItem.Para) {
                        val ch = item.chapter
                        val pi = item.paraIdx
                        val range = item.range
                        val sc = stream.firstOrNull { it.chapter == ch }
                        val chSents = if (ch == reader.chapter) reader.sentences else sc?.sentences.orEmpty()
                        val chPlaying = hearMode && play.playing && play.chapter == ch
                        val chSent = if (play.chapter == ch) playingSentence else -1
                        val chGroupRange = if (ch == reader.chapter) curGroupRange else null
                        // 颜色先在组合期读出来：buildAnnotatedString 的 lambda 不是 @Composable
                        val hlActive = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                        // 高亮 key 只跟"本段内的当前句"走：
                        // 原来 key 用全局 curSentence，每换一句所有可见段落都重建富文本
                        val hlInPara = when {
                            !chPlaying -> -1
                            chSent in range -> chSent
                            chSent < 0 && chGroupRange != null &&
                                    range.first <= chGroupRange.last && range.last >= chGroupRange.first ->
                                Int.MIN_VALUE
                            else -> -1
                        }
                        // 本段的选区区间（支持跨章连选）；划线走波浪线
                        val selRanges = streamSelPartsByCh[ch]?.get(pi) ?: emptyList()
                        val annotSegments = streamAnnotByCh[ch]?.get(pi) ?: emptyList()
                        val chLayouts = streamBlockLayouts.getOrPut(ch) { mutableStateMapOf() }
                        val paraAbsBase = 0
                        val paraText = remember(
                            pi, ch, range, hlInPara, hlActive,
                            selRanges, chSents
                        ) {
                            buildAnnotatedString {
                                var abs = paraAbsBase
                                for (si in range) {
                                    val s = chSents.getOrNull(si) ?: continue
                                    val active = chPlaying && (si == chSent ||
                                            (chSent < 0 && chGroupRange != null && si in chGroupRange))
                                    if (active) {
                                        withStyle(SpanStyle(background = hlActive)) { append(s) }
                                    } else {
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
                        var layout by remember(pi, ch) { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
                        var rootPos by remember(pi, ch) { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }

                        DisposableEffect(pi, ch) {
                            onDispose { chLayouts.remove(pi) }
                        }
                        Text(
                            text = paraText,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = (paraGap / 2).dp)
                                .onGloballyPositioned { coords ->
                                    rootPos = coords.positionInRoot()
                                    layout?.let { chLayouts[pi] = BlockLayout(rootPos, it, paraAbsBase) }
                                }
                                .drawBehind {
                                    val lr = layout
                                    if (lr != null && annotSegments.isNotEmpty()) {
                                        drawWavyUnderlines(lr, annotSegments)
                                    }
                                },
                            style = scrollTextStyle,
                            color = palette.text,
                            onTextLayout = { lr ->
                                layout = lr
                                chLayouts[pi] = BlockLayout(rootPos, lr, paraAbsBase)
                            },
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

            // 页脚：左下 已读页数/全书总页数（未测全时带 ≈），右下 时间 + 电量
            ReaderFooter(
                pageText = if (pagesEstimated) "≈${footerPages.first}/${footerPages.second}"
                else "${footerPages.first}/${footerPages.second}",
                color = palette.text,
            )
        }

        // 听书快捷状态（共享给专注听书页）
        val voiceState by vm.voice.collectAsState()
        val sleepModeVal by vm.sleepMode.collectAsState()
        val sleepLabel = sleepLabelOf(sleepModeVal, sleepNow.value)

        // 专注听书全屏播控视图（居中滚动歌词 + 右上角退出专注 / 退出听书）
        // 章节标题、分句表、高亮句与点击跳段全部严格绑定正在朗读的 focusChapter，
        // 避免滚动浏览或切章浏览后点击行文与实际朗读文字错章错句
        AnimatedVisibility(
            visible = hearMode && focusListenMode,
            enter = fadeIn(tween(180)) + slideInVertically { it / 8 },
            exit = fadeOut(tween(150)) + slideOutVertically { it / 8 },
            modifier = Modifier.fillMaxSize(),
        ) {
            val focusChapter = if (play.chapter >= 0) play.chapter else reader.chapter
            val focusFromReader = focusChapter == reader.chapter
            val focusFromStream = if (!focusFromReader) stream.firstOrNull { it.chapter == focusChapter } else null
            val focusParsed by androidx.compose.runtime.produceState<ChapterContent?>(
                initialValue = null,
                key1 = bookId,
                key2 = focusChapter,
                key3 = focusListenMode && !focusFromReader && focusFromStream == null,
            ) {
                if (!focusListenMode || focusFromReader || focusFromStream != null) {
                    value = null
                    return@produceState
                }
                val ch = vm.readChapterForPrefetch(bookId, focusChapter) ?: return@produceState
                val b = bookMeta
                val fg = b?.firstGroupSize?.takeIf { it > 0 } ?: HearBookTts.DEFAULT_FIRST_GROUP_SIZE
                val gs = b?.groupSize?.takeIf { it > 0 } ?: 400
                val rules = vm.replaceRules()
                value = withContext(Dispatchers.Default) {
                    ChapterLoader.parse(ch.title, ch.content, fg, gs, rules)
                }
            }
            // 委托属性不能智能转换，先取到局部变量再判空
            val fp = focusParsed
            val focusSentences = when {
                focusFromReader -> reader.sentences
                focusFromStream != null -> focusFromStream.sentences
                else -> fp?.sentences ?: emptyList()
            }
            val focusTitle = catalog?.displayTitle(focusChapter) ?: when {
                focusFromReader -> splitChapterTitle(reader.title)
                focusFromStream != null -> splitChapterTitle(focusFromStream.title)
                fp != null -> splitChapterTitle(fp.title)
                else -> bookMeta?.chapters?.getOrNull(focusChapter)?.title?.let(::splitChapterTitle)
                    ?: headerTitle
            }
            val focusProgressLabel = catalog?.let { cat ->
                val (bNo, bTotal) = cat.bodyProgress(focusChapter)
                if (bNo > 0) "正文 $bNo/${bTotal.coerceAtLeast(1)} 章"
                else "${cat.displayTitle(focusChapter)} · 正文共 ${bTotal.coerceAtLeast(1)} 章"
            } ?: "第 ${focusChapter + 1}/${totalChapters.coerceAtLeast(1)} 章"
            val focusGroupRange = if (focusFromReader) {
                reader.groups.getOrNull(play.curGroup)
            } else {
                fp?.ranges?.getOrNull(play.curGroup)
            }
            val activeFocusSent = when {
                play.chapter == focusChapter && playingSentence >= 0 -> playingSentence
                focusGroupRange != null -> focusGroupRange.first
                focusChapter == reader.chapter -> savedSentence
                else -> 0
            }
            FocusListeningOverlay(
                bookName = bookMeta?.name.orEmpty(),
                chapterTitle = focusTitle,
                chapterIndex = focusChapter,
                totalChapters = totalChapters,
                chapterProgressLabel = focusProgressLabel,
                sentences = focusSentences,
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
                    else if (play.chapter == focusChapter && play.readyGroups > play.playBase) vm.resume()
                    else vm.playFromChapterSentence(focusChapter, activeFocusSent)
                },
                onPrevChapter = {
                    if (focusChapter > 0) vm.open(focusChapter - 1, HearBookSession.OpenIntent.Listen(0))
                },
                onNextChapter = {
                    if (focusChapter + 1 < totalChapters) vm.open(focusChapter + 1, HearBookSession.OpenIntent.Listen(0))
                },
                onPlaySentence = { sentIdx -> vm.playFromChapterSentence(focusChapter, sentIdx) },
                onSpeedChange = { vm.setSpeed(it) },
                onCycleSleep = { cycleSleepTimer(vm, sleepModeVal, sleepNow.value, play.curGroup) },
                onSelectVoice = { mid, vid -> vm.setVoice(mid, vid) },
            )
        }

        // ===== 选区浮层 + 操作条 =====
        // 浮层在最上层且消费手柄拖动：滚动模式下拖至边缘自动平滑滚动并支持跨章连选，拖动期间自动隐藏底部操作条不遮挡末行
        val s0 = selStart
        val e0 = selEnd
        if (s0 != null && e0 != null) {
            val (loPos, hiPos) = if (s0 <= e0) s0 to e0 else e0 to s0
            val selText = remember(loPos, hiPos, isPaged, stream, catalog, paras, reader.sentences) {
                if (!isPaged) {
                    extractStreamSelectionText(loPos, hiPos, stream) { sc ->
                        catalog?.displayTitle(sc.chapter) ?: splitChapterTitle(sc.title)
                    }
                } else {
                    val sb = StringBuilder()
                    for (pi in loPos.paragraph..hiPos.paragraph) {
                        val text = paras.getOrNull(pi)
                            ?.joinToString("") { reader.sentences.getOrNull(it) ?: "" }
                            ?: continue
                        val from = if (pi == loPos.paragraph) loPos.char.coerceIn(0, text.length) else 0
                        val to = if (pi == hiPos.paragraph) hiPos.char.coerceIn(0, text.length) else text.length
                        if (to > from) {
                            if (sb.isNotEmpty() && !sb.endsWith('\n')) sb.append('\n')
                            sb.append(text, from, to)
                        }
                    }
                    sb.toString()
                }
            }
            SelectionLayer(
                startAnchorProvider = { lr ->
                    if (isPaged) startAnchorOf(s0.toTextPos(), blockLayouts, paras, lr)
                    else startAnchorOfStream(s0, stream, streamBlockLayouts, lr)
                },
                endAnchorProvider = { lr ->
                    if (isPaged) endAnchorOf(e0.toTextPos(), blockLayouts, paras, lr)
                    else endAnchorOfStream(e0, stream, streamBlockLayouts, lr)
                },
                handleColor = MaterialTheme.colorScheme.primary,
                modifier = Modifier.align(Alignment.TopStart),
                viewportTopRoot = if (isPaged) 0f else scrollRootPos.y,
                viewportBottomRoot = if (isPaged) 0f else (scrollRootPos.y + viewportH),
                onAutoScrollStep = if (isPaged) null else { deltaPx ->
                    val lastVis = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                    if (deltaPx > 0f && lastVis >= streamItems.size - 6) {
                        loadNextIntoStream()
                    }
                    listState.scrollBy(deltaPx)
                },
                onDragStart = { isStart ->
                    draggingSelHandle = true
                    dragSelAnchor = if (isStart) selEnd else selStart
                    if (hearMode) {
                        followOk = false
                        lastUserScrollAt = SystemClock.elapsedRealtime()
                    }
                },
                onDragMove = { textRoot ->
                    val hit = if (isPaged) {
                        hitTestText(textRoot, blockLayouts, paras, reader.sentences)
                            ?.let { StreamTextPos(reader.chapter, it.paragraph, it.char) }
                    } else {
                        hitTestStreamText(textRoot, stream, streamBlockLayouts)
                    }
                    val anchor = dragSelAnchor
                    if (hit != null && anchor != null) {
                        if (hit <= anchor) {
                            selStart = hit
                            selEnd = anchor
                        } else {
                            selStart = anchor
                            selEnd = hit
                        }
                    }
                },
                onDragEnd = {
                    draggingSelHandle = false
                    dragSelAnchor = null
                },
                // 点正文/空白 = 取消选区（调整范围只能靠拖手柄）
                onDismiss = { clearSelection() },
            )
            if (!draggingSelHandle) {
                SelectionActionBar(
                    charCount = selText.length,
                    hearMode = hearMode,
                    modifier = Modifier.align(Alignment.BottomCenter),
                    onSelectAll = {
                        // 全选起点所在章：起点第 0 段第 0 字，终点最后一段末尾
                        val targetCh = loPos.chapter
                        val targetSc = if (!isPaged) stream.firstOrNull { it.chapter == targetCh } else null
                        val targetParas = targetSc?.paras ?: paras
                        val targetSents = targetSc?.sentences ?: reader.sentences
                        val lastPi = targetParas.lastIndex.coerceAtLeast(0)
                        val lastLen = targetParas.getOrNull(lastPi)
                            ?.sumOf { targetSents.getOrNull(it)?.length ?: 0 } ?: 0
                        selStart = StreamTextPos(targetCh, 0, 0)
                        selEnd = StreamTextPos(targetCh, lastPi, lastLen)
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
                        val nowMs = System.currentTimeMillis()
                        val toAdd = mutableListOf<HearAnnotation>()
                        if (isPaged || loPos.chapter == hiPos.chapter) {
                            toAdd.add(
                                HearAnnotation(
                                    chapter = loPos.chapter,
                                    startParagraph = loPos.paragraph, startChar = loPos.char,
                                    endParagraph = hiPos.paragraph, endChar = hiPos.char,
                                    text = selText,
                                    time = nowMs,
                                )
                            )
                        } else {
                            for (sc in stream) {
                                val ch = sc.chapter
                                if (ch < loPos.chapter || ch > hiPos.chapter) continue
                                val lastPi = sc.paras.lastIndex
                                if (lastPi < 0) continue
                                val lastLen = paragraphLength(sc.paras[lastPi], sc.sentences)
                                val chLo = if (ch == loPos.chapter) loPos else StreamTextPos(ch, 0, 0)
                                val chHi = if (ch == hiPos.chapter) hiPos else StreamTextPos(ch, lastPi, lastLen)
                                val chText = extractStreamSelectionText(chLo, chHi, listOf(sc))
                                if (chText.isNotEmpty()) {
                                    toAdd.add(
                                        HearAnnotation(
                                            chapter = ch,
                                            startParagraph = chLo.paragraph, startChar = chLo.char,
                                            endParagraph = chHi.paragraph, endChar = chHi.char,
                                            text = chText,
                                            time = nowMs,
                                        )
                                    )
                                }
                            }
                        }
                        // 划了多少、存在哪：反馈划线位置不对时，直接对照这条日志
                        for (an in toAdd) {
                            HearBookLog.info(
                                "标注",
                                "划线 第${an.chapter + 1}章 " +
                                    "段${an.startParagraph} 字${an.startChar} → 段${an.endParagraph} 字${an.endChar}" +
                                    "（共${an.text.length}字）"
                            )
                        }
                        paneScope.launch {
                            for (an in toAdd) progress.addAnnotation(bookId, an)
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
                        val targetCh = loPos.chapter
                        val targetSc = if (!isPaged) stream.firstOrNull { it.chapter == targetCh } else null
                        val targetParas = targetSc?.paras ?: paras
                        val targetSents = targetSc?.sentences ?: reader.sentences
                        val firstSent = targetParas.getOrNull(loPos.paragraph)?.first ?: 0
                        val off = targetSents.take(firstSent).sumOf { it.length } + loPos.char
                        val snip = targetSents.getOrNull(firstSent).orEmpty()
                        paneScope.launch {
                            progress.addBookmark(
                                bookId,
                                HearBookmark(targetCh, off, snip, System.currentTimeMillis()),
                            )
                            withContext(Dispatchers.Main) {
                                android.widget.Toast.makeText(context, "已添加书签", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                        clearSelection()
                    },
                    onPlayFrom = {
                        val targetCh = loPos.chapter
                        val targetSc = if (!isPaged) stream.firstOrNull { it.chapter == targetCh } else null
                        val targetParas = targetSc?.paras ?: paras
                        val targetSents = targetSc?.sentences ?: reader.sentences
                        val si = sentenceIndexAt(loPos.paragraph, loPos.char, targetParas, targetSents)
                        vm.playFromChapterSentence(targetCh, si)
                        clearSelection()
                    },
                    onCancel = { clearSelection() },
                )
            }
        }

        // ===== 阅读器沉浸式菜单浮层（顶栏 + 底部面板联动动画，不挤压正文导致重排）=====
        val chapterChars = remember(bookMeta) { bookMeta?.chapters?.map { it.chars } ?: emptyList() }
        // 与 locateBookPosition(chapterChars, frac) 保持同一套按字数换算口径，拖动时不会与松手落点错位
        val bookFrac = remember(chapterChars, progressChapter, withinChapter, totalPage, curPage) {
            if (chapterChars.any { it > 0 }) {
                val curChChars = chapterChars.getOrElse(progressChapter) { 0 }.coerceAtLeast(0)
                val curOff = (withinChapter * curChChars).roundToInt().coerceIn(0, curChChars)
                ReadingProgress.bookFraction(chapterChars, progressChapter, curOff)
            } else if (totalPage > 0) {
                (curPage - 1).toFloat() / totalPage
            } else {
                0f
            }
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
                    state = ReaderDrawerState(
                        hearMode = hearMode,
                        readMode = readMode,
                        nightMode = themeIdx == 2,
                        fontSize = fontSize,
                        lineHeight = lineHeight,
                        paraGap = paraGap,
                        themeIdx = themeIdx,
                        fontIdx = fontIdx,
                        fontPath = fontPath,
                        autoPage = autoPage,
                        autoPageSec = autoPageSec,
                        autoScrollSpeed = autoScrollSpeed,
                        skipBrackets = skipBrackets,
                        chapter = progressChapter,
                        chapterTitles = chapterTitles,
                        chapterCatalog = catalog,
                        chapterChars = chapterChars,
                        bookFraction = bookFrac,
                        brightness = brightness,
                        orientation = orientation,
                        fullscreen = fullscreen,
                        script = bookMeta?.script ?: ScriptConverter.ORIG,
                        bgTexture = bgTexture,
                        textureOpacity = textureOpacity,
                        bgImagePath = bgImagePath,
                        bgOpacity = bgOpacity,
                    ),
                    actions = ReaderDrawerActions(
                        onBookScrubEnd = { frac ->
                            if (chapterChars.isNotEmpty()) {
                                holdAnchor = true
                                lastUserScrollAt = SystemClock.elapsedRealtime()
                                followOk = false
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
                        onFontSize = { v -> settings.setFontSize(v) },
                        onLineHeight = { v -> settings.setLineHeight(v) },
                        onParaGap = { v -> settings.setParaGap(v) },
                        onTheme = { v ->
                            settings.setReadThemeAuto(false)
                            settings.setReadTheme(v)
                        },
                        onFont = { v -> settings.setReadFont(v) },
                        onFontPath = { p -> settings.setFontPath(p) },
                        onReadMode = { v -> settings.setReadMode(v) },
                        onHearMode = onHearMode,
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
                        onNightToggle = {
                            settings.setReadThemeAuto(false)
                            settings.setReadTheme(if (themeIdx == 2) 1 else 2)
                        },
                        onSkipBrackets = { v ->
                            settings.setSkipBrackets(v)
                            vm.onAudioOptionChanged()
                        },
                        onBrightness = { brightness = it },
                        onOrientation = { v -> settings.setOrientation(v) },
                        onFullscreen = { fullscreen = it },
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
                        onBgTexture = { v -> settings.setBgTexture(v) },
                        onTextureOpacity = { v -> settings.setTextureOpacity(v) },
                        onPickBgImage = { pickBgImage.launch("image/*") },
                        onClearBgImage = {
                            val p = bgImagePath
                            settings.setBgImagePath("")
                            if (p.isNotEmpty()) paneScope.launch(Dispatchers.IO) { runCatching { File(p).delete() } }
                        },
                        onBgOpacity = { v -> settings.setBgOpacity(v) },
                    ),
                )
            }
        }
    }

    if (showSearch) {
        val bk = bookMeta   // 用组合里已经 collectAsState 好的，别再读 StateFlow.value
        if (bk != null) {
            // 「本章」的章号和句子表必须同源：滚动模式下可见章可能是流里追加的下一章，
            // 以前传可见章号 + 打开章的句子，命中项标着新章、内容却是旧章，点进去跳错句。
            val searchChapter = if (isPaged) reader.chapter else streamChapter
            val searchSentences =
                if (searchChapter == reader.chapter) reader.sentences
                else streamData?.takeIf { it.chapter == searchChapter }?.sentences.orEmpty()
            HearBookSearchDialog(
                book = bk,
                chapter = searchChapter,
                chapterSentences = searchSentences,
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

/** 连续章节流里的一章：解析好的句子 + 段落，可直接渲染 */
@Immutable
internal data class StreamChapter(
    val chapter: Int,
    val title: String,
    val sentences: List<String>,
    val paras: List<IntRange>,
    /** 精确句首偏移（ChapterLoader.parse 的结果，含段落分隔符）；空 = 未提供，不要拿句长累加代替 */
    val sentenceStarts: IntArray = IntArray(0),
)

/** 分页器入参快照：按对象身份参与比较，保证切章动画期间新旧两侧各渲染自己的章节 */
internal class PagerSnapshot(
    val chapter: Int,
    val sentences: List<String>,
    val paragraphs: List<IntRange>,
    val atEnd: Boolean,
)

/**
 * 滚动模式的章内进度：按可见段内的像素比例折算成整章字符比例。
 * 抽成纯函数是为了让落盘那一侧能在 snapshotFlow 里重新读状态——
 * 组合期算好的值捕获进 flow 只会拿到进入本章那一刻的进度。
 */
internal fun chapterScrollFraction(
    sd: StreamChapter?,
    items: List<StreamItem>,
    firstVisiblePara: Int,
    scrollItemFrac: Float,
): Float {
    if (sd == null) return 0f
    val totalC = sd.sentences.sumOf { it.length }.coerceAtLeast(1)
    val v = items.getOrNull(firstVisiblePara)
    if (v !is StreamItem.Para || v.chapter != sd.chapter) return 0f
    var before = 0
    for (p in 0 until v.paraIdx.coerceAtMost(sd.paras.size)) {
        before += sd.paras[p].sumOf { sd.sentences.getOrNull(it)?.length ?: 0 }
    }
    val curParaChars = sd.paras.getOrNull(v.paraIdx)
        ?.sumOf { sd.sentences.getOrNull(it)?.length ?: 0 } ?: 0
    return ((before + scrollItemFrac * curParaChars) / totalC.toFloat()).coerceIn(0f, 1f)
}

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

