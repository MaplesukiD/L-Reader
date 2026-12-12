@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class,
)

package com.github.maplesukid.lreader.feature.reader

import android.content.Intent
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.magnifier
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.maplesukid.lreader.core.model.annotation.Annotation
import com.github.maplesukid.lreader.core.model.stats.ReadingStats
import com.github.maplesukid.lreader.core.text.ChapterCatalog
import com.github.maplesukid.lreader.core.text.Pagination
import com.github.maplesukid.lreader.core.text.RangeMath
import com.github.maplesukid.lreader.core.text.RangeMath.Pos
import com.github.maplesukid.lreader.core.ui.input.VolumeKeyDispatcher
import com.github.maplesukid.lreader.core.usecase.SearchBookUseCase
import com.github.maplesukid.lreader.feature.reader.background.ReaderBackgroundSurface
import com.github.maplesukid.lreader.core.ui.text.ReaderFonts
import com.github.maplesukid.lreader.core.model.settings.PageMode
import com.github.maplesukid.lreader.feature.reader.drawer.ReaderDrawer
import com.github.maplesukid.lreader.feature.reader.drawer.ReaderDrawerActions
import com.github.maplesukid.lreader.feature.reader.drawer.ReaderDrawerModel
import com.github.maplesukid.lreader.feature.reader.paging.ExactPagination
import com.github.maplesukid.lreader.feature.reader.paging.SimulationCurlController
import com.github.maplesukid.lreader.feature.reader.paging.SimulationCurlPaths
import com.github.maplesukid.lreader.feature.reader.paging.drawSimulationCurl
import com.github.maplesukid.lreader.feature.reader.selection.BlockLayout
import com.github.maplesukid.lreader.feature.reader.selection.SelectionActionBar
import com.github.maplesukid.lreader.feature.reader.selection.SelectionLayer
import com.github.maplesukid.lreader.feature.reader.selection.appendMarked
import com.github.maplesukid.lreader.feature.reader.selection.drawWavyUnderlines
import com.github.maplesukid.lreader.feature.reader.selection.exclusiveEnd
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/**
 * 阅读页：滚动 / 分页 + 五种翻页动画，选区、划线、书签、搜索与跟读高亮。
 * 纯展示与交互；排版数学在 core:text，状态在 ReaderViewModel。
 */
@Composable
fun ReaderScreen(
    state: ReaderUiState,
    currentSentence: Int,
    onBack: () -> Unit,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onChapterSelected: (Int) -> Unit,
    onPositionChanged: (Int) -> Unit,
    onSearch: (String) -> Unit,
    onTogglePlay: () -> Unit,
    onStartSelection: (Pos) -> Unit,
    onDragSelection: (Boolean, Pos) -> Unit,
    onClearSelection: () -> Unit,
    onUnderlineSelection: () -> Unit,
    onCopySelection: (String) -> Unit,
    onBookmarkSelection: () -> Unit,
    onRemoveBookmark: (Long) -> Unit,
    onRemoveAnnotation: (Long) -> Unit,
    stats: ReadingStats? = null,
    onRecordReadingSeconds: suspend (Int) -> Unit = {},
    onSetFontSize: (Int) -> Unit = {},
    onSetLineHeight: (Int) -> Unit = {},
    onSetParagraphGap: (Int) -> Unit = {},
    onSetPageMode: (Int) -> Unit = {},
    onSetThemeIndex: (Int) -> Unit = {},
    onSetBrightness: (Int) -> Unit = {},
    onSetOrientation: (Int) -> Unit = {},
    onSetFullscreen: (Boolean) -> Unit = {},
    onSetVolumeKeys: (Boolean) -> Unit = {},
    onSpeed: (Float) -> Unit = {},
    onSleepMinutes: (Int) -> Unit = {},
    onSleepChapterEnd: () -> Unit = {},
    onSleepGroupEnd: () -> Unit = {},
    onOpenListen: () -> Unit = {},
    onPlayFromSelection: () -> Unit = {},
    onSelectAllSelection: () -> Unit = {},
    onShareSelection: ((String) -> Unit)? = null,
) {
    val appearance = state.appearance
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val context = LocalContext.current

    val paletteBg = MaterialTheme.colorScheme.background
    val textColor = MaterialTheme.colorScheme.onBackground
    val catalog = remember(state.chapters) {
        ChapterCatalog.build(state.chapters.map { it.title })
    }
    val displayChapterTitle = if (state.chapters.isNotEmpty()) {
        catalog.displayTitle(state.chapterIndex)
    } else {
        state.chapterTitle
    }
    val isNight = paletteBg.luminance() < 0.5f
    val accent = MaterialTheme.colorScheme.primary
    val followColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.24f)

    val fontFamily: FontFamily = remember(appearance.fontFamily, appearance.fontPath) {
        ReaderFonts.resolve(appearance.fontFamily, appearance.fontPath)
    }
    val bodyStyle = remember(appearance.fontSize, appearance.lineHeight, fontFamily) {
        TextStyle(
            fontSize = appearance.fontSize.sp,
            lineHeight = appearance.lineHeight.sp,
            fontFamily = fontFamily,
        )
    }
    val targetChars = remember(appearance.fontSize, appearance.lineHeight) {
        Pagination.targetCharsFor(appearance.fontSize, appearance.lineHeight)
    }
    val measurer = rememberTextMeasurer()
    var viewportWidthPx by remember { mutableStateOf(0) }
    var viewportHeightPx by remember { mutableStateOf(0) }
    val pages = remember(
        state.chapterIndex,
        state.paragraphTexts,
        appearance.fontSize,
        appearance.lineHeight,
        appearance.paragraphGap,
        appearance.fontFamily,
        appearance.fontPath,
        viewportWidthPx,
        viewportHeightPx,
        targetChars,
    ) {
        val hPadPx = with(density) { 40.dp.toPx() }.toInt()
        val vPadPx = with(density) { 32.dp.toPx() }.toInt()
        val gapPx = with(density) { appearance.paragraphGap.dp.toPx() }
        val w = (viewportWidthPx - hPadPx).coerceAtLeast(0)
        val h = (viewportHeightPx - vPadPx).coerceAtLeast(0)
        val key = "${state.chapterIndex}|${state.paragraphTexts.size}|${appearance.fontSize}|${appearance.lineHeight}|${appearance.paragraphGap}|${appearance.fontFamily}|${appearance.fontPath}|$w|$h"
        ExactPagination.paginate(
            cacheKey = key,
            paragraphTexts = state.paragraphTexts,
            measurer = measurer,
            style = bodyStyle,
            widthPx = w,
            heightPx = h,
            blockGapPx = gapPx,
            fallbackTargetChars = targetChars,
        )
    }
    val pageStarts = remember(pages, state.paragraphTexts) {
        pages.map { indexes ->
            indexes.firstOrNull()?.let { first -> state.paragraphTexts.take(first).sumOf { it.length } } ?: 0
        }
    }

    val bgBitmap: ImageBitmap? = remember(appearance.backgroundImage) {
        loadBackgroundBitmap(appearance.backgroundImage)
    }

    var showToc by rememberSaveable { mutableStateOf(false) }
    var showSearch by rememberSaveable { mutableStateOf(false) }
    var showBookmarks by rememberSaveable { mutableStateOf(false) }
    var showAnnotations by rememberSaveable { mutableStateOf(false) }
    var showDrawer by rememberSaveable { mutableStateOf(false) }
    var chromeVisible by rememberSaveable { mutableStateOf(true) }

    ReaderWindowEffects(
        brightness = appearance.brightness,
        orientation = appearance.orientation,
        fullscreen = appearance.fullscreen,
        nightMode = isNight,
    )

    // 阅读时长统计：每 10 秒落盘一次
    LaunchedEffect(state.loading, state.error, state.chapterIndex) {
        if (state.loading || state.error != null) return@LaunchedEffect
        while (true) {
            delay(10_000L)
            onRecordReadingSeconds(10)
        }
    }

    val paged = appearance.readMode == 1
    val pageMode = PageMode.of(appearance.pageMode)
    val pagerState = rememberPagerState(pageCount = { pages.size.coerceAtLeast(1) })
    val listState = rememberLazyListState()
    val layouts = remember { mutableStateMapOf<Int, BlockLayout>() }

    // 打开章节时恢复到上次阅读段落/页码
    LaunchedEffect(state.chapterIndex, state.paragraphTexts, paged, pages.size) {
        if (state.paragraphTexts.isEmpty() || state.initialCharOffset <= 0) return@LaunchedEffect
        var acc = 0
        var targetPara = 0
        for (i in state.paragraphTexts.indices) {
            val len = state.paragraphTexts[i].length
            if (acc + len >= state.initialCharOffset) {
                targetPara = i
                break
            }
            acc += len
        }
        if (paged) {
            val targetPage = pages.indexOfFirst { targetPara in it }.coerceAtLeast(0)
            if (targetPage > 0 && targetPage != pagerState.currentPage) {
                pagerState.scrollToPage(targetPage)
            }
        } else if (targetPara > 0) {
            runCatching { listState.scrollToItem(targetPara) }
        }
    }

    val selection = state.selection
    val selectionRanges = remember(selection, state.paragraphs, state.sentences) {
        selection?.let {
            RangeMath.posRangesInParas(it.start, it.end, state.paragraphs, state.sentences)
                .associate { (pi, range) -> pi to range }
        }.orEmpty()
    }
    val selectedText = remember(selectionRanges, state.paragraphTexts) {
        selectionRanges.entries.sortedBy { it.key }.joinToString("\n") { (pi, range) ->
            val text = state.paragraphTexts.getOrElse(pi) { "" }
            val from = range.first.coerceIn(0, text.length)
            val to = range.exclusiveEnd().coerceIn(from, text.length)
            text.substring(from, to)
        }
    }
    val selectedCount = selectionRanges.values.sumOf { it.last - it.first + 1 }

    // 进度落盘
    if (paged) {
        LaunchedEffect(pagerState) {
            snapshotFlow { pagerState.currentPage }
                .collect { onPositionChanged(pageStarts.getOrElse(it) { 0 }) }
        }
    } else {
        LaunchedEffect(listState) {
            snapshotFlow { listState.firstVisibleItemIndex }
                .collect { index -> onPositionChanged(state.paragraphTexts.take(index).sumOf { it.length }) }
        }
    }

    // 跟读：翻到当前句所在页 / 滚到当前段
    LaunchedEffect(currentSentence, state.playing) {
        if (!state.playing || currentSentence < 0) return@LaunchedEffect
        if (paged) {
            val target = pages.indexOfFirst { pageParagraphs ->
                pageParagraphs.any { pi -> currentSentence in (state.paragraphs.getOrNull(pi) ?: IntRange.EMPTY) }
            }
            if (target >= 0 && target != pagerState.currentPage) pagerState.animateScrollToPage(target)
        } else {
            val paraIdx = state.paragraphs.indexOfFirst { currentSentence in it }
            if (paraIdx >= 0) listState.animateScrollToItem(paraIdx)
        }
    }

    // 自动翻页（听书播放时交给跟读驱动，避免互相争抢）
    LaunchedEffect(appearance.autoPage, appearance.autoPageSeconds, pagerState.currentPage, paged, state.playing) {
        if (!appearance.autoPage || !paged || state.playing) return@LaunchedEffect
        delay(appearance.autoPageSeconds.coerceAtLeast(5) * 1000L)
        if (pagerState.currentPage < pages.lastIndex) pagerState.animateScrollToPage(pagerState.currentPage + 1)
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val screenW = with(density) { maxWidth.toPx() }
        val screenH = with(density) { maxHeight.toPx() }
        if (viewportWidthPx != screenW.toInt() || viewportHeightPx != screenH.toInt()) {
            viewportWidthPx = screenW.toInt()
            viewportHeightPx = screenH.toInt()
        }
        val curlCtrl = remember(pagerState, pageMode) {
            SimulationCurlController(
                pagerState = pagerState,
                scope = scope,
                getWidth = { screenW },
                getHeight = { screenH },
                getPageCount = { pages.size },
            )
        }
        val curlPaths = remember { SimulationCurlPaths() }

        fun turnPage(delta: Int) {
            val target = (pagerState.currentPage + delta).coerceIn(0, pages.lastIndex.coerceAtLeast(0))
            if (target == pagerState.currentPage) return
            when (pageMode) {
                PageMode.CURL -> curlCtrl.animateTapTurn(
                    turnDir = if (delta > 0) 1 else -1,
                    curlFromTop = true,
                    targetPage = target,
                )
                PageMode.NONE -> scope.launch { pagerState.scrollToPage(target) }
                else -> scope.launch { pagerState.animateScrollToPage(target) }
            }
        }

        val tapZone: (Float) -> Unit = { fraction ->
            if (showDrawer) {
                showDrawer = false
            } else {
                when {
                    fraction < 0.3f -> turnPage(-1)
                    fraction > 0.7f -> turnPage(1)
                    else -> chromeVisible = !chromeVisible
                }
            }
        }

        DisposableEffect(paged, appearance.volumeKeys, state.playing, pages.size) {
            if (paged && appearance.volumeKeys && !state.playing) {
                VolumeKeyDispatcher.register { delta ->
                    turnPage(delta)
                    true
                }
            } else {
                VolumeKeyDispatcher.unregister()
            }
            onDispose { VolumeKeyDispatcher.unregister() }
        }

        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                if (chromeVisible) {
                    TopAppBar(
                        title = {
                            Column {
                                Text(state.bookTitle, maxLines = 1)
                                if (displayChapterTitle.isNotBlank()) {
                                    Text(displayChapterTitle, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        },
                        navigationIcon = { TextButton(onClick = onBack) { Text("返回") } },
                        actions = {
                            TextButton(onClick = { showSearch = true }) { Text("搜索") }
                            TextButton(onClick = { showBookmarks = true }) { Text("书签") }
                            TextButton(onClick = { showAnnotations = true }) { Text("标注") }
                            TextButton(onClick = { showToc = true }) { Text("目录") }
                        },
                    )
                }
            },
            bottomBar = {
                if (chromeVisible) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
                        Text(
                            text = if (state.playing) "正在播放" else "未播放",
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            TextButton(onClick = onPreviousChapter) { Text("上一章") }
                            TextButton(onClick = onTogglePlay) { Text(if (state.playing) "暂停" else "播放") }
                            TextButton(onClick = onNextChapter) { Text("下一章") }
                            TextButton(onClick = { showDrawer = !showDrawer }) { Text("设置") }
                        }
                    }
                }
            },
        ) { padding ->
            var magnifierCenter by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Unspecified) }
            val magnifierMod = if (Build.VERSION.SDK_INT >= 28 && magnifierCenter != androidx.compose.ui.geometry.Offset.Unspecified) {
                Modifier.magnifier(sourceCenter = { magnifierCenter }, zoom = 1.45f)
            } else {
                Modifier
            }
            Box(Modifier.fillMaxSize().padding(padding).then(magnifierMod)) {
                ReaderBackgroundSurface(
                    bgColor = paletteBg,
                    bgTexture = appearance.backgroundTexture,
                    textureAlpha = appearance.textureOpacity / 100f,
                    bgBitmap = bgBitmap,
                    bgAlpha = appearance.backgroundOpacity / 100f,
                    isNight = isNight,
                )

                when {
                    state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }

                    state.error != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(state.error, color = MaterialTheme.colorScheme.error)
                    }

                    paged && pageMode == PageMode.VERTICAL -> VerticalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize(),
                    ) { page ->
                        PageContent(
                            pageParagraphs = pages.getOrElse(page) { emptyList() },
                            state = state,
                            layouts = layouts,
                            selectionRanges = selectionRanges,
                            currentSentence = currentSentence,
                            bodyStyle = bodyStyle,
                            textColor = textColor,
                            followColor = followColor,
                            paragraphGap = appearance.paragraphGap,
                            onStartSelection = onStartSelection,
                            tapZone = tapZone,
                        )
                    }

                    paged -> HorizontalPager(
                        state = pagerState,
                        userScrollEnabled = pageMode != PageMode.CURL,
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                if (pageMode == PageMode.CURL) {
                                    Modifier.pointerInput(screenW) {
                                        detectHorizontalDragGestures(
                                            onDragStart = { start ->
                                                val dir = if (start.x > screenW / 2) 1 else -1
                                                curlCtrl.beginDrag(
                                                    dir,
                                                    curlFromTop = start.y < screenH / 2,
                                                    initTipX = start.x,
                                                    initTipY = start.y,
                                                )
                                            },
                                            onHorizontalDrag = { change, _ ->
                                                curlCtrl.updateDrag(change.position.x, change.position.y)
                                            },
                                            onDragEnd = {
                                                curlCtrl.finishDrag(
                                                    complete = curlCtrl.touchX < screenW * 0.55f,
                                                    targetPage = (pagerState.currentPage + curlCtrl.dir)
                                                        .coerceIn(0, pages.lastIndex.coerceAtLeast(0)),
                                                )
                                            },
                                        )
                                    }
                                } else {
                                    Modifier
                                },
                            ),
                    ) { page ->
                        val curlingPage = if (curlCtrl.dir > 0) pagerState.currentPage else pagerState.currentPage - 1
                        Box(
                            Modifier
                                .fillMaxSize()
                                .drawWithContent {
                                    if (pageMode != PageMode.CURL || !curlCtrl.active || page != curlingPage) {
                                        drawContent()
                                        return@drawWithContent
                                    }
                                    drawSimulationCurl(
                                        touchX = curlCtrl.touchX,
                                        touchY = curlCtrl.touchY,
                                        fromTop = curlCtrl.fromTop,
                                        paletteBg = paletteBg,
                                        isNight = isNight,
                                        paths = curlPaths,
                                    )
                                },
                        ) {
                            PageContent(
                                pageParagraphs = pages.getOrElse(page) { emptyList() },
                                state = state,
                                layouts = layouts,
                                selectionRanges = selectionRanges,
                                currentSentence = currentSentence,
                                bodyStyle = bodyStyle,
                                textColor = textColor,
                                followColor = followColor,
                                paragraphGap = appearance.paragraphGap,
                                onStartSelection = onStartSelection,
                                tapZone = tapZone,
                            )
                        }
                    }

                    else -> LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(appearance.paragraphGap.dp),
                    ) {
                        itemsIndexed(state.paragraphTexts) { index, text ->
                            ParagraphBlock(
                                paragraphIndex = index,
                                text = text,
                                layouts = layouts,
                                selection = selectionRanges[index],
                                annotations = paragraphAnnotationSegments(state, index),
                                followRange = followRangeInParagraph(state, index, currentSentence),
                                bodyStyle = bodyStyle,
                                textColor = textColor,
                                selectionColor = accent.copy(alpha = 0.25f),
                                followColor = followColor,
                                onStartSelection = onStartSelection,
                                onTap = { chromeVisible = !chromeVisible },
                            )
                        }
                        if (state.chapterIndex + 1 < state.chapters.size) {
                            item(key = "next-ch-footer") {
                                TextButton(
                                    onClick = onNextChapter,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                                ) {
                                    Text("继续阅读下一章 · ${catalog.displayTitle(state.chapterIndex + 1)}")
                                }
                            }
                        }
                    }
                }

                if (selection != null) {
                    SelectionLayer(
                        layouts = layouts,
                        paras = state.paragraphs,
                        sentences = state.sentences,
                        selStart = selection.start,
                        selEnd = selection.end,
                        handleColor = accent,
                        modifier = Modifier.fillMaxSize(),
                        onDragHandle = onDragSelection,
                        onMagnifierCenter = { magnifierCenter = it },
                        onDismiss = onClearSelection,
                    )
                    SelectionActionBar(
                        charCount = selectedCount,
                        modifier = Modifier.align(Alignment.BottomCenter),
                        showPlay = state.sentences.isNotEmpty(),
                        onUnderline = onUnderlineSelection,
                        onCopy = {
                            onCopySelection(selectedText)
                            onClearSelection()
                        },
                        onBookmark = onBookmarkSelection,
                        onSelectAll = onSelectAllSelection,
                        onShare = {
                            val text = selectedText
                            if (text.isNotBlank()) {
                                if (onShareSelection != null) {
                                    onShareSelection(text)
                                } else {
                                    val send = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, text)
                                    }
                                    runCatching {
                                        context.startActivity(Intent.createChooser(send, "分享选区"))
                                    }
                                }
                            }
                            onClearSelection()
                        },
                        onPlayFrom = onPlayFromSelection,
                        onCancel = onClearSelection,
                    )
                }

                if (showDrawer) {
                    val pageCount = pages.size.coerceAtLeast(1)
                    val curPage = if (paged) pagerState.currentPage.coerceIn(0, pageCount - 1) else 0
                    val pct = if (paged) {
                        ((curPage + 1) * 100 / pageCount).coerceIn(0, 100)
                    } else {
                        val totalP = state.paragraphTexts.size.coerceAtLeast(1)
                        ((listState.firstVisibleItemIndex + 1) * 100 / totalP).coerceIn(0, 100)
                    }
                    ReaderDrawer(
                        model = ReaderDrawerModel(
                            appearance = appearance,
                            pageIndex = curPage,
                            pageCount = pageCount,
                            chapterPercent = pct,
                            chapters = state.chapters,
                            chapterIndex = state.chapterIndex,
                            bookmarkCount = state.bookmarks.size,
                            annotationCount = state.annotations.size,
                            stats = stats,
                            playing = state.playing,
                            speed = state.speed,
                            chromeVisible = chromeVisible,
                        ),
                        actions = ReaderDrawerActions(
                            onSeekPage = { p ->
                                if (paged) scope.launch { pagerState.scrollToPage(p.coerceIn(0, pageCount - 1)) }
                            },
                            onTogglePlay = onTogglePlay,
                            onPreviousChapter = onPreviousChapter,
                            onNextChapter = onNextChapter,
                            onSpeed = onSpeed,
                            onSleepMinutes = onSleepMinutes,
                            onSleepChapterEnd = onSleepChapterEnd,
                            onSleepGroupEnd = onSleepGroupEnd,
                            onOpenListen = onOpenListen,
                            onFontSize = onSetFontSize,
                            onLineHeight = onSetLineHeight,
                            onParagraphGap = onSetParagraphGap,
                            onPageMode = onSetPageMode,
                            onThemeIndex = onSetThemeIndex,
                            onBrightness = onSetBrightness,
                            onOrientation = onSetOrientation,
                            onFullscreen = onSetFullscreen,
                            onVolumeKeys = onSetVolumeKeys,
                            onOpenChapter = { idx ->
                                showDrawer = false
                                onChapterSelected(idx)
                            },
                            onOpenBookmarks = {
                                showDrawer = false
                                showBookmarks = true
                            },
                            onOpenAnnotations = {
                                showDrawer = false
                                showAnnotations = true
                            },
                            onClose = { showDrawer = false },
                            onImmersive = {
                                showDrawer = false
                                chromeVisible = !chromeVisible
                            },
                        ),
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }
    }

    if (showToc) {
        ModalBottomSheet(
            onDismissRequest = { showToc = false },
            sheetState = rememberModalBottomSheetState(),
        ) {
            LazyColumn {
                items(state.chapters) { chapter ->
                    TextButton(
                        onClick = {
                            showToc = false
                            onChapterSelected(chapter.index)
                        },
                    ) {
                        Text(catalog.displayTitle(chapter.index))
                    }
                }
            }
        }
    }

    if (showBookmarks) {
        AlertDialog(
            onDismissRequest = { showBookmarks = false },
            title = { Text("书签") },
            text = {
                LazyColumn {
                    items(state.bookmarks) { mark ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(onClick = { showBookmarks = false; onChapterSelected(mark.chapterIndex) }) {
                                val chLabel = catalog.displayTitle(mark.chapterIndex)
                                Text(if (mark.snippet.isBlank()) chLabel else "$chLabel · ${mark.snippet}")
                            }
                            TextButton(onClick = { onRemoveBookmark(mark.id) }) { Text("删除") }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showBookmarks = false }) { Text("关闭") } },
        )
    }

    if (showAnnotations) {
        AlertDialog(
            onDismissRequest = { showAnnotations = false },
            title = { Text("标注") },
            text = {
                LazyColumn {
                    items(state.annotations) { annotation ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(annotation.note.ifBlank { annotation.text }.take(24))
                            TextButton(onClick = { onRemoveAnnotation(annotation.id) }) { Text("删除") }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showAnnotations = false }) { Text("关闭") } },
        )
    }

    if (showSearch) {
        SearchDialog(
            results = state.searchResults,
            catalog = catalog,
            onSearch = onSearch,
            onDismiss = { showSearch = false },
            onSelect = { hit ->
                showSearch = false
                onChapterSelected(hit.chapterIndex)
            },
        )
    }
}

@Composable
private fun PageContent(
    pageParagraphs: List<Int>,
    state: ReaderUiState,
    layouts: MutableMap<Int, BlockLayout>,
    selectionRanges: Map<Int, IntRange>,
    currentSentence: Int,
    bodyStyle: TextStyle,
    textColor: Color,
    followColor: Color,
    paragraphGap: Int,
    onStartSelection: (Pos) -> Unit,
    tapZone: (Float) -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures { offset -> tapZone(offset.x / size.width.coerceAtLeast(1)) }
            },
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(paragraphGap.dp),
        ) {
            items(pageParagraphs) { index ->
                ParagraphBlock(
                    paragraphIndex = index,
                    text = state.paragraphTexts.getOrElse(index) { "" },
                    layouts = layouts,
                    selection = selectionRanges[index],
                    annotations = paragraphAnnotationSegments(state, index),
                    followRange = followRangeInParagraph(state, index, currentSentence),
                    bodyStyle = bodyStyle,
                    textColor = textColor,
                    selectionColor = accent.copy(alpha = 0.25f),
                    followColor = followColor,
                    onStartSelection = onStartSelection,
                    onTap = null,
                )
            }
        }
    }
}

/** 一个段落文本块：注册布局、画划线、长按选词、选区/跟读高亮。 */
@Composable
private fun ParagraphBlock(
    paragraphIndex: Int,
    text: String,
    layouts: MutableMap<Int, BlockLayout>,
    selection: IntRange?,
    annotations: List<Triple<Int, Int, Int>>,
    followRange: IntRange?,
    bodyStyle: TextStyle,
    textColor: Color,
    selectionColor: Color,
    followColor: Color,
    onStartSelection: (Pos) -> Unit,
    onTap: (() -> Unit)?,
) {
    var layout by remember(paragraphIndex, text) { mutableStateOf<TextLayoutResult?>(null) }
    var root by remember(paragraphIndex) { mutableStateOf(Offset.Zero) }

    // 选区优先高亮；无选区时高亮跟读句。
    val highlight = selection ?: followRange
    val highlightColor = if (selection != null) selectionColor else followColor

    val annotated = remember(text, highlight, highlightColor) {
        buildAnnotatedString {
            appendMarked(
                piece = text,
                absStart = 0,
                selection = listOfNotNull(highlight?.takeIf { !it.isEmpty() }),
                annotations = emptyList(),
                selectionStyle = SpanStyle(background = highlightColor),
                annotationStyle = SpanStyle(),
            )
        }
    }

    Text(
        text = annotated,
        style = bodyStyle,
        color = textColor,
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { coords ->
                root = coords.positionInRoot()
                layout?.let { layouts[paragraphIndex] = BlockLayout(root, it, 0) }
            }
            .drawBehind {
                val l = layout ?: return@drawBehind
                if (annotations.isNotEmpty()) drawWavyUnderlines(l, annotations)
            }
            .pointerInput(paragraphIndex, text) {
                detectTapGestures(
                    onLongPress = { offset ->
                        val l = layout ?: return@detectTapGestures
                        val abs = l.getOffsetForPosition(offset).coerceIn(0, text.length)
                        onStartSelection(Pos(paragraphIndex, abs))
                    },
                    onTap = { onTap?.invoke() },
                )
            },
        onTextLayout = { result ->
            layout = result
            layouts[paragraphIndex] = BlockLayout(root, result, 0)
        },
    )
}

private fun loadBackgroundBitmap(path: String): ImageBitmap? {
    if (path.isBlank()) return null
    return runCatching {
        val file = File(path)
        if (!file.isFile) return@runCatching null
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(path, bounds)
        var sample = 1
        val maxSide = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
        while (maxSide / sample > 1600) sample *= 2
        val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
        android.graphics.BitmapFactory.decodeFile(path, opts)?.asImageBitmap()
    }.getOrNull()
}

/** 当前段内的跟读句子区间（段内字符偏移）。 */
private fun followRangeInParagraph(state: ReaderUiState, paragraphIndex: Int, currentSentence: Int): IntRange? {
    val paragraph = state.paragraphs.getOrNull(paragraphIndex) ?: return null
    if (currentSentence !in paragraph) return null
    val offsets = RangeMath.sentenceOffsets(paragraph, state.sentences)
    val start = offsets[currentSentence] ?: return null
    val length = state.sentences.getOrNull(currentSentence)?.length ?: return null
    return start until (start + length)
}

/** 段落级划线片段：段内起止 + 重叠深度。 */
private fun paragraphAnnotationSegments(
    state: ReaderUiState,
    paragraphIndex: Int,
): List<Triple<Int, Int, Int>> {
    if (state.annotations.isEmpty()) return emptyList()
    val out = mutableListOf<Triple<Int, Int, Int>>()
    state.annotations.forEachIndexed { depth, annotation ->
        annotationParagraphRanges(annotation, state).forEach { (pi, range) ->
            if (pi == paragraphIndex) out += Triple(range.first, range.exclusiveEnd(), depth % 5)
        }
    }
    return out
}

private fun annotationParagraphRanges(
    annotation: Annotation,
    state: ReaderUiState,
): List<Pair<Int, IntRange>> =
    RangeMath.annotationToParagraphRanges(annotation.range, state.paragraphs, state.sentences)

@Composable
private fun SearchDialog(
    results: List<SearchBookUseCase.Hit>,
    catalog: ChapterCatalog,
    onSearch: (String) -> Unit,
    onDismiss: () -> Unit,
    onSelect: (SearchBookUseCase.Hit) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("搜索本书") },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = {
                        query = it
                        onSearch(it)
                    },
                    label = { Text("关键词") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(modifier = Modifier.fillMaxWidth()) {
                    items(results.take(20)) { hit ->
                        TextButton(onClick = { onSelect(hit) }) {
                            Text("${catalog.displayTitle(hit.chapterIndex)} · ${hit.snippet}", textAlign = TextAlign.Start)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}
