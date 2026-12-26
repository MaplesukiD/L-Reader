package com.github.maplesukid.lreader.hearbook.reader

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 连续章节滚动流状态机 + 顶部上滑衔接上一章（方案 A）真实交互回归测试：
 * - 验证拼入上一章、裁切旧章的索引与像素偏移精确计算；
 * - 用真实 LazyColumn + createTopPullPrevConnection + settlePrependedChapterAndReveal 模拟手势：
 *   1. 从目录进入第 5 章后正常向下阅读，绝不误触发加载第 4 章；
 *   2. 在第 5 章章首手指向下拉（想看上一章），必须拼入第 4 章并露出第 4 章末尾，不再钉死在第 5 章标题。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderStreamStateTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun fakeChapter(ch: Int, paraCount: Int = 8): StreamChapter {
        val sents = List(paraCount) { p -> "第${ch + 1}章-第${p + 1}段正文内容。" }
        val paras = List(paraCount) { p -> p..p }
        return StreamChapter(
            chapter = ch,
            title = "第${ch + 1}章 标题",
            sentences = sents,
            paras = paras,
        )
    }

    @Test
    fun planPrependComputesExactAnchorAndRejectsDuplicateOrNonAdjacent() {
        val ch5 = fakeChapter(ch = 4, paraCount = 6)
        val ch4 = fakeChapter(ch = 3, paraCount = 5)
        val ch2 = fakeChapter(ch = 1, paraCount = 5)

        val plan = ReaderStreamLogic.planPrepend(
            stream = listOf(ch5),
            fallbackChapter = 4,
            prevChapter = ch4,
            currentFirstIndex = 0,
            currentFirstOffset = 0,
        )
        assertNotNull(plan)
        assertEquals(6, plan!!.addedItems) // 1 标题 + 5 段落
        assertEquals(13, plan.expectedTotalItems) // (1+5) + (1+6)
        assertEquals(6, plan.anchorIndex)
        assertEquals(0, plan.anchorOffset)
        assertEquals(listOf(3, 4), plan.newStream.map { it.chapter })

        // 重复拼同一章或跳章必须拒绝
        assertNull(ReaderStreamLogic.planPrepend(plan.newStream, 4, ch4, 6, 0))
        assertNull(ReaderStreamLogic.planPrepend(listOf(ch5), 4, ch2, 0, 0))
    }

    @Test
    fun prevAndNextChapterBoundaryRespectsBookLimits() {
        val ch0 = fakeChapter(0, 3)
        val chLast = fakeChapter(9, 3)
        assertNull("第 0 章不应再加载上一章", ReaderStreamLogic.prevChapterToLoad(listOf(ch0), 0))
        assertEquals(1, ReaderStreamLogic.nextChapterToLoad(listOf(ch0), 0, totalChapters = 10))
        assertNull("末章不应再加载下一章", ReaderStreamLogic.nextChapterToLoad(listOf(chLast), 9, totalChapters = 10))
        assertEquals(8, ReaderStreamLogic.prevChapterToLoad(listOf(chLast), 9))
    }

    @Test
    fun planTrimDropsOldHeadAndPreservesPixelOffset() {
        val stream = listOf(
            fakeChapter(2, 4), // 5 items (dropped)
            fakeChapter(3, 4), // 5 items (kept: visible-1)
            fakeChapter(4, 4), // 5 items (kept: visible)
            fakeChapter(5, 4), // 5 items (kept: visible+1)
        )
        val trim = ReaderStreamLogic.planTrim(
            stream = stream,
            anchorChapter = 4,
            visibleChapter = 4,
            currentFirstIndex = 11,
            currentFirstOffset = 42,
        )
        assertNotNull(trim)
        assertEquals(5, trim!!.removedHeadItems)
        assertEquals(listOf(3, 4, 5), trim.newStream.map { it.chapter })
        assertEquals(6, trim.newFirstIndex)
        assertEquals(42, trim.newFirstOffset)
    }

    @Test
    fun openingChapterFromCatalogAndScrollingDownDoesNotTriggerPrevLoad() {
        var latestStream by mutableStateOf(listOf(fakeChapter(4, paraCount = 8)))
        var latestVisibleIndex by mutableStateOf(0)
        var loadPrevCalls = 0

        composeRule.setContent {
            val listState = rememberLazyListState()
            val scope = rememberCoroutineScope()
            val density = LocalDensity.current
            var autoScrolling by remember { mutableStateOf(false) }
            var loadingStream by remember { mutableStateOf(false) }
            val streamNow = rememberUpdatedState(latestStream)
            val items = remember(latestStream) {
                ReaderStreamLogic.flatten(latestStream) { it.title }
            }

            val pullThresholdPx = with(density) { 16.dp.toPx() }
            val flingThresholdPx = with(density) { 200.dp.toPx() }
            val revealPx = with(density) { 140.dp.toPx() }

            val conn = remember(listState, pullThresholdPx, flingThresholdPx) {
                createTopPullPrevConnection(
                    listState = listState,
                    pullThresholdPx = pullThresholdPx,
                    flingVelocityThresholdPx = flingThresholdPx,
                    canTrigger = {
                        !autoScrolling &&
                            !loadingStream &&
                            ReaderStreamLogic.prevChapterToLoad(streamNow.value, 4) != null
                    },
                    onTriggerPrev = {
                        if (loadingStream) return@createTopPullPrevConnection
                        val prevIdx = ReaderStreamLogic.prevChapterToLoad(streamNow.value, 4)
                            ?: return@createTopPullPrevConnection
                        loadingStream = true
                        loadPrevCalls++
                        val prevCh = fakeChapter(prevIdx, paraCount = 8)
                        val plan = ReaderStreamLogic.planPrepend(
                            stream = streamNow.value,
                            fallbackChapter = 4,
                            prevChapter = prevCh,
                            currentFirstIndex = listState.firstVisibleItemIndex,
                            currentFirstOffset = listState.firstVisibleItemScrollOffset,
                        )
                        if (plan == null) {
                            loadingStream = false
                            return@createTopPullPrevConnection
                        }
                        latestStream = plan.newStream
                        scope.launch {
                            try {
                                autoScrolling = true
                                settlePrependedChapterAndReveal(
                                    listState = listState,
                                    plan = plan,
                                    revealPx = revealPx,
                                ) { settled ->
                                    latestVisibleIndex = settled
                                }
                            } finally {
                                autoScrolling = false
                                loadingStream = false
                            }
                        }
                    },
                )
            }

            Box(Modifier.fillMaxSize()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("reader_stream_list")
                        .nestedScroll(conn),
                ) {
                    items(items.size, key = { i -> items[i].key }) { idx ->
                        val item = items[idx]
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(80.dp)
                                .testTag("item_${item.key}"),
                        ) {
                            Text(
                                when (item) {
                                    is StreamItem.Title -> item.title
                                    is StreamItem.Para -> "ch${item.chapter}_p${item.paraIdx}"
                                }
                            )
                        }
                    }
                }
            }
        }

        // 1. 刚从目录打开第 5 章（chapter=4）：未向下拉时绝不自动加载第 4 章
        composeRule.waitForIdle()
        assertEquals(0, loadPrevCalls)
        assertEquals(listOf(4), latestStream.map { it.chapter })

        // 2. 正常向下阅读（手指向滑）：绝不误触发加载第 4 章
        composeRule.onNodeWithTag("reader_stream_list").performTouchInput {
            swipeUp(startY = bottom * 0.7f, endY = top + 120f, durationMillis = 250)
        }
        composeRule.waitForIdle()
        assertEquals("正常向下阅读绝不能误触发上一章加载", 0, loadPrevCalls)
        assertEquals(listOf(4), latestStream.map { it.chapter })
    }

    @Test
    fun pullingDownAtChapterStartLoadsAndRevealsPreviousChapterTail() {
        var latestStream by mutableStateOf(listOf(fakeChapter(4, paraCount = 8)))
        var latestVisibleIndex by mutableStateOf(0)
        val settledHistory = mutableListOf<Int>()
        var loadPrevCalls = 0

        composeRule.setContent {
            val listState = rememberLazyListState()
            val scope = rememberCoroutineScope()
            val density = LocalDensity.current
            var autoScrolling by remember { mutableStateOf(false) }
            var loadingStream by remember { mutableStateOf(false) }
            val streamNow = rememberUpdatedState(latestStream)
            val items = remember(latestStream) {
                ReaderStreamLogic.flatten(latestStream) { it.title }
            }

            val pullThresholdPx = with(density) { 16.dp.toPx() }
            val flingThresholdPx = with(density) { 200.dp.toPx() }
            val revealPx = with(density) { 140.dp.toPx() }

            val conn = remember(listState, pullThresholdPx, flingThresholdPx) {
                createTopPullPrevConnection(
                    listState = listState,
                    pullThresholdPx = pullThresholdPx,
                    flingVelocityThresholdPx = flingThresholdPx,
                    canTrigger = {
                        !autoScrolling &&
                            !loadingStream &&
                            ReaderStreamLogic.prevChapterToLoad(streamNow.value, 4) != null
                    },
                    onTriggerPrev = {
                        if (loadingStream) return@createTopPullPrevConnection
                        val prevIdx = ReaderStreamLogic.prevChapterToLoad(streamNow.value, 4)
                            ?: return@createTopPullPrevConnection
                        loadingStream = true
                        loadPrevCalls++
                        val prevCh = fakeChapter(prevIdx, paraCount = 8)
                        val plan = ReaderStreamLogic.planPrepend(
                            stream = streamNow.value,
                            fallbackChapter = 4,
                            prevChapter = prevCh,
                            currentFirstIndex = listState.firstVisibleItemIndex,
                            currentFirstOffset = listState.firstVisibleItemScrollOffset,
                        )
                        if (plan == null) {
                            loadingStream = false
                            return@createTopPullPrevConnection
                        }
                        latestStream = plan.newStream
                        scope.launch {
                            try {
                                autoScrolling = true
                                settlePrependedChapterAndReveal(
                                    listState = listState,
                                    plan = plan,
                                    revealPx = revealPx,
                                ) { settled ->
                                    settledHistory.add(settled)
                                    latestVisibleIndex = settled
                                }
                            } finally {
                                autoScrolling = false
                                loadingStream = false
                            }
                        }
                    },
                )
            }

            Box(Modifier.fillMaxSize()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("reader_stream_list")
                        .nestedScroll(conn),
                ) {
                    items(items.size, key = { i -> items[i].key }) { idx ->
                        val item = items[idx]
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(80.dp)
                                .testTag("item_${item.key}"),
                        ) {
                            Text(
                                when (item) {
                                    is StreamItem.Title -> item.title
                                    is StreamItem.Para -> "ch${item.chapter}_p${item.paraIdx}"
                                }
                            )
                        }
                    }
                }
            }
        }

        // 从目录打开第 5 章停在章首，手指向下拉想看上一章：应立即拼入第 4 章并露出第 4 章末尾
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reader_stream_list").performTouchInput {
            swipeDown(startY = top + 40f, endY = top + 280f, durationMillis = 300)
        }
        composeRule.waitForIdle()

        assertEquals("顶部下拉应准确触发一次上一章加载", 1, loadPrevCalls)
        assertEquals("流头应已拼入第 4 章", listOf(3, 4), latestStream.map { it.chapter })
        val addedItems = ReaderStreamLogic.itemCountOf(latestStream.first())
        assertTrue("第一步必须先立刻锚定在第 5 章标题 ($addedItems) 防止闪跳", settledHistory.firstOrNull() == addedItems)
        assertTrue(
            "拼入上一章后视野应停在第 4 章末尾区域（0 < firstVisible=$latestVisibleIndex < $addedItems，既不能钉死在第 5 章标题，也不能跳回第 4 章第 1 行）",
            latestVisibleIndex in 1 until addedItems,
        )
    }

    @Test
    fun edgeAutoScrollDeltaScalesSmoothlyAtTopAndBottomHotZones() {
        // 视口 [100, 900]，热区 100px，单帧最大步长 20px
        assertEquals(0f, computeEdgeAutoScrollDelta(500f, 100f, 900f, 100f, 20f), 1e-4f)
        assertEquals(0f, computeEdgeAutoScrollDelta(200f, 100f, 900f, 100f, 20f), 1e-4f)
        assertEquals(0f, computeEdgeAutoScrollDelta(800f, 100f, 900f, 100f, 20f), 1e-4f)

        val slowDown = computeEdgeAutoScrollDelta(820f, 100f, 900f, 100f, 20f)
        val fastDown = computeEdgeAutoScrollDelta(900f, 100f, 900f, 100f, 20f)
        assertTrue("进入底部热区必须返回正向向下滚动量", slowDown > 0f)
        assertTrue("越贴近底部边缘滚动越快", fastDown > slowDown)
        assertEquals(20f, fastDown, 1e-3f)

        val slowUp = computeEdgeAutoScrollDelta(180f, 100f, 900f, 100f, 20f)
        val fastUp = computeEdgeAutoScrollDelta(100f, 100f, 900f, 100f, 20f)
        assertTrue("进入顶部热区必须返回负向向上滚动量", slowUp < 0f)
        assertTrue("越贴近顶部边缘向上滚动越快", fastUp < slowUp)
        assertEquals(-20f, fastUp, 1e-3f)
    }

    @Test
    fun streamSelectionSupportsMultiParagraphAndCrossChapterExtraction() {
        val ch39 = StreamChapter(
            chapter = 39,
            title = "第40章 物资",
            sentences = listOf("周晓晓眼神之中闪过失望。", "“怎么都是这些啊！”"),
            paras = listOf(0..0, 1..1),
        )
        val ch40 = StreamChapter(
            chapter = 40,
            title = "第41章 分配物资",
            sentences = listOf("陈野分到了两条华子。", "“陈野，你的烟抽完了来找我换！”"),
            paras = listOf(0..0, 1..1),
        )
        val stream = listOf(ch39, ch40)
        val start = StreamTextPos(39, 0, 3) // 从“眼神之中闪过失望。”开始
        val end = StreamTextPos(40, 1, 6)   // 到下一章第 2 段““陈野，你的”结束

        val ranges = streamSelectionRanges(start, end, stream)
        assertEquals(setOf(39, 40), ranges.keys)
        assertEquals(listOf(3 until 12), ranges[39]?.get(0))
        assertEquals(listOf(0 until 10), ranges[39]?.get(1))
        assertEquals(listOf(0 until 10), ranges[40]?.get(0))
        assertEquals(listOf(0 until 6), ranges[40]?.get(1))

        val forwardText = extractStreamSelectionText(start, end, stream)
        val reversedText = extractStreamSelectionText(end, start, stream)
        assertEquals("反向拖拽起点终点归一后文本必须完全一致", forwardText, reversedText)
        assertEquals(
            "眼神之中闪过失望。\n“怎么都是这些啊！”\n第41章 分配物资\n陈野分到了两条华子。\n“陈野，你的",
            forwardText,
        )
    }
}
