package com.github.maplesukid.lreader.hearbook.reader

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 连续章节滚动流的纯状态计算与顶部衔接逻辑：
 * 从 2000+ 行 ReaderPane Composable 中抽离，确保流窗口拼章、索引/偏移重算、章界裁切
 * 和顶部拉入上一章手势可直接通过单测与 Compose UI 测试回归验证。
 */
internal object ReaderStreamLogic {

    data class PrependPlan(
        val newStream: List<StreamChapter>,
        val addedItems: Int,
        val expectedTotalItems: Int,
        /** 拼入上一章后，原视野锚点在新流中的 item 下标 */
        val anchorIndex: Int,
        /** 拼入上一章后，原视野锚点在新流中的像素偏移 */
        val anchorOffset: Int,
    )

    data class TrimPlan(
        val newStream: List<StreamChapter>,
        val removedHeadItems: Int,
        val newFirstIndex: Int,
        val newFirstOffset: Int,
    )

    fun itemCountOf(ch: StreamChapter): Int = ch.paras.size + 1

    fun totalItems(stream: List<StreamChapter>): Int = stream.sumOf(::itemCountOf)

    fun flatten(
        stream: List<StreamChapter>,
        titleOf: (StreamChapter) -> String,
    ): List<StreamItem> {
        val out = ArrayList<StreamItem>(totalItems(stream))
        for (sc in stream) {
            out.add(StreamItem.Title(sc.chapter, titleOf(sc)))
            sc.paras.forEachIndexed { pi, r -> out.add(StreamItem.Para(sc.chapter, pi, r)) }
        }
        return out
    }

    fun titleIndex(items: List<StreamItem>, chapter: Int): Int =
        items.indexOfFirst { it is StreamItem.Title && it.chapter == chapter }

    fun paraIndex(items: List<StreamItem>, chapter: Int, paraIdx: Int): Int =
        items.indexOfFirst { it is StreamItem.Para && it.chapter == chapter && it.paraIdx == paraIdx }

    fun prevChapterToLoad(stream: List<StreamChapter>, fallbackChapter: Int): Int? {
        val prev = (stream.firstOrNull()?.chapter ?: fallbackChapter) - 1
        if (prev < 0) return null
        if (stream.any { it.chapter == prev }) return null
        return prev
    }

    fun nextChapterToLoad(
        stream: List<StreamChapter>,
        fallbackChapter: Int,
        totalChapters: Int,
    ): Int? {
        val next = (stream.lastOrNull()?.chapter ?: fallbackChapter) + 1
        if (next < 0 || next >= totalChapters) return null
        if (stream.any { it.chapter == next }) return null
        return next
    }

    fun planPrepend(
        stream: List<StreamChapter>,
        fallbackChapter: Int,
        prevChapter: StreamChapter,
        currentFirstIndex: Int,
        currentFirstOffset: Int,
    ): PrependPlan? {
        val expectedPrev = (stream.firstOrNull()?.chapter ?: fallbackChapter) - 1
        if (prevChapter.chapter != expectedPrev) return null
        if (stream.any { it.chapter == prevChapter.chapter }) return null
        val added = itemCountOf(prevChapter)
        val newStream = listOf(prevChapter) + stream
        return PrependPlan(
            newStream = newStream,
            addedItems = added,
            expectedTotalItems = totalItems(newStream),
            anchorIndex = (currentFirstIndex + added).coerceAtLeast(0),
            anchorOffset = currentFirstOffset.coerceAtLeast(0),
        )
    }

    fun planAppend(
        stream: List<StreamChapter>,
        fallbackChapter: Int,
        nextChapter: StreamChapter,
    ): List<StreamChapter>? {
        val expectedNext = (stream.lastOrNull()?.chapter ?: fallbackChapter) + 1
        if (nextChapter.chapter != expectedNext) return null
        if (stream.any { it.chapter == nextChapter.chapter }) return null
        return stream + nextChapter
    }

    fun planTrim(
        stream: List<StreamChapter>,
        anchorChapter: Int,
        visibleChapter: Int,
        currentFirstIndex: Int,
        currentFirstOffset: Int,
    ): TrimPlan? {
        if (stream.size <= 1) return null
        val keep = { c: Int -> c == anchorChapter || c in (visibleChapter - 1)..(visibleChapter + 1) }
        val dropHead = stream.takeWhile { !keep(it.chapter) }
        val tailDropped = stream.drop(dropHead.size).any { !keep(it.chapter) }
        if (dropHead.isEmpty() && !tailDropped) return null
        val removedHead = dropHead.sumOf(::itemCountOf)
        val trimmed = stream.drop(dropHead.size).filter { keep(it.chapter) }
        val newIdx = (currentFirstIndex - removedHead).coerceAtLeast(0)
        val newOff = if (currentFirstIndex >= removedHead) currentFirstOffset.coerceAtLeast(0) else 0
        return TrimPlan(
            newStream = trimmed,
            removedHeadItems = removedHead,
            newFirstIndex = newIdx,
            newFirstOffset = newOff,
        )
    }
}

/**
 * 顶部下拉 / 快速上甩触顶衔接上一章的 NestedScrollConnection（方案 A：无缝滑入上一章）。
 *
 * - 正常向下阅读（available.y <= 0）绝不误触发；
 * - 流顶（index=0, offset=0）手指向下拉超过 [pullThresholdPx] 立即触发；
 * - 从章首前几段快速上甩触顶，若剩余速度 > [flingVelocityThresholdPx] 同样立即触发，不再丢惯性。
 */
internal fun createTopPullPrevConnection(
    listState: LazyListState,
    pullThresholdPx: Float,
    flingVelocityThresholdPx: Float,
    canTrigger: () -> Boolean,
    onTriggerPrev: () -> Unit,
): NestedScrollConnection {
    var pullAccum = 0f
    return object : NestedScrollConnection {
        override fun onPostScroll(
            consumed: Offset,
            available: Offset,
            source: NestedScrollSource,
        ): Offset {
            val atTop = listState.firstVisibleItemIndex == 0 &&
                listState.firstVisibleItemScrollOffset == 0
            if (available.y > 0f && atTop && canTrigger()) {
                pullAccum += available.y
                if (pullAccum >= pullThresholdPx) {
                    pullAccum = 0f
                    onTriggerPrev()
                }
            } else if (consumed.y < 0f || available.y < 0f || !atTop) {
                pullAccum = 0f
            }
            return Offset.Zero
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            pullAccum = 0f
            val atTop = listState.firstVisibleItemIndex == 0 &&
                listState.firstVisibleItemScrollOffset == 0
            if (available.y >= flingVelocityThresholdPx && atTop && canTrigger()) {
                onTriggerPrev()
            }
            return Velocity.Zero
        }
    }
}

/**
 * 拼入上一章到流头后，分两步安全锚定并平滑露出上一章末尾（方案 A，零闪跳）：
 * 1. 新列表一测出总数，立即用非挂起的 [LazyListState.requestScrollToItem] 锚定当前章原位
 *    （不等松手、不受触摸拖拽锁影响，彻底杜绝按住拖动期间画面闪跳到上一章第 1 行）；
 * 2. 等当前手势/惯性结束，若用户未自行滑入上一章，再平滑向上滚出 [revealPx] 露出上一章末尾。
 */
internal suspend fun settlePrependedChapterAndReveal(
    listState: LazyListState,
    plan: ReaderStreamLogic.PrependPlan,
    revealPx: Float,
    onAnchorSettled: (Int) -> Unit,
) {
    // 1. 仅等待新列表完成测量，立即锚定原视野位置，绝不等用户松手
    withTimeoutOrNull(800L) {
        snapshotFlow { listState.layoutInfo.totalItemsCount }
            .first { it >= plan.expectedTotalItems }
    }
    listState.requestScrollToItem(plan.anchorIndex, plan.anchorOffset)
    onAnchorSettled(plan.anchorIndex)

    if (revealPx > 0f) {
        // 2. 等待手势/惯性结束再播放揭示动画，避免多帧 animateScrollBy 被 UserInput 锁取消
        withTimeoutOrNull(800L) {
            snapshotFlow { listState.isScrollInProgress }.first { !it }
        }
        if (listState.firstVisibleItemIndex >= plan.anchorIndex) {
            runCatching { listState.animateScrollBy(-revealPx) }
        }
        onAnchorSettled(listState.firstVisibleItemIndex)
    }
}
