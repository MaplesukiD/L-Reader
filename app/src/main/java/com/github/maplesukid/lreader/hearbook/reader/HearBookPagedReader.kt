package com.github.maplesukid.lreader.hearbook.reader

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.github.maplesukid.lreader.hearbook.session.HearBookViewModel

/** 统一点击分区常量（左 30% 上一页 / 中 40% 菜单 / 右 30% 下一页），分页与滚动模式共用 */
internal const val READER_TAP_LEFT_FRAC = 0.30f
internal const val READER_TAP_RIGHT_FRAC = 0.70f

/**
 * 分页阅读器（滑动翻页 / 单点翻页共用）。
 *
 * 和滚动模式用同一套排版：段落 + 段首缩进 2 字 + 段间距，
 * 保证两种模式切换时字号、行距、缩进完全一致。
 *
 * 点击分区（左右各 25%，中间 50%）：
 *   - 单点模式：左 = 上一页，右 = 下一页，中 = 抽屉
 *   - 滑动模式：只有中间生效（调抽屉），左右不翻页，翻页靠滑
 * 长按任意段落 → 弹出操作气泡。
 */
@Composable
fun PagedReader(
    chapter: Int,
    sentences: List<String>,
    paragraphs: List<IntRange>,
    fontSize: Int,
    lineHeight: Int,
    fontFamily: FontFamily,
    textColor: Color,
    paletteBg: Color,
    highlightColor: Color,
    playingHere: Boolean,
    curSentence: Int,
    initialSentence: Int,
    autoPageSec: Int,
    /** 翻页方式：1 覆盖 2 平移 3 无动画 4 上下翻页 5 仿真翻页 */
    pageMode: Int = 1,
    /** 底部额外避让高度（dp，听书悬浮药丸展开时让出末两行避免遮挡正文） */
    extraBottomPaddingDp: Int = 0,
    /** 段间距（dp），和滚动模式共用 */
    /** 打开后停在最后一页（从上一章翻过来时用） */
    startAtEnd: Boolean = false,
    paraGap: Int = 18,
    onCenterTap: () -> Unit,
    /** 长按：命中（段落下标, 段内字符偏移） */
    onLongPress: (paraIdx: Int, absChar: Int) -> Unit,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onPageInfo: (page: Int, total: Int, firstSentence: Int) -> Unit = { _, _, _ -> },
    /** 听书跟读：当前句翻出本页时自动翻页（用户刚手动翻过页时为 false） */
    followPlaying: Boolean = false,
    /** 用户手动翻页（点击/拖动/音量键）：通知上层暂停跟读一小会儿 */
    onUserPageTurn: () -> Unit = {},
    /** 双指缩放：返回本次手势的缩放比 */
    onFontZoom: (Float) -> Unit = {},
    /** 双指松开：调用方在这里落库字号，避免每帧写设置 */
    onFontZoomEnd: () -> Unit = {},
    /** 章节标题：显示在章首页顶部（空 = 不显示） */
    chapterTitle: String = "",
    /** 本章划线：段落下标 -> 段内绝对字符区间 */
    /** 本章划线：段落下标 -> (起, 止, 重叠层数) */
    annotSegmentsByPara: Map<Int, List<Triple<Int, Int, Int>>> = emptyMap(),
    /** 当前选区：段落下标 -> 段内绝对字符区间 */
    selPartsByPara: Map<Int, List<IntRange>> = emptyMap(),
    /** 选区着色样式 */
    selStyle: androidx.compose.ui.text.SpanStyle = androidx.compose.ui.text.SpanStyle(),
    /** 划线波浪线色环索引由覆盖层数决定，无需传颜色 */
    /** 文本块布局注册：手柄定位/拖动命中用 */
    onBlockLayout: (paraIdx: Int, block: BlockLayout) -> Unit = { _, _ -> },
    /** 当前页全部可见文本块（切页 settled 后整体同步，避免切页清空导致选区丢块） */
    onPageLayouts: (Map<Int, BlockLayout>) -> Unit = {},
    /** 本章总页数（分页完成后回调一次，流式页数统计用） */
    onPageCount: (Int) -> Unit = {},
    /** 文本测量器：由上层创建并传入，后台预分页也要用同一个 */
    measurer: androidx.compose.ui.text.TextMeasurer,
    /** 分页视口尺寸（px）：上层拿去后台预分页其他章 */
    onViewport: (width: Float, height: Float) -> Unit = { _, _ -> },
    bgTexture: Int = 0,
    textureAlpha: Float = 0.55f,
    bgBitmap: androidx.compose.ui.graphics.ImageBitmap? = null,
    bgAlpha: Float = 0.25f,
    isNight: Boolean = false,
) {
    val vm: HearBookViewModel = viewModel()
    val paras = remember(paragraphs, sentences) {
        if (paragraphs.isNotEmpty()) paragraphs
        else if (sentences.isNotEmpty()) listOf(0 until sentences.size)
        else emptyList()
    }

    val density = LocalDensity.current

    BoxWithConstraints(Modifier.fillMaxSize().background(paletteBg)) {
        val horizontalPad = 20.dp
        val verticalPad = 12.dp
        val bottomPad = verticalPad + extraBottomPaddingDp.coerceAtLeast(0).dp
        val widthPx = with(density) { (maxWidth - horizontalPad * 2).toPx() }
        val heightPx = with(density) { (maxHeight - verticalPad - bottomPad).toPx().coerceAtLeast(100f) }
        val screenPx = with(density) { maxWidth.toPx() }
        val screenHPx = with(density) { maxHeight.toPx() }

        // 按测量高度切页：和滚动模式同样的字体 / 行距 / 段距。
        // 两个关键点：
        //  1) 测量跑在后台线程——原来在 remember 里测全章，主线程直接卡几百毫秒；
        //  2) 测量样式必须和正文渲染逐项一致（首行缩进 + 整块段距），
        //     否则测出来的高度比实际矮，每页底部会漏 1~2 行。
        // 每个文本块上下各半个段距 = 整整一个段距（Compose 的 padding 不折叠）
        val blockGapPx = with(density) { paraGap.dp.toPx() }
        // 三件套样式只建一次：测量和渲染用同一组对象
        val styles = remember(fontSize, lineHeight, fontFamily) {
            paginateStyles(fontSize, lineHeight, fontFamily)
        }
        val titleStyle = styles.title
        val paginateKey = remember(
            chapter, sentences, paras, fontSize, lineHeight, paraGap, fontFamily, widthPx, heightPx,
            chapterTitle,
        ) {
            PagerCache.key(
                chapter, sentences, paras, fontSize, lineHeight, paraGap,
                fontFamily, widthPx.toInt(), heightPx.toInt(), chapterTitle,
            )
        }
        // 不在 key 变化时清空 pages：捏合字号/旋转会让 paginateKey 每帧都变，
        // 一清空整章就闪"排版中…"。这里保留上一次排好的页面顶着，新结果算完自动替换。
        // 换章不会串：AnimatedContent 按章快照建新的 PagedReader 组合。
        var pages by remember { mutableStateOf(PagerCache.peek(paginateKey) ?: emptyList()) }
        LaunchedEffect(paginateKey) {
            val cached = PagerCache.peek(paginateKey)
            if (cached != null) {
                pages = cached
                return@LaunchedEffect
            }
            pages = withContext(Dispatchers.Default) {
                PagerCache.getOrPut(paginateKey) {
                    paginate(
                        sentences = sentences,
                        paras = paras,
                        measurer = measurer,
                        // 段落首句带 2 字缩进，跨页续段不带——和 renderPageParagraphs 规则一致
                        styleHead = styles.head,
                        styleBody = styles.body,
                        widthPx = widthPx,
                        heightPx = heightPx,
                        blockGapPx = blockGapPx,
                        title = chapterTitle,
                        titleStyle = styles.title,
                    )
                }
            }
        }

        // 本章总页数回调一次（流式页数统计）
        LaunchedEffect(pages) {
            if (pages.isNotEmpty()) onPageCount(pages.size)
        }

        // 把视口尺寸告诉上层：后台预分页其他章要用同一套几何
        LaunchedEffect(widthPx, heightPx) {
            onViewport(widthPx, heightPx)
        }

        // 跟踪当前页首句：调字号/旋转重排后按当前读到的句重新定位，不再退回入章点
        var anchorSentence by remember(chapter) { mutableStateOf(initialSentence) }
        LaunchedEffect(initialSentence) { anchorSentence = initialSentence }

        val paginating = pages.isEmpty()
        val startPage = remember(pages, startAtEnd) {
            if (pages.isEmpty()) 0
            // 从上一章翻过来：停在最后一页
            else if (startAtEnd) pages.lastIndex
            else pageIndexForSentence(pages.map { p -> p.map { it.sentenceRange } }, anchorSentence)
        }

        val pagerState = rememberPagerState(initialPage = startPage) { pages.size }

        val pagesNow = rememberUpdatedState(pages)
        val scope = rememberCoroutineScope()
        val gentleTurnSpec = remember { tween<Float>(durationMillis = 380, easing = FastOutSlowInEasing) }
        val pagerFling = PagerDefaults.flingBehavior(
            state = pagerState,
            snapAnimationSpec = gentleTurnSpec,
        )
        val curlCtrl = remember(pagerState, chapter) {
            SimulationCurlController(
                pagerState = pagerState,
                scope = scope,
                getWidth = { screenPx },
                getHeight = { screenHPx },
                getPageCount = { pagesNow.value.size },
            )
        }
        LaunchedEffect(pageMode) {
            if (pageMode != 5) curlCtrl.reset()
        }

        // 音量键翻页：需要一个焦点
        // 章节切换 / 排版参数变化后回到对应页。
        // 后台分页期间不跟随：此时 startPage 还是按旧 pages 算的，跟了会跳到旧页码
        // 初始页落定前不落盘：pages 从空变为有值时 currentPage 还是 0，
        // 直接写进度会把"上次读到第 N 页"覆盖成第 1 页
        var pageSettled by remember(pages) { mutableStateOf(false) }
        LaunchedEffect(startPage, paginating) {
            if (!paginating) {
                if (pagerState.currentPage != startPage) {
                    runCatching { pagerState.scrollToPage(startPage) }
                }
                pageSettled = true
            }
        }

        // 兜底：页数变少时当前页码可能越界，立刻拉回有效范围（否则整屏空白）
        LaunchedEffect(pages.size) {
            val last = pages.lastIndex
            if (last >= 0 && pagerState.currentPage > last) {
                runCatching { pagerState.scrollToPage(last) }
            }
        }

        // 当前页 / 总页数 / 本页首句 → 页脚 + 阅读进度落盘
        LaunchedEffect(pagerState.currentPage, pages.size, pageSettled) {
            if (!pageSettled) return@LaunchedEffect
            val firstSentence = pages.getOrNull(pagerState.currentPage)?.firstOrNull()?.startSentence ?: 0
            anchorSentence = firstSentence
            onPageInfo(pagerState.currentPage + 1, pages.size, firstSentence)
        }

        // 听书跟读：朗读进度翻出当前页时自动翻页，否则分页模式下高亮会"读出去了"
        LaunchedEffect(curSentence, followPlaying, pages.size) {
            if (!followPlaying || curSentence < 0 || pages.isEmpty()) return@LaunchedEffect
            val target = pages.indexOfFirst { p -> p.any { curSentence in it.sentenceRange } }
            if (target >= 0 && target != pagerState.currentPage) {
                val diff = target - pagerState.currentPage
                if (pageMode == 5 && kotlin.math.abs(diff) == 1) {
                    curlCtrl.animateTapTurn(diff, curlFromTop = false, targetPage = target)
                } else {
                    runCatching { pagerState.animateScrollToPage(target, animationSpec = gentleTurnSpec) }
                }
            }
        }

        // 翻页动作放进 state：手势块只 capture 一次，直接调局部函数会拿到首次组合的旧闭包
        // （旧闭包里的 pages / onNextChapter 都是旧的，导致末页跳章失效）
        val goPage = androidx.compose.runtime.remember {
            androidx.compose.runtime.mutableStateOf<(Int) -> Unit>({})
        }
        goPage.value = { dir ->
            // 后台分页还没算完时 pages 为空：这时候翻页会直接误切章，必须挡住
            if (pages.isNotEmpty()) {
                onUserPageTurn()
                val target = pagerState.currentPage + dir
                if (target in pages.indices) {
                    if (pageMode == 5) {
                        curlCtrl.animateTapTurn(dir, curlFromTop = false, targetPage = target)
                    } else {
                        scope.launch {
                            when (pageMode) {
                                3 -> pagerState.scrollToPage(target)
                                else -> pagerState.animateScrollToPage(target, animationSpec = gentleTurnSpec)
                            }
                        }
                    }
                } else {
                    if (dir > 0) onNextChapter() else onPrevChapter()
                }
            }
        }

        // 自动翻页：把当前页放进 key，用户手动翻页后重新计时，不再按旧节奏抢着翻
        LaunchedEffect(autoPageSec, pages.size, pagerState.currentPage) {
            if (autoPageSec <= 0 || pages.isEmpty()) return@LaunchedEffect
            while (true) {
                delay(autoPageSec * 1000L)
                val next = pagerState.currentPage + 1
                // 末页要继续往下走：翻到下一章，而不是原地空转
                if (next < pages.size) {
                    when (pageMode) {
                        3 -> pagerState.scrollToPage(next)
                        5 -> curlCtrl.animateTapTurn(1, curlFromTop = false, targetPage = next)
                        else -> pagerState.animateScrollToPage(next, animationSpec = gentleTurnSpec)
                    }
                } else {
                    goPage.value(1)
                    break
                }
            }
        }

        // 后台分页期间显示占位，算完（通常命中缓存，瞬时）自动换成正文
        if (paginating) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                androidx.compose.material3.Text(
                    "排版中…",
                    color = textColor.copy(alpha = 0.5f),
                )
            }
        }

        val sentencesNow = rememberUpdatedState(sentences)
        val parasNow = rememberUpdatedState(paras)
        val onLongPressNow = rememberUpdatedState(onLongPress)
        val onPageLayoutsNow = rememberUpdatedState(onPageLayouts)
        val swipeTurnPx = with(density) { 42.dp.toPx() }
        // 每页独立登记文本块，切页停稳时同步当前页给选区浮层，避免邻页坐标覆盖或清表丢布局
        val pageBlockLayouts = remember(chapter, pages) {
            HashMap<Int, MutableMap<Int, BlockLayout>>()
        }

        LaunchedEffect(pagerState.currentPage, pagerState.isScrollInProgress, pages) {
            if (!pagerState.isScrollInProgress && pages.isNotEmpty()) {
                onPageLayoutsNow.value(pageBlockLayouts[pagerState.currentPage]?.toMap().orEmpty())
            }
        }

        // 音量键翻页：Activity.onKeyDown 统一收，焦点在哪都能翻，不再抢 focusRequester
        LaunchedEffect(Unit) {
            vm.pageTurnRequests.collect { dir ->
                if (pagesNow.value.isNotEmpty()) goPage.value(dir)
            }
        }

        // 空页时不进 Pager：pageCount=0 的首帧量出来会崩（Index 0, size 0），
        // 后台分页（或缓存未命中）期间只显示上面的"排版中…"占位
        if (pages.isNotEmpty()) {
            val renderPage: @Composable (Int) -> Unit = { pageIndex ->
                PagedPageSlot(
                    pageIndex = pageIndex,
                    pageSpans = pages.getOrNull(pageIndex) ?: emptyList(),
                    totalPages = pages.size,
                    pageMode = pageMode,
                    pagerState = pagerState,
                    pagesNow = pagesNow,
                    sentencesNow = sentencesNow,
                    parasNow = parasNow,
                    onLongPressNow = onLongPressNow,
                    onPageLayoutsNow = onPageLayoutsNow,
                    swipeTurnPx = swipeTurnPx,
                    screenPx = screenPx,
                    screenHPx = screenHPx,
                    curlCtrl = curlCtrl,
                    onUserPageTurn = onUserPageTurn,
                    goPage = goPage,
                    onCenterTap = onCenterTap,
                    onFontZoom = onFontZoom,
                    onFontZoomEnd = onFontZoomEnd,
                    paletteBg = paletteBg,
                    bgTexture = bgTexture,
                    textureAlpha = textureAlpha,
                    bgBitmap = bgBitmap,
                    bgAlpha = bgAlpha,
                    isNight = isNight,
                    horizontalPad = horizontalPad,
                    verticalPad = verticalPad,
                    bottomPad = bottomPad,
                    chapterTitle = chapterTitle,
                    styles = styles,
                    textColor = textColor,
                    paraGap = paraGap,
                    sentences = sentences,
                    paras = paras,
                    highlightColor = highlightColor,
                    playingHere = playingHere,
                    curSentence = curSentence,
                    annotSegmentsByPara = annotSegmentsByPara,
                    selPartsByPara = selPartsByPara,
                    selStyle = selStyle,
                    pageBlockLayouts = pageBlockLayouts,
                    onBlockLayout = onBlockLayout,
                )
            }
            if (pageMode == 4) {
                VerticalPager(
                    state = pagerState,
                    beyondViewportPageCount = 1,
                    flingBehavior = pagerFling,
                    modifier = Modifier.fillMaxSize(),
                    userScrollEnabled = true,
                ) { pageIndex ->
                    renderPage(pageIndex)
                }
            } else {
                HorizontalPager(
                    state = pagerState,
                    beyondViewportPageCount = 1,
                    flingBehavior = pagerFling,
                    modifier = Modifier.fillMaxSize(),
                    // 覆盖/平移动画由 Pager 原生滑动驱动；无动画由手势瞬切；仿真由二维贝塞尔手势层独立接管
                    userScrollEnabled = pageMode != 3 && pageMode != 5,
                ) { pageIndex ->
                    renderPage(pageIndex)
                }
            }
        }
    }
}

@Composable
private fun PagedPageSlot(
    pageIndex: Int,
    pageSpans: List<PageSpan>,
    totalPages: Int,
    pageMode: Int,
    pagerState: PagerState,
    pagesNow: androidx.compose.runtime.State<List<List<PageSpan>>>,
    sentencesNow: androidx.compose.runtime.State<List<String>>,
    parasNow: androidx.compose.runtime.State<List<IntRange>>,
    onLongPressNow: androidx.compose.runtime.State<(Int, Int) -> Unit>,
    onPageLayoutsNow: androidx.compose.runtime.State<(Map<Int, BlockLayout>) -> Unit>,
    swipeTurnPx: Float,
    screenPx: Float,
    screenHPx: Float,
    curlCtrl: SimulationCurlController,
    onUserPageTurn: () -> Unit,
    goPage: androidx.compose.runtime.MutableState<(Int) -> Unit>,
    onCenterTap: () -> Unit,
    onFontZoom: (Float) -> Unit,
    onFontZoomEnd: () -> Unit,
    paletteBg: Color,
    bgTexture: Int,
    textureAlpha: Float,
    bgBitmap: androidx.compose.ui.graphics.ImageBitmap?,
    bgAlpha: Float,
    isNight: Boolean,
    horizontalPad: Dp,
    verticalPad: Dp,
    bottomPad: Dp,
    chapterTitle: String,
    styles: PaginateStyles,
    textColor: Color,
    paraGap: Int,
    sentences: List<String>,
    paras: List<IntRange>,
    highlightColor: Color,
    playingHere: Boolean,
    curSentence: Int,
    annotSegmentsByPara: Map<Int, List<Triple<Int, Int, Int>>>,
    selPartsByPara: Map<Int, List<IntRange>>,
    selStyle: SpanStyle,
    pageBlockLayouts: HashMap<Int, MutableMap<Int, BlockLayout>>,
    onBlockLayout: (paraIdx: Int, block: BlockLayout) -> Unit,
) {
    var pageRootPos by remember(pageIndex) { mutableStateOf(Offset.Zero) }
    val pageRootPosNow = rememberUpdatedState(pageRootPos)
    val curlPaths = remember { SimulationCurlPaths() }

    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                pageRootPos = coords.positionInRoot()
            }
            // 统一手势入口（不在子 Text 挂 detectTapGestures，避免吞掉 UP 导致点击翻页失效）：
            // 1) 双指捏合调字号；
            // 2) 长按超过阈值 → 用当前页 blockLayouts 精确命中（段, 字）；
            // 3) 短点击左 30% / 中 40% / 右 30% → 上一页 / 唤出菜单 / 下一页；
            // 4) 仿真模式二维跟手贝塞尔卷曲，其余翻页模式处理无动画水平滑与首末页切章。
            .pointerInput(pageMode, pageIndex, pagesNow.value, screenPx, screenHPx, curlCtrl) {
                val longPressMs = viewConfiguration.longPressTimeoutMillis
                val slop = viewConfiguration.touchSlop
                // 长按时拇指常有轻微滚动抖动，容差放宽到 1.6 倍 touchSlop，避免长按偶发失效
                val holdSlop = slop * 1.6f
                val tapSlop = slop * 1.8f
                awaitEachGesture {
                    if (pagesNow.value.isEmpty()) return@awaitEachGesture
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var pinchDist = 0f
                    var zooming = false
                    var holdMoved = false
                    var tapMoved = false
                    var longPressed = false
                    var totalDragX = 0f
                    var totalDragY = 0f
                    var lastEventMs = down.uptimeMillis
                    var dragCurlDir = 0
                    var curlFromTop = false
                    var curlTipX = screenPx
                    var curlTipY = screenHPx
                    var lastMoveX = down.position.x
                    var lastMoveMs = down.uptimeMillis
                    var dragVelX = 0f

                    fun updateCurlTip(px: Float, py: Float) {
                        if (dragCurlDir > 0) {
                            val dragLeft = down.position.x - px
                            val spanX = down.position.x.coerceAtLeast(screenPx * 0.42f)
                            curlTipX = (screenPx - dragLeft * (screenPx / spanX))
                                .coerceIn(-screenPx * 0.92f, screenPx - 1.5f)
                            val baseY = if (curlFromTop) {
                                down.position.y.coerceIn(8f, screenHPx * 0.36f)
                            } else {
                                down.position.y.coerceIn(screenHPx * 0.72f, screenHPx - 16f)
                            }
                            curlTipY = (baseY + (py - down.position.y) * 0.85f)
                                .coerceIn(10f, screenHPx - 10f)
                        } else {
                            val dragRight = px - down.position.x
                            val spanRight = (screenPx - down.position.x).coerceAtLeast(screenPx * 0.45f)
                            val prog = (dragRight / spanRight).coerceIn(0f, 1.05f)
                            curlTipX = (-screenPx * 0.55f + screenPx * 1.55f * prog)
                                .coerceIn(-screenPx * 0.92f, screenPx)
                            val baseY = if (curlFromTop) {
                                down.position.y.coerceIn(12f, screenHPx * 0.32f)
                            } else {
                                down.position.y.coerceAtLeast(screenHPx * 0.76f)
                                    .coerceAtMost(screenHPx - 14f)
                            }
                            curlTipY = (baseY + (py - down.position.y) * 0.65f)
                                .coerceIn(12f, screenHPx - 12f)
                        }
                    }

                    while (true) {
                        val elapsed = (lastEventMs - down.uptimeMillis).coerceAtLeast(0L)
                        val remainingMs = (longPressMs - elapsed).coerceAtLeast(1L)
                        val ev = if (!holdMoved && !zooming && !longPressed) {
                            withTimeoutOrNull(remainingMs) { awaitPointerEvent() }
                        } else {
                            awaitPointerEvent()
                        }
                        if (ev == null) {
                            longPressed = true
                            val layouts = pageBlockLayouts[pageIndex].orEmpty()
                            val rootPt = pageRootPosNow.value + down.position
                            hitTestText(
                                point = rootPt,
                                layouts = layouts,
                                paras = parasNow.value,
                                sentences = sentencesNow.value,
                            )?.let { hit ->
                                if (layouts.isNotEmpty()) onPageLayoutsNow.value(layouts.toMap())
                                onLongPressNow.value(hit.paragraph, hit.char)
                            }
                            continue
                        }
                        val pressed = ev.changes.filter { it.pressed }
                        if (pressed.size >= 2) {
                            if (dragCurlDir != 0) {
                                curlCtrl.finishDrag(complete = false, targetPage = pagerState.currentPage)
                                dragCurlDir = 0
                            }
                            zooming = true
                            val d = (pressed[0].position - pressed[1].position).getDistance()
                            if (pinchDist > 0f && d > 0f) {
                                val zoom = d / pinchDist
                                if (zoom > 0f && zoom != 1f) onFontZoom(zoom)
                            }
                            pinchDist = d
                            ev.changes.forEach { it.consume() }
                            continue
                        }
                        pinchDist = 0f
                        val ch = ev.changes.firstOrNull { it.id == down.id }
                        if (ch == null) {
                            if (dragCurlDir != 0) {
                                curlCtrl.finishDrag(complete = false, targetPage = pagerState.currentPage)
                                dragCurlDir = 0
                            }
                            break
                        }
                        val dtMs = (ch.uptimeMillis - lastMoveMs).coerceAtLeast(1L)
                        val instVx = (ch.position.x - lastMoveX) * 1000f / dtMs
                        dragVelX = dragVelX * 0.45f + instVx * 0.55f
                        lastMoveX = ch.position.x
                        lastMoveMs = ch.uptimeMillis
                        lastEventMs = ch.uptimeMillis

                        if (!ch.pressed) {
                            if (dragCurlDir != 0) {
                                val cur = pagerState.currentPage
                                val complete = (dragCurlDir > 0 && (
                                    curlTipX < screenPx * 0.48f ||
                                        -totalDragX > swipeTurnPx * 1.5f ||
                                        dragVelX < -380f
                                    )) ||
                                    (dragCurlDir < 0 && (
                                        curlTipX > screenPx * 0.15f ||
                                            totalDragX > swipeTurnPx * 1.5f ||
                                            dragVelX > 380f
                                        ))
                                val target = (cur + dragCurlDir).coerceIn(0, pagesNow.value.lastIndex)
                                if (complete) onUserPageTurn()
                                curlCtrl.finishDrag(complete = complete, targetPage = target)
                                dragCurlDir = 0
                                break
                            }
                            if (!zooming && !tapMoved && !longPressed &&
                                lastEventMs - down.uptimeMillis < longPressMs
                            ) {
                                val frac = if (screenPx > 0f) down.position.x / screenPx else 0.5f
                                when {
                                    frac < READER_TAP_LEFT_FRAC -> {
                                        val cur = pagerState.currentPage
                                        if (pageMode == 5 && cur > 0) {
                                            onUserPageTurn()
                                            curlCtrl.animateTapTurn(
                                                turnDir = -1,
                                                curlFromTop = down.position.y < screenHPx * 0.42f,
                                                targetPage = cur - 1,
                                            )
                                        } else {
                                            goPage.value(-1)
                                        }
                                    }
                                    frac > READER_TAP_RIGHT_FRAC -> {
                                        val cur = pagerState.currentPage
                                        if (pageMode == 5 && cur < pagesNow.value.lastIndex) {
                                            onUserPageTurn()
                                            curlCtrl.animateTapTurn(
                                                turnDir = 1,
                                                curlFromTop = down.position.y < screenHPx * 0.42f,
                                                targetPage = cur + 1,
                                            )
                                        } else {
                                            goPage.value(1)
                                        }
                                    }
                                    else -> onCenterTap()
                                }
                            } else if (pageMode == 3 && !zooming && !longPressed &&
                                kotlin.math.abs(totalDragX) > swipeTurnPx
                            ) {
                                goPage.value(if (totalDragX < 0f) 1 else -1)
                            } else if ((pageMode == 1 || pageMode == 2 || pageMode == 5) && !zooming && !longPressed &&
                                kotlin.math.abs(totalDragX) > swipeTurnPx
                            ) {
                                val cur = pagerState.currentPage
                                if (cur == 0 && totalDragX > swipeTurnPx &&
                                    pagerState.currentPageOffsetFraction <= 0.01f
                                ) {
                                    goPage.value(-1)
                                } else if (cur == pagesNow.value.lastIndex && totalDragX < -swipeTurnPx &&
                                    pagerState.currentPageOffsetFraction >= -0.01f
                                ) {
                                    goPage.value(1)
                                }
                            } else if (pageMode == 4 && !zooming && !longPressed &&
                                kotlin.math.abs(totalDragY) > swipeTurnPx
                            ) {
                                val cur = pagerState.currentPage
                                if (cur == 0 && totalDragY > swipeTurnPx &&
                                    pagerState.currentPageOffsetFraction <= 0.01f
                                ) {
                                    goPage.value(-1)
                                } else if (cur == pagesNow.value.lastIndex && totalDragY < -swipeTurnPx &&
                                    pagerState.currentPageOffsetFraction >= -0.01f
                                ) {
                                    goPage.value(1)
                                }
                            }
                            break
                        }
                        val delta = ch.position - down.position
                        totalDragX = delta.x
                        totalDragY = delta.y
                        val dist = delta.getDistance()
                        if (dist > holdSlop) {
                            holdMoved = true
                        }
                        if (pageMode == 5 && !zooming && !longPressed) {
                            if (dragCurlDir == 0 && dist > slop &&
                                kotlin.math.abs(delta.x) > kotlin.math.abs(delta.y) * 0.45f
                            ) {
                                val cur = pagerState.currentPage
                                val wantDir = if (delta.x < 0f) 1 else -1
                                val canCurl = (wantDir > 0 && cur < pagesNow.value.lastIndex) ||
                                    (wantDir < 0 && cur > 0)
                                if (canCurl) {
                                    dragCurlDir = wantDir
                                    curlFromTop = down.position.y < screenHPx * 0.42f
                                    updateCurlTip(ch.position.x, ch.position.y)
                                    curlCtrl.beginDrag(wantDir, curlFromTop, curlTipX, curlTipY)
                                    ch.consume()
                                }
                            } else if (dragCurlDir != 0) {
                                updateCurlTip(ch.position.x, ch.position.y)
                                curlCtrl.updateDrag(curlTipX, curlTipY)
                                ch.consume()
                            }
                        } else if (dist > slop && pageMode == 3 && !zooming && !longPressed &&
                            kotlin.math.abs(delta.x) > kotlin.math.abs(delta.y)
                        ) {
                            ch.consume()
                        }
                        if (dist > tapSlop) tapMoved = true
                    }
                    if (zooming) onFontZoomEnd()
                }
            }
            // 覆盖 / 仿真模式：页码靠前压在上方，全程单调过渡，不会在 50% 处反转遮挡
            .zIndex(if (pageMode == 1 || pageMode == 5) (totalPages - pageIndex).toFloat() else 0f)
            // graphicsLayer 放在绘制/背景之前：使整页背景与文字协同定位
            .graphicsLayer {
                when (pageMode) {
                    // 1 覆盖：右侧新页（d > 0）钉在原地 x=0，左侧页自然滑走露出它
                    1 -> {
                        val scrollPos = pagerState.currentPage + pagerState.currentPageOffsetFraction
                        val d = pageIndex - scrollPos
                        if (d > 0f) translationX = -d * size.width
                    }
                    // 5 仿真：下一页固定在下方待揭示；向左翻回上一页时，cur-1 临时叠回 cur 正上方执行卷入
                    5 -> {
                        val cur = pagerState.currentPage
                        val d = pageIndex - cur
                        when {
                            d > 0 -> translationX = -d * size.width
                            d == -1 && curlCtrl.active && curlCtrl.dir < 0 && cur == curlCtrl.anchorPage ->
                                translationX = size.width
                            else -> Unit
                        }
                    }
                    else -> Unit
                }
            }
            .drawWithContent {
                if (pageMode != 5 || !curlCtrl.active) {
                    drawContent()
                    return@drawWithContent
                }
                val cur = pagerState.currentPage
                if (cur != curlCtrl.anchorPage) {
                    drawContent()
                    return@drawWithContent
                }
                val curlingPage = if (curlCtrl.dir > 0) cur else (cur - 1)
                if (pageIndex != curlingPage) {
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
            }
    ) {
        Box(Modifier.fillMaxSize()) {
            ReaderBackgroundSurface(
                bgColor = paletteBg,
                bgTexture = bgTexture,
                textureAlpha = textureAlpha,
                bgBitmap = bgBitmap,
                bgAlpha = bgAlpha,
                isNight = isNight,
            )
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(start = horizontalPad, end = horizontalPad, top = verticalPad, bottom = bottomPad)
            ) {
                // 章首页顶部显示章节标题（占过的预算已在分页时扣除）
                if (pageIndex == 0 && chapterTitle.isNotBlank()) {
                    androidx.compose.material3.Text(
                        text = chapterTitle,
                        style = styles.title,
                        color = textColor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = (paraGap / 2).dp),
                    )
                }
                renderPageParagraphs(
                    pageSpans = pageSpans,
                    allSentences = sentences,
                    paras = paras,
                    styles = styles,
                    textColor = textColor,
                    highlightColor = highlightColor,
                    playingHere = playingHere,
                    curSentence = curSentence,
                    paraGap = paraGap,
                    annotSegmentsByPara = annotSegmentsByPara,
                    selPartsByPara = selPartsByPara,
                    selStyle = selStyle,
                    onBlockLayout = { pi, block ->
                        val pageMap = pageBlockLayouts.getOrPut(pageIndex) { HashMap() }
                        pageMap[pi] = block
                        if (pageIndex == pagerState.currentPage && !pagerState.isScrollInProgress) {
                            onBlockLayout(pi, block)
                        }
                    },
                )
            }
            // 覆盖模式底层微弱亮起过渡（保持纸面干净通透，不再整屏压黑）
            if (pageMode == 1 && pageIndex > 0) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val scrollPos = pagerState.currentPage + pagerState.currentPageOffsetFraction
                            val d = (pageIndex - scrollPos).coerceIn(0f, 1f)
                            alpha = d * (if (isNight) 0.06f else 0.025f)
                        }
                        .background(Color.Black)
                )
            }
            // 覆盖模式顶层书页右缘：番茄同款窄淡投影，轻勾纸张层次感
            if (pageMode == 1 && pageIndex < totalPages - 1) {
                Box(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                        .width(10.dp)
                        .graphicsLayer {
                            val scrollPos = pagerState.currentPage + pagerState.currentPageOffsetFraction
                            val d = pageIndex - scrollPos
                            alpha = if (d < -0.005f && d > -1f) 1f else 0f
                        }
                        .background(
                            Brush.horizontalGradient(
                                0.0f to Color.Transparent,
                                0.55f to Color.Black.copy(alpha = if (isNight) 0.05f else 0.025f),
                                0.90f to Color.Black.copy(alpha = if (isNight) 0.12f else 0.06f),
                                1.0f to Color.Black.copy(alpha = if (isNight) 0.18f else 0.09f),
                            )
                        )
                )
            }
        }
    }
}

/**
 * 一页中的一个片段：从（起句, 起字符）到（止句, 止字符）。
 * 片段可以跨句——放不下一整段时按行切断，断点落在句子中间，
 * 这样每页都是满的（用户反馈的"页下一大块空白"就是逐句测量的错）。
 */
internal data class PageSpan(
    val startSentence: Int,
    val startChar: Int,
    val endSentence: Int,
    val endChar: Int,
) {
    /** 覆盖的句子区间 */
    val sentenceRange: IntRange get() = startSentence..endSentence
}

/**
 * 一页内按段落分块：连续且同属一段的片段拼成一个渲染块。
 * 渲染端（每块一个 Text）和自检测试共用这一份分组，
 * 分组规则改了两边一起变，不会"测的"和"画的"各说各话。
 */
internal data class PageBlock(
    val spans: List<PageSpan>,
    val paraIdx: Int,
    /** 只有段落真正的首句（且从第 0 字符开始）才带首行缩进，跨页续块不带 */
    val isHead: Boolean,
)

internal fun groupPageBlocks(
    pageSpans: List<PageSpan>,
    paras: List<IntRange>,
): List<PageBlock> {
    val paraOf = HashMap<Int, Int>(paras.size * 4)
    paras.forEachIndexed { idx, r -> for (s in r) paraOf[s] = idx }
    val out = mutableListOf<PageBlock>()
    var curBlock = mutableListOf<PageSpan>()
    var curPara = -1
    fun flush() {
        if (curBlock.isNotEmpty()) {
            val first = curBlock.first()
            val isHead = paras.getOrNull(curPara)?.first == first.startSentence &&
                first.startChar == 0
            out.add(PageBlock(curBlock, curPara, isHead))
        }
    }
    for (sp in pageSpans) {
        val pi = paraOf[sp.startSentence] ?: -1
        if (pi != curPara) {
            flush()
            curBlock = mutableListOf()
            curPara = pi
        }
        curBlock.add(sp)
    }
    flush()
    return out
}

/** 分页三件套样式：首句缩进 / 续块无缩进 / 标题，测量和渲染共用同一组对象 */
internal data class PaginateStyles(
    val head: TextStyle,
    val body: TextStyle,
    val title: TextStyle,
)

internal fun paginateStyles(
    fontSize: Int,
    lineHeight: Int,
    fontFamily: FontFamily,
): PaginateStyles {
    val head = readerTextStyle(fontSize, lineHeight, fontFamily)
    return PaginateStyles(
        head = head,
        body = head.copy(textIndent = TextIndent.None),
        title = head.copy(
            fontSize = (fontSize + 2).sp,
            fontWeight = FontWeight.SemiBold,
            textIndent = TextIndent.None,
        ),
    )
}

/** 片段文本 */
internal fun spanText(sp: PageSpan, sentences: List<String>): String {
    if (sp.startSentence == sp.endSentence) {
        return sentences.getOrNull(sp.startSentence)
            ?.let { s ->
                val from = sp.startChar.coerceIn(0, s.length)
                val to = sp.endChar.coerceIn(from, s.length)
                s.substring(from, to)
            }
            .orEmpty()
    }
    val sb = StringBuilder()
    sentences.getOrNull(sp.startSentence)?.let { sb.append(it.substring(sp.startChar.coerceIn(0, it.length))) }
    for (si in (sp.startSentence + 1) until sp.endSentence) sb.append(sentences.getOrNull(si).orEmpty())
    sentences.getOrNull(sp.endSentence)?.let { sb.append(it.substring(0, sp.endChar.coerceIn(0, it.length))) }
    return sb.toString()
}

/** 段内绝对字符区间 → 跨句片段列表 */
private fun spansOfAbs(
    paragraph: IntRange,
    sentences: List<String>,
    fromAbs: Int,
    toAbs: Int,
): List<PageSpan> {
    val out = mutableListOf<PageSpan>()
    var acc = 0
    for (si in paragraph) {
        val len = sentences.getOrNull(si)?.length ?: 0
        val sEnd = acc + len
        if (sEnd > fromAbs && acc < toAbs) {
            val from = (fromAbs - acc).coerceIn(0, len)
            val to = (toAbs - acc).coerceIn(0, len)
            if (to > from) out.add(PageSpan(si, from, si, to))
        }
        acc = sEnd
    }
    return out
}

/**
 * 分页结果缓存：同一章 + 同一套排版参数只算一次。
 * 后台预排版（ReaderPane）和正文（PagedReader）走同一个 key：
 * 预排算完直接入表，进章时命中缓存、首帧即出正文，不再闪"排版中…"。
 */
internal object PagerCache {
    private val cache = android.util.LruCache<String, List<List<PageSpan>>>(32)

    fun peek(key: String): List<List<PageSpan>>? = cache.get(key)

    fun getOrPut(key: String, compute: () -> List<List<PageSpan>>): List<List<PageSpan>> {
        cache.get(key)?.let { return it }
        val v = compute()
        cache.put(key, v)
        return v
    }

    fun key(
        chapter: Int,
        sentences: List<String>,
        paras: List<IntRange>,
        fontSize: Int,
        lineHeight: Int,
        paraGap: Int,
        fontFamily: FontFamily,
        widthPx: Int,
        heightPx: Int,
        chapterTitle: String = "",
    ): String {
        // 全量内容哈希：只比首尾句指纹贵一次遍历，
        // 但绝不会把"同章数、同首尾"的两章当成同一页（之前会误命中）。
        val fingerprint = 31 * sentences.hashCode() + paras.hashCode()
        // fontFamily 用 identity hashCode：缓存只在进程内，remember 住的族对象是稳定的
        return "$chapter|$fingerprint|$fontSize|$lineHeight|$paraGap|${fontFamily.hashCode()}|$widthPx|$heightPx|$chapterTitle"
    }
}

/**
 * 行级分页：把全章切成若干页，每页是若干 [PageSpan]。
 *
 * 关键：**按段测量**，不是逐句测量。逐句测量时每句都按"从行首开始"算高度，
 * 句尾空白被浪费，量出来的总高比真实渲染高一截 → 每页提前放满 → 底部一大块空白。
 * 按段一次测出整段的真实行布局，放不下再在段内按行切，断点回退到最近标点。
 *
 * 其他规则：
 *  - 段落首句带 2 字缩进，跨页续段不带（和渲染端一致）；
 *  - 每个文本块（段落 / 换页后的续块）算一整个段距，Compose 的 padding 不折叠；
 *  - [title] 是第一页的普通块：和正文块一样，先量高度再占预算，
 *    不再有调用方单独算好的 `titleHeightPx` 特例（两套估算必然漂移）。
 *    渲染端画标题用的是同一个 [titleStyle] 对象，量多少画多少。
 */
internal fun paginate(
    sentences: List<String>,
    paras: List<IntRange>,
    measurer: androidx.compose.ui.text.TextMeasurer,
    styleHead: TextStyle,
    styleBody: TextStyle,
    widthPx: Float,
    heightPx: Float,
    blockGapPx: Float,
    title: String = "",
    titleStyle: TextStyle = styleHead,
): List<List<PageSpan>> {
    val maxWidth = widthPx.toInt().coerceAtLeast(1)
    fun measure(text: String, head: Boolean) = measurer.measure(
        text = AnnotatedString(text),
        style = if (head) styleHead else styleBody,
        constraints = Constraints(maxWidth = maxWidth),
    )

    val out = mutableListOf<List<PageSpan>>()
    var cur = mutableListOf<PageSpan>()
    var used = 0f
    // 第一页预算减去标题块（文本高 + 一整份段距，和渲染端的
    // Text + 上下各半段距 padding 完全对应），之后恢复整页预算
    var budget = heightPx
    if (title.isNotBlank()) {
        val titleH = measurer.measure(
            text = AnnotatedString(title),
            style = titleStyle,
            constraints = Constraints(maxWidth = maxWidth),
        ).size.height.toFloat()
        budget -= titleH + blockGapPx
    }

    fun flush() {
        if (cur.isNotEmpty()) out.add(cur)
        cur = mutableListOf()
        used = 0f
        budget = heightPx
    }

    for (range in paras) {
        val paraText = StringBuilder().let { sb ->
            for (si in range) sb.append(sentences.getOrNull(si).orEmpty())
            sb.toString()
        }
        if (paraText.isEmpty()) continue
        val paraLen = paraText.length
        var fromAbs = 0
        while (fromAbs < paraLen) {
            val rest = paraText.substring(fromAbs)
            val lr = measure(rest, fromAbs == 0)
            val h = lr.size.height.toFloat()
            val extra = blockGapPx
            val avail = budget - used - extra

            if (h <= avail) {
                // 剩余部分整块上页
                cur.addAll(spansOfAbs(range, sentences, fromAbs, paraLen))
                used += extra + h
                fromAbs = paraLen
            } else {
                // 装不下：按行切
                var k = 0
                while (k < lr.lineCount && lr.getLineBottom(k) <= avail) k++
                if (k <= 0) {
                    if (cur.isNotEmpty()) {
                        flush()
                        continue   // 换页后用完整预算重试这段
                    }
                    // 空页都装不下一行（这段比整页高）：强切本能放的行
                    while (k < lr.lineCount && lr.getLineBottom(k) <= budget - extra) k++
                    if (k <= 0) k = 1
                }
                var cut = lr.getLineEnd(k - 1)
                // 断点往最近标点回退（不越过该行行首，避免回退太多）
                val lineStart = lr.getLineStart(k - 1)
                val punct = maxOf(
                    rest.lastIndexOf('，', cut - 1), rest.lastIndexOf('。', cut - 1),
                    rest.lastIndexOf('！', cut - 1), rest.lastIndexOf('？', cut - 1),
                    rest.lastIndexOf('；', cut - 1), rest.lastIndexOf('…', cut - 1),
                    rest.lastIndexOf('、', cut - 1),
                )
                if (punct >= lineStart) cut = punct + 1
                cur.addAll(spansOfAbs(range, sentences, fromAbs, fromAbs + cut))
                flush()
                fromAbs += cut
            }
        }
    }
    flush()
    if (out.isEmpty()) out.add(emptyList())
    return out
}

/**
 * 正文统一样式。
 * 阅读（分页）和听书（滚动）必须共用这一份，否则两边字号/行距/缩进会悄悄漂移，
 * 切换模式时正文看起来就会"变样"。
 *
 * 两个对齐项是"测量 = 渲染"的关键，缺一不可：
 * - `includeFontPadding = false`：默认的字体内边距会让实测行高大于样式行高，
 *   每页底部漏 1~2 行的根因；
 * - `LineHeightStyle(Center, Trim.None)`：行高对齐方式必须显式固定，
 *   否则不同机型/版本的默认对齐会让同一套字号量出不同高度。
 * 测量端（paginate）和两个渲染端（分页块 / 滚动段）都走这个函数，
 * 所以这里改一处，三处同时生效，不会再漂移。
 */
internal fun readerTextStyle(
    fontSize: Int,
    lineHeight: Int,
    fontFamily: FontFamily,
) = TextStyle(
    fontSize = fontSize.sp,
    lineHeight = lineHeight.sp,
    // 显式置 0.sp：避免 Material3 Text 合并 Typography.bodyLarge.letterSpacing = 0.5.sp 导致实测宽度偏宽吞行
    letterSpacing = 0.sp,
    fontFamily = fontFamily,
    textIndent = TextIndent(firstLine = 2.em),
    lineBreak = LineBreak.Paragraph.copy(strictness = LineBreak.Strictness.Strict),
    lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
        alignment = androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
        trim = androidx.compose.ui.text.style.LineHeightStyle.Trim.None,
    ),
    platformStyle = androidx.compose.ui.text.PlatformTextStyle(
        includeFontPadding = false,
    ),
)

/** 把当前页的片段按段落分块渲染（和滚动模式一模一样的外观） */
@Composable
private fun renderPageParagraphs(
    pageSpans: List<PageSpan>,
    allSentences: List<String>,
    paras: List<IntRange>,
    styles: PaginateStyles,
    textColor: Color,
    highlightColor: Color,
    playingHere: Boolean,
    curSentence: Int,
    paraGap: Int,
    /** 本章划线：段落下标 -> (起, 止, 重叠层数) */
    annotSegmentsByPara: Map<Int, List<Triple<Int, Int, Int>>> = emptyMap(),
    selPartsByPara: Map<Int, List<IntRange>> = emptyMap(),
    selStyle: androidx.compose.ui.text.SpanStyle = androidx.compose.ui.text.SpanStyle(),
    onBlockLayout: (paraIdx: Int, block: BlockLayout) -> Unit = { _, _ -> },
) {
    // 每句在所属段落内的起始绝对字符偏移（划线/选区按绝对区间定位用）
    val absBase = remember(paras, allSentences) {
        val m = HashMap<Int, Int>(allSentences.size * 2)
        for (r in paras) {
            var acc = 0
            for (si in r) {
                m[si] = acc
                acc += allSentences.getOrNull(si)?.length ?: 0
            }
        }
        m
    }
    // 页内按段落分组：和自检测试用同一份 groupPageBlocks，
    // 渲染块划分改了，测试会立刻发现（分组不一致 → 高度复算对不上）
    val blocks = remember(pageSpans, paras) { groupPageBlocks(pageSpans, paras) }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Top) {
        blocks.forEach { (block, paraIdx, isParaHead) ->
            val first = block.first()
            val head = first.startSentence
            // 块内第一个字符在所属段落内的绝对偏移
            val blockAbs = (absBase[first.startSentence] ?: 0) + first.startChar
            val selRanges = selPartsByPara[paraIdx] ?: emptyList()
            val rawAnnotSegments = annotSegmentsByPara[paraIdx] ?: emptyList()
            val hlInBlock = if (playingHere && block.any { curSentence in it.sentenceRange }) curSentence else -1
            val annotated: AnnotatedString = androidx.compose.runtime.remember(
                block, playingHere, hlInBlock, highlightColor,
                selRanges, selStyle
            ) {
                var abs = blockAbs
                buildAnnotatedString {
                    for (sp in block) {
                        val piece = spanText(sp, allSentences)
                        // 片段可能跨句：句内任一部分命中高亮就算命中
                        val active = playingHere && curSentence in sp.sentenceRange
                        if (active) {
                            withStyle(SpanStyle(background = highlightColor)) { append(piece) }
                        } else {
                            // 选区高亮按绝对字符区间精确到字；划线走波浪线，不着色
                            appendMarked(
                                piece = piece,
                                absStart = abs,
                                selection = selRanges,
                                annotations = emptyList(),
                                selectionStyle = selStyle,
                                annotationStyle = SpanStyle(),
                            )
                        }
                        abs += piece.length
                    }
                }
            }
            val blockLen = annotated.length
            val annotSegments = remember(rawAnnotSegments, blockAbs, blockLen) {
                if (rawAnnotSegments.isEmpty() || blockLen <= 0) emptyList()
                else rawAnnotSegments.mapNotNull { (from, to, depth) ->
                    val relFrom = (from - blockAbs).coerceAtLeast(0)
                    val relTo = (to - blockAbs).coerceAtMost(blockLen)
                    if (relTo > relFrom) Triple(relFrom, relTo, depth) else null
                }
            }
            var rootPos by remember(first) { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
            var layoutResult by androidx.compose.runtime.remember(first, styles) {
                androidx.compose.runtime.mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null)
            }
            // 段落首块才有 2 字首行缩进；跨页续块按无缩进渲染（与分页测量一致，复用已建好的样式对象）
            val blockStyle = if (isParaHead) styles.head else styles.body

            androidx.compose.material3.Text(
                text = annotated,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = (paraGap / 2).dp)
                    .onGloballyPositioned { coords ->
                        val p = coords.positionInRoot()
                        rootPos = p
                        layoutResult?.let {
                            onBlockLayout(paraIdx, BlockLayout(p, it, blockAbs))
                        }
                    }
                    // 划线：波浪下划线（按覆盖层数换色，重叠处自动变色）
                    .drawBehind {
                        val lr = layoutResult
                        if (lr != null && annotSegments.isNotEmpty()) {
                            drawWavyUnderlines(lr, annotSegments)
                        }
                    },
                style = blockStyle,
                color = textColor,
                onTextLayout = { lr ->
                    layoutResult = lr
                    onBlockLayout(
                        paraIdx,
                        BlockLayout(rootPos, lr, blockAbs)
                    )
                },
            )
        }
    }
}
