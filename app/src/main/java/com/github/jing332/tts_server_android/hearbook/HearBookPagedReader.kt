package com.github.jing332.tts_server_android.hearbook

import androidx.compose.foundation.background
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
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
    selectedSentence: Int,
    initialSentence: Int,
    autoPageSec: Int,
    /** 翻页方式：1 覆盖 2 平移 3 无动画 */
    pageMode: Int = 3,
    /** 段间距（dp），和滚动模式共用 */
    /** 打开后停在最后一页（从上一章翻过来时用） */
    startAtEnd: Boolean = false,
    paraGap: Int = 18,
    onCenterTap: () -> Unit,
    onLongPress: (sentence: Int, x: Float, y: Float) -> Unit,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onPageInfo: (page: Int, total: Int, firstSentence: Int) -> Unit = { _, _, _ -> },
) {
    val paras = remember(paragraphs, sentences) {
        if (paragraphs.isNotEmpty()) paragraphs
        else if (sentences.isNotEmpty()) listOf(0 until sentences.size)
        else emptyList()
    }

    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()

    BoxWithConstraints(Modifier.fillMaxSize().background(paletteBg)) {
        val horizontalPad = 20.dp
        val verticalPad = 12.dp
        val widthPx = with(density) { (maxWidth - horizontalPad * 2).toPx() }
        val heightPx = with(density) { (maxHeight - verticalPad * 2).toPx() }
        val screenPx = with(density) { maxWidth.toPx() }
        val gapPx = with(density) { (paraGap / 2).dp.toPx() }

        // 按测量高度切页：和滚动模式同样的字体 / 行距 / 段距
        val pages = remember(
            sentences, paras, fontSize, lineHeight, fontFamily,
            widthPx, heightPx, gapPx
        ) {
            val style = TextStyle(
                fontSize = fontSize.sp,
                lineHeight = lineHeight.sp,
                fontFamily = fontFamily,
            )
            val out = mutableListOf<List<Int>>()
            var cur = mutableListOf<Int>()
            var used = 0f
            // 同长度句子的排版高度基本一致（中文尤其明显），缓存后能省掉大半 measure
            val heightCache = HashMap<String, Float>()
            for (range in paras) {
                for (si in range) {
                    val s = sentences.getOrNull(si) ?: continue
                    val h = heightCache.getOrPut(s) {
                        runCatching {
                            measurer.measure(
                                text = AnnotatedString(s),
                                style = style,
                                constraints = Constraints(maxWidth = widthPx.toInt().coerceAtLeast(1))
                            ).size.height.toFloat()
                        }.getOrDefault(lineHeight * density.density)
                    }
                    val extra = if (si == range.first) gapPx else 0f
                    if (cur.isNotEmpty() && used + h + extra > heightPx) {
                        out.add(cur)
                        cur = mutableListOf()
                        used = 0f
                    }
                    cur.add(si)
                    used += h + extra
                }
            }
            if (cur.isNotEmpty()) out.add(cur)
            if (out.isEmpty()) out.add(emptyList())
            out
        }

        val startPage = remember(pages, startAtEnd) {
            if (pages.isEmpty()) 0
            // 从上一章翻过来：停在最后一页
            else if (startAtEnd) pages.lastIndex
            else pages.indexOfFirst { p -> initialSentence in p }.let { if (it < 0) 0 else it }
        }

        val pagerState = rememberPagerState(initialPage = startPage) { pages.size }

        val scope = rememberCoroutineScope()

        // 音量键翻页：需要一个焦点
        val focusReq = remember { FocusRequester() }
        LaunchedEffect(pageMode) {
            runCatching { focusReq.requestFocus() }
        }

        // 章节切换时回到对应页
        LaunchedEffect(startPage) {
            if (pagerState.currentPage != startPage) {
                runCatching { pagerState.scrollToPage(startPage) }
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
            val firstSentence = pages.getOrNull(pagerState.currentPage)?.firstOrNull() ?: 0
            onPageInfo(pagerState.currentPage + 1, pages.size, firstSentence)
        }

        // 翻页动作放进 state：手势块只 capture 一次，直接调局部函数会拿到首次组合的旧闭包
        // （旧闭包里的 pages / onNextChapter 都是旧的，导致末页跳章失效）
        val goPage = androidx.compose.runtime.remember {
            androidx.compose.runtime.mutableStateOf<(Int) -> Unit>({})
        }
        goPage.value = { dir ->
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

        // 自动翻页
        LaunchedEffect(autoPageSec, pages.size) {
            if (autoPageSec <= 0) return@LaunchedEffect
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
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var dx = 0f
                        var dragging = false
                        var endTime = down.uptimeMillis
                        var lastX = down.position.x
                        var lastT = down.uptimeMillis
                        var vx = 0f

                        while (true) {
                            val ev = awaitPointerEvent()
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

                        // 按住超过长按时长 = 长按，交给段落自己的检测器，这里不要再翻页
                        val held = endTime - down.uptimeMillis
                        if (dragging) {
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
                                    scope.launch { pagerState.scrollToPage(0) }
                                    goPage.value(-1)
                                }

                                target >= pages.size -> {
                                    scope.launch {
                                        pagerState.scrollToPage((pages.size - 1).coerceAtLeast(0))
                                    }
                                    goPage.value(1)
                                }

                                // 已在末页还往左拖：pager 自身会夹住，scrollPos 过不去，
                                // 只能靠累计位移判断"用户还想往后翻"
                                atLast && dx < -size.width * 0.15f -> {
                                    scope.launch {
                                        pagerState.animateScrollToPage(pages.lastIndex.coerceAtLeast(0))
                                    }
                                    goPage.value(1)
                                }

                                atFirst && dx > size.width * 0.15f -> {
                                    scope.launch { pagerState.animateScrollToPage(0) }
                                    goPage.value(-1)
                                }

                                else -> scope.launch {
                                    if (pageMode == 3) pagerState.scrollToPage(target)
                                    else pagerState.animateScrollToPage(target)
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
                    renderPageParagraphs(
                    pageIndices = indices,
                    allSentences = sentences,
                    paras = paras,
                    fontSize = fontSize,
                    lineHeight = lineHeight,
                    fontFamily = fontFamily,
                    textColor = textColor,
                    highlightColor = highlightColor,
                    playingHere = playingHere,
                    curSentence = curSentence,
                    selectedSentence = selectedSentence,
                    screenPx = screenPx,
                    paraGap = paraGap,
                    onCenterTap = onCenterTap,
                    onPrevPage = { goPage.value(-1) },
                    onNextPage = { goPage.value(1) },
                    onLongPress = onLongPress,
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
 * 正文统一样式。
 * 阅读（分页）和听书（滚动）必须共用这一份，否则两边字号/行距/缩进会悄悄漂移，
 * 切换模式时正文看起来就会"变样"。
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
)

/** 把当前页的句子按段落分块渲染（和滚动模式一模一样的外观） */
@Composable
private fun renderPageParagraphs(
    pageIndices: List<Int>,
    allSentences: List<String>,
    paras: List<IntRange>,
    fontSize: Int,
    lineHeight: Int,
    fontFamily: FontFamily,
    textColor: Color,
    highlightColor: Color,
    playingHere: Boolean,
    curSentence: Int,
    selectedSentence: Int,
    screenPx: Float,
    paraGap: Int,
    onCenterTap: () -> Unit,
    onPrevPage: () -> Unit,
    onNextPage: () -> Unit,
    onLongPress: (Int, Float, Float) -> Unit,
) {
    // 页内按段落分组：连续且同属一段的句子拼一起
    val blocks = remember(pageIndices, paras) {
        // 预先建 句子→段落 映射，避免每句都做一次 indexOfFirst（长章节会卡）
        val paraOf = HashMap<Int, Int>(paras.size * 4)
        paras.forEachIndexed { idx, r -> for (s in r) paraOf[s] = idx }
        val out = mutableListOf<MutableList<Int>>()
        var curBlock = mutableListOf<Int>()
        var curPara = -1
        for (si in pageIndices) {
            val pi = paraOf[si] ?: -1
            if (pi != curPara) {
                if (curBlock.isNotEmpty()) out.add(curBlock)
                curBlock = mutableListOf()
                curPara = pi
            }
            curBlock.add(si)
        }
        if (curBlock.isNotEmpty()) out.add(curBlock)
        out
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Top) {
        blocks.forEach { block ->
            val head = block.first()
            val annotated: AnnotatedString = androidx.compose.runtime.remember(
                block, playingHere, curSentence, selectedSentence, highlightColor
            ) {
                buildAnnotatedString {
                    for (si in block) {
                        val s = allSentences.getOrNull(si) ?: continue
                        val active = playingHere && si == curSentence
                        val chosen = si == selectedSentence
                        withStyle(
                            SpanStyle(
                                background = when {
                                    active -> highlightColor
                                    chosen -> highlightColor.copy(alpha = 0.07f)
                                    else -> Color.Transparent
                                }
                            )
                        ) { append(s) }
                    }
                }
            }
            val itemPos = 0f
            var offsetX = 0f
            var offsetY = 0f
            var layoutResult by androidx.compose.runtime.remember(block.first()) {
                androidx.compose.runtime.mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null)
            }

            androidx.compose.material3.Text(
                text = annotated,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = (paraGap / 2).dp)
                    .onGloballyPositioned { coords ->
                        val p = coords.positionInRoot()
                        offsetX = p.x
                        offsetY = p.y
                    }
                    // 长按取句：只处理长按，普通点击会冒泡给分页器统一处理
                    .pointerInput(head, block.last()) {
                        detectTapGestures(
                            onLongPress = { pos ->
                                var found = head
                                val lr = layoutResult
                                if (lr != null) {
                                    val off = lr.getOffsetForPosition(pos)
                                    var acc = 0
                                    for (si in block) {
                                        val len = allSentences.getOrNull(si)?.length ?: 0
                                        if (off <= acc + len) {
                                            found = si
                                            break
                                        }
                                        acc += len
                                    }
                                }
                                onLongPress(found, offsetX + pos.x, offsetY + pos.y)
                            }
                        )
                    },
                style = readerTextStyle(fontSize, lineHeight, fontFamily),
                color = textColor,
                onTextLayout = { layoutResult = it },
            )
        }
    }
}
