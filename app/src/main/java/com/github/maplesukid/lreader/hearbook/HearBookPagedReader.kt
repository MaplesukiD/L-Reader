package com.github.maplesukid.lreader.hearbook

import androidx.compose.foundation.background
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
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
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    /** 翻页方式：1 覆盖 2 平移 3 无动画 */
    pageMode: Int = 3,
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
    /** 本章总页数（分页完成后回调一次，流式页数统计用） */
    onPageCount: (Int) -> Unit = {},
    /** 文本测量器：由上层创建并传入，后台预分页也要用同一个 */
    measurer: androidx.compose.ui.text.TextMeasurer,
    /** 分页视口尺寸（px）：上层拿去后台预分页其他章 */
    onViewport: (width: Float, height: Float) -> Unit = { _, _ -> },
) {
    val paras = remember(paragraphs, sentences) {
        if (paragraphs.isNotEmpty()) paragraphs
        else if (sentences.isNotEmpty()) listOf(0 until sentences.size)
        else emptyList()
    }

    val density = LocalDensity.current

    BoxWithConstraints(Modifier.fillMaxSize().background(paletteBg)) {
        val horizontalPad = 20.dp
        val verticalPad = 12.dp
        val widthPx = with(density) { (maxWidth - horizontalPad * 2).toPx() }
        val heightPx = with(density) { (maxHeight - verticalPad * 2).toPx() }
        val screenPx = with(density) { maxWidth.toPx() }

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
        val pages by produceState<List<List<PageSpan>>>(
            initialValue = PagerCache.peek(paginateKey) ?: emptyList(),
            key1 = paginateKey,
        ) {
            if (value.isNotEmpty()) return@produceState
            value = withContext(Dispatchers.Default) {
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

        // 分页在后台算（命中缓存时首帧即好）：算完前 pages 为空，只显示占位
        val paginating = pages.isEmpty()
        val startPage = remember(pages, startAtEnd) {
            if (pages.isEmpty()) 0
            // 从上一章翻过来：停在最后一页
            else if (startAtEnd) pages.lastIndex
            else pageIndexForSentence(pages.map { p -> p.map { it.sentenceRange } }, initialSentence)
        }

        val pagerState = rememberPagerState(initialPage = startPage) { pages.size }

        val scope = rememberCoroutineScope()

        // 音量键翻页：需要一个焦点
        val focusReq = remember { FocusRequester() }
        LaunchedEffect(pageMode) {
            runCatching { focusReq.requestFocus() }
        }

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
        LaunchedEffect(pagerState.currentPage, pages.size) {
            if (!pageSettled) return@LaunchedEffect
            val firstSentence = pages.getOrNull(pagerState.currentPage)?.firstOrNull()?.startSentence ?: 0
            onPageInfo(pagerState.currentPage + 1, pages.size, firstSentence)
        }

        // 听书跟读：朗读进度翻出当前页时自动翻页，否则分页模式下高亮会"读出去了"
        LaunchedEffect(curSentence, followPlaying, pages.size) {
            if (!followPlaying || curSentence < 0 || pages.isEmpty()) return@LaunchedEffect
            val target = pages.indexOfFirst { p -> p.any { curSentence in it.sentenceRange } }
            if (target >= 0 && target != pagerState.currentPage) {
                runCatching { pagerState.animateScrollToPage(target) }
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
                    scope.launch {
                        if (pageMode == 3) pagerState.scrollToPage(target)
                        else pagerState.animateScrollToPage(target)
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
                if (next < pages.size) pagerState.animateScrollToPage(next)
                else {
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


        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxSize()
                // 音量键翻页
                .focusRequester(focusReq)
                .focusable()
                .onKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                    when (e.key) {
                        Key.VolumeDown -> {
                            goPage.value(1); true
                        }

                        Key.VolumeUp -> {
                            goPage.value(-1); true
                        }

                        else -> false
                    }
                }
                // 单一手势源：拖动跟手、松手吸附、点击分区，全在这一处处理。
                // Pager 自己不接收手势，避免和点击/长按互相抢事件。
                .pointerInput(pageMode, pages.size) {
                    val slop = viewConfiguration.touchSlop
                    val longPressMs = viewConfiguration.longPressTimeoutMillis
                    awaitEachGesture {
                        // 后台分页中：不消费任何手势，避免误翻页/误切章
                        if (pages.isEmpty()) return@awaitEachGesture
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var dx = 0f
                        var dragging = false
                        // 双指缩放中：放弃本次翻页手势，并把已应用的位移还回去
                        var zooming = false
                        var pinchDist = 0f
                        var endTime = down.uptimeMillis
                        var lastX = down.position.x
                        var lastT = down.uptimeMillis
                        var vx = 0f

                        while (true) {
                            val ev = awaitPointerEvent()
                            val pressed = ev.changes.filter { it.pressed }
                            if (pressed.size >= 2) {
                                // 双指 = 缩放字号：撤销翻页位移，吞掉事件，等手指抬起
                                if (!zooming && dragging) {
                                    // 每帧应用的是 -delta，累计就是 -dx，撤销用 +dx
                                    runCatching { pagerState.dispatchRawDelta(dx) }
                                    dx = 0f
                                    dragging = false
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
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            endTime = ch.uptimeMillis
                            if (!ch.pressed) break
                            val delta = ch.positionChange().x
                            dx += delta
                            // 记录速度（px/ms），用于甩动判定
                            val dt = ch.uptimeMillis - lastT
                            if (dt > 0) vx = (ch.position.x - lastX) / dt
                            lastX = ch.position.x
                            lastT = ch.uptimeMillis
                            if (!dragging && kotlin.math.abs(dx) > slop) dragging = true
                            if (dragging) {
                                ch.consume()
                                pagerState.dispatchRawDelta(-delta)
                            }
                        }

                        val wasZooming = zooming
                        if (zooming) {
                            zooming = false
                            onFontZoomEnd()
                        }
                        // 按住超过长按时长 = 长按，交给段落自己的检测器，这里不要再翻页
                        val held = endTime - down.uptimeMillis
                        if (wasZooming) {
                            // 双指手势：不翻页也不点击
                        } else if (dragging) {
                            // 按"离哪一页最近"吸附
                            val pos = pagerState.currentPage + pagerState.currentPageOffsetFraction
                            var target = kotlin.math.round(pos).toInt()
                            // 甩动：即使没超过半页，也给一页的方向
                            if (vx < -0.6f) {
                                target = target.coerceAtLeast(pagerState.currentPage + 1)
                            } else if (vx > 0.6f) {
                                target = target.coerceAtMost(pagerState.currentPage - 1)
                            }
                            val atLast = pagerState.currentPage >= pages.lastIndex
                            val atFirst = pagerState.currentPage <= 0
                            when {
                                target < 0 -> {
                                    onUserPageTurn()
                                    scope.launch { pagerState.scrollToPage(0) }
                                    goPage.value(-1)
                                }

                                target >= pages.size -> {
                                    onUserPageTurn()
                                    scope.launch {
                                        pagerState.scrollToPage((pages.size - 1).coerceAtLeast(0))
                                    }
                                    goPage.value(1)
                                }

                                // 已在末页还往左拖：pager 自身会夹住，scrollPos 过不去，
                                // 只能靠累计位移判断"用户还想往后翻"
                                atLast && dx < -size.width * 0.15f -> {
                                    onUserPageTurn()
                                    scope.launch {
                                        pagerState.animateScrollToPage(pages.lastIndex.coerceAtLeast(0))
                                    }
                                    goPage.value(1)
                                }

                                atFirst && dx > size.width * 0.15f -> {
                                    onUserPageTurn()
                                    scope.launch { pagerState.animateScrollToPage(0) }
                                    goPage.value(-1)
                                }

                                else -> {
                                    // 只有真翻了页才关跟读；拖一半又弹回原页不算
                                    if (target != pagerState.currentPage) onUserPageTurn()
                                    scope.launch {
                                        if (pageMode == 3) pagerState.scrollToPage(target)
                                        else pagerState.animateScrollToPage(target)
                                    }
                                }
                            }
                        } else if (held < longPressMs) {
                            // 没有拖动 = 点击：按 x 分区
                            val w = size.width.toFloat()
                            val frac = if (w > 0f) down.position.x / w else 0.5f
                            when {
                                frac < 0.30f -> goPage.value(-1)
                                frac > 0.70f -> goPage.value(1)
                                else -> onCenterTap()
                            }
                        }
                    }
                },
            // 手势全部自己处理，Pager 只负责布局
            userScrollEnabled = false,
        ) { pageIndex ->
             val indices = pages.getOrNull(pageIndex) ?: emptyList()

            // 只在换页时读一次（用于 zIndex），翻页过程中的偏移不参与组合期
            val isCurrentPage = pageIndex == pagerState.currentPage

            Box(
                Modifier
                    .fillMaxSize()
                    // 覆盖模式下当前页要压在新页上面
                    .zIndex(if (pageMode == 1 && isCurrentPage) 1f else 0f)
                    // graphicsLayer 必须放在 background 前面：
                    // 这样位移会把"背景 + 文字"整页一起带着走
                    .graphicsLayer {
                        when (pageMode) {
                            // 1 覆盖：把"还没轮到的那页"钉在原地，
                            // 当前页自然滑走露出它。
                            // 只钉 ahead（或向后滑时的 behind），
                            // 否则翻页过半时 currentPage 翻转会让旧页被拽回来（看起来又翻了一次）
                            1 -> {
                                // 在绘制期读，偏移变化只让图层失效，不触发重组
                                val frac = pagerState.currentPageOffsetFraction
                                val scrollPos = pagerState.currentPage + frac
                                val d = pageIndex - scrollPos
                                val pin = d > 0f || (d < 0f && frac < 0f)
                                if (pin) translationX = -d * size.width
                            }

                            // 2 平移 = 系统默认；3 无动画 = 也不加效果
                            else -> Unit
                        }
                    }
            ) {
                Column(
                    Modifier
                        .fillMaxSize()
                        // 必须有不透明背景：分页器会把相邻两页同时画出来
                        .background(paletteBg)
                        .padding(horizontal = horizontalPad, vertical = verticalPad)
                ) {
                    // 章首页顶部显示章节标题（占过的预算已在分页时扣除）
                    if (pageIndex == 0 && chapterTitle.isNotBlank()) {
                        androidx.compose.material3.Text(
                            text = chapterTitle,
                            style = titleStyle,
                            color = textColor,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = (paraGap / 2).dp),
                        )
                    }
                    renderPageParagraphs(
                    pageSpans = indices,
                    allSentences = sentences,
                    paras = paras,
                    fontSize = fontSize,
                    lineHeight = lineHeight,
                    fontFamily = fontFamily,
                    textColor = textColor,
                    highlightColor = highlightColor,
                    playingHere = playingHere,
                    curSentence = curSentence,
                    screenPx = screenPx,
                    paraGap = paraGap,
                    onCenterTap = onCenterTap,
                    onPrevPage = { goPage.value(-1) },
                    onNextPage = { goPage.value(1) },
                    onLongPress = onLongPress,
                    annotSegmentsByPara = annotSegmentsByPara,
                    selPartsByPara = selPartsByPara,
                    selStyle = selStyle,
                    onBlockLayout = onBlockLayout,
                )
                }
                // 覆盖模式：正在被拉走的那一页，右边缘留一道很淡的投影
                // alpha 在绘制期算，静止时透明度归零，不参与组合期重组
                if (pageMode == 1 && isCurrentPage) {
                    Box(
                        Modifier
                            .align(Alignment.CenterEnd)
                            .fillMaxHeight()
                            .width(10.dp)
                            .graphicsLayer {
                                alpha =
                                    if (pagerState.currentPageOffsetFraction != 0f) 1f else 0f
                            }
                            .background(
                                Brush.horizontalGradient(
                                    listOf(Color.Black.copy(alpha = 0.10f), Color.Transparent)
                                )
                            )
                    )
                }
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
            ?.substring(
                sp.startChar.coerceIn(0, Int.MAX_VALUE),
                sp.endChar.coerceIn(0, Int.MAX_VALUE),
            )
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
    fontFamily = fontFamily,
    textIndent = TextIndent(firstLine = 2.em),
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
    fontSize: Int,
    lineHeight: Int,
    fontFamily: FontFamily,
    textColor: Color,
    highlightColor: Color,
    playingHere: Boolean,
    curSentence: Int,
    screenPx: Float,
    paraGap: Int,
    onCenterTap: () -> Unit,
    onPrevPage: () -> Unit,
    onNextPage: () -> Unit,
    onLongPress: (paraIdx: Int, absChar: Int) -> Unit,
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
            val annotSegments = annotSegmentsByPara[paraIdx] ?: emptyList()
            val annotated: AnnotatedString = androidx.compose.runtime.remember(
                block, playingHere, curSentence, highlightColor,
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
            val itemPos = 0f
            var offsetX = 0f
            var offsetY = 0f
            var layoutResult by androidx.compose.runtime.remember(first) {
                androidx.compose.runtime.mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null)
            }
            // 段落首块才有 2 字首行缩进；跨页续块按无缩进渲染（与分页测量一致）
            val blockStyle = if (isParaHead) readerTextStyle(fontSize, lineHeight, fontFamily)
            else readerTextStyle(fontSize, lineHeight, fontFamily).copy(textIndent = TextIndent.None)

            androidx.compose.material3.Text(
                text = annotated,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = (paraGap / 2).dp)
                    .onGloballyPositioned { coords ->
                        val p = coords.positionInRoot()
                        offsetX = p.x
                        offsetY = p.y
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
                    }
                    // 长按选字：只处理长按。
                    // 有选区时最上层的选区浮层会吞掉点击，翻页/抽屉都不受影响
                    .pointerInput(head, block.last()) {
                        detectTapGestures(
                            onLongPress = { pos ->
                                runCatching {
                                    val lr = layoutResult ?: return@runCatching
                                    val absInBlock = lr.getOffsetForPosition(pos)
                                        .coerceIn(0, lr.getLineEnd(lr.lineCount - 1))
                                    // 块内偏移 + 块在段内的起始 = 段内字符偏移
                                    onLongPress(paraIdx, blockAbs + absInBlock)
                                }
                            }
                        )
                    },
                style = blockStyle,
                color = textColor,
                onTextLayout = { lr ->
                    layoutResult = lr
                    onBlockLayout(
                        paraIdx,
                        BlockLayout(androidx.compose.ui.geometry.Offset(offsetX, offsetY), lr, blockAbs)
                    )
                },
            )
        }
    }
}
