package com.github.maplesukid.lreader.feature.reader.selection

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.github.maplesukid.lreader.core.text.RangeMath
import com.github.maplesukid.lreader.core.text.RangeMath.Pos

/** 一个已注册的可见文本块：root 坐标 + 布局 + 块首在所属段落内的字符偏移。 */
data class BlockLayout(
    val root: Offset,
    val layout: TextLayoutResult,
    val startAbs: Int,
) {
    val length: Int get() = layout.getLineEnd(layout.lineCount - 1)
}

/** 划线色环：重叠的线依次换色并下移，保证多条重叠仍可辨认。 */
val ANNOT_PALETTE = listOf(0xFFFF8A3D, 0xFF3D8BFF, 0xFF34B368, 0xFF9B59D0, 0xFFE5534B)

/** 区间排他右端：避免 Int.MAX_VALUE 溢出。 */
fun IntRange.exclusiveEnd(): Int = if (last == Int.MAX_VALUE) last else last + 1

/**
 * 输出一段文本，命中 [selection] / [annotations] 绝对区间的部分套样式；选区优先于划线。
 */
fun AnnotatedString.Builder.appendMarked(
    piece: String,
    absStart: Int,
    selection: List<IntRange>,
    annotations: List<IntRange>,
    selectionStyle: SpanStyle,
    annotationStyle: SpanStyle,
) {
    if (piece.isEmpty()) return
    val absEnd = absStart + piece.length
    val hits = mutableListOf<Triple<Int, Int, SpanStyle>>()
    selection.forEach { r ->
        val s = maxOf(r.first, absStart)
        val e = minOf(r.exclusiveEnd(), absEnd)
        if (e > s) hits.add(Triple(s, e, selectionStyle))
    }
    annotations.forEach { r ->
        val s = maxOf(r.first, absStart)
        val e = minOf(r.exclusiveEnd(), absEnd)
        if (e > s) hits.add(Triple(s, e, annotationStyle))
    }
    if (hits.isEmpty()) {
        append(piece)
        return
    }
    hits.sortBy { it.first }
    var cursor = absStart
    for ((s, e, style) in hits) {
        if (s > cursor) append(piece.substring(cursor - absStart, s - absStart))
        if (e > s) {
            withStyle(style) { append(piece.substring(s - absStart, e - absStart)) }
            cursor = maxOf(cursor, e)
        }
    }
    if (cursor < absEnd) append(piece.substring(cursor - absStart))
}

/** root 坐标 → 正文位置；没命中任何可见文本块返回 null。 */
fun hitTestText(
    point: Offset,
    layouts: Map<Int, BlockLayout>,
    paras: List<IntRange>,
    sentences: List<String>,
): Pos? = runCatching {
    var bestPi = -1
    var bestBlock: BlockLayout? = null
    var bestDist = Float.MAX_VALUE
    for ((pi, v) in layouts) {
        if (pi !in paras.indices) continue
        val top = v.root.y
        val bottom = v.root.y + v.layout.size.height
        val dist = when {
            point.y < top -> top - point.y
            point.y > bottom -> point.y - bottom
            else -> 0f
        }
        if (dist < bestDist) {
            bestDist = dist
            bestPi = pi
            bestBlock = v
            if (dist == 0f) break
        }
    }
    val v = bestBlock ?: return null
    val local = Offset(point.x - v.root.x, point.y - v.root.y)
    val absInBlock = v.layout.getOffsetForPosition(local).coerceIn(0, v.length)
    Pos(bestPi, v.startAbs + absInBlock)
}.getOrNull()

/** 手柄竖线与文字行在选区浮层本地坐标中的定位点。 */
data class HandleAnchor(val x: Float, val top: Float, val bottom: Float)

private fun findBlockLayout(
    pos: Pos,
    layouts: Map<Int, BlockLayout>,
    paras: List<IntRange>,
): BlockLayout? {
    val pi = pos.paragraph
    if (pi !in paras.indices) return null
    val abs = pos.char
    return layouts.entries.firstOrNull { (p, b) ->
        p == pi && abs >= b.startAbs && abs <= b.startAbs + b.length
    }?.value ?: layouts[pi]
}

/** 选区起点角标：贴合首个选中字左侧，水滴球在行顶上方。 */
fun startAnchorOf(
    pos: Pos,
    layouts: Map<Int, BlockLayout>,
    paras: List<IntRange>,
    layerRoot: Offset = Offset.Zero,
): HandleAnchor? = runCatching {
    val v = findBlockLayout(pos, layouts, paras) ?: return@runCatching null
    val off = (pos.char - v.startAbs).coerceIn(0, v.length)
    val rect = v.layout.getCursorRect(off)
    val origin = v.root - layerRoot
    HandleAnchor(origin.x + rect.left, origin.y + rect.top, origin.y + rect.bottom)
}.getOrNull()

/** 选区终点角标：用前一个已选字的包围盒右边界，避免句尾落在下一行行首。 */
fun endAnchorOf(
    pos: Pos,
    layouts: Map<Int, BlockLayout>,
    paras: List<IntRange>,
    layerRoot: Offset = Offset.Zero,
): HandleAnchor? = runCatching {
    val v = findBlockLayout(pos, layouts, paras) ?: return@runCatching null
    val off = (pos.char - v.startAbs).coerceIn(0, v.length)
    val origin = v.root - layerRoot
    if (off > 0) {
        val box = runCatching { v.layout.getBoundingBox(off - 1) }.getOrNull()
        if (box != null && box.width > 0.5f) {
            return@runCatching HandleAnchor(origin.x + box.right, origin.y + box.top, origin.y + box.bottom)
        }
    }
    val rect = v.layout.getCursorRect(off)
    HandleAnchor(origin.x + rect.left, origin.y + rect.top, origin.y + rect.bottom)
}.getOrNull()

/** 画波浪划线：深度决定颜色与垂直偏移，逐行求交后用二次贝塞尔拼接。 */
fun DrawScope.drawWavyUnderlines(
    layout: TextLayoutResult,
    segments: List<Triple<Int, Int, Int>>,
) {
    if (segments.isEmpty()) return
    runCatching {
        val amp = 1.6.dp.toPx()
        val wave = 5.dp.toPx()
        val stroke = 1.dp.toPx()
        val stepY = 2.2.dp.toPx()
        val length = layout.getLineEnd(layout.lineCount - 1)
        for ((from, to, depth) in segments) {
            val color = Color(ANNOT_PALETTE[depth.coerceIn(0, ANNOT_PALETTE.size - 1)])
            val dy = amp + depth * stepY
            for (line in 0 until layout.lineCount) {
                val lineStart = layout.getLineStart(line)
                val lineEnd = layout.getLineEnd(line)
                val s = maxOf(from, lineStart)
                val e = minOf(to, lineEnd)
                if (e <= s) continue
                val x1 = if (s <= lineStart) layout.getLineLeft(line)
                else layout.getCursorRect(s.coerceIn(0, length)).left
                val x2 = if (e >= lineEnd) layout.getLineRight(line)
                else layout.getCursorRect(e.coerceIn(0, length)).left
                val y = layout.getLineBottom(line) + dy
                val path = Path().apply {
                    moveTo(x1, y)
                    var x = x1
                    var up = true
                    while (x < x2) {
                        val nx = minOf(x + wave / 2f, x2)
                        quadraticTo(x + wave / 4f, if (up) y - amp else y + amp, nx, y)
                        x = nx
                        up = !up
                    }
                }
                drawPath(path = path, color = color, style = Stroke(width = stroke, cap = StrokeCap.Round))
            }
        }
    }
}

/**
 * 选区浮层：按住手柄拖动调整两端，点空白取消；只有抓到手柄才消费事件，
 * 因此选区激活时仍可正常翻页/滚动。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SelectionLayer(
    layouts: Map<Int, BlockLayout>,
    paras: List<IntRange>,
    sentences: List<String>,
    selStart: Pos,
    selEnd: Pos,
    handleColor: Color,
    modifier: Modifier = Modifier,
    onDragHandle: (isStart: Boolean, pos: Pos) -> Unit,
    onMagnifierCenter: (Offset) -> Unit = {},
    onDismiss: () -> Unit,
) {
    val density = LocalDensity.current
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val touchRadius = with(density) { 30.dp.toPx() }
    val knobR = with(density) { 7.5.dp.toPx() }
    val knobGap = with(density) { 2.dp.toPx() }
    var layerRoot by remember { mutableStateOf(Offset.Zero) }
    val layerRootNow = rememberUpdatedState(layerRoot)

    val startAnchor = startAnchorOf(selStart, layouts, paras, layerRoot)
    val endAnchor = endAnchorOf(selEnd, layouts, paras, layerRoot)
    val startKnob = startAnchor?.let { Offset(it.x - knobR * 0.35f, it.top - knobGap - knobR) }
    val endKnob = endAnchor?.let { Offset(it.x + knobR * 0.35f, it.bottom + knobGap + knobR) }
    val startAnchorNow = rememberUpdatedState(startAnchor)
    val endAnchorNow = rememberUpdatedState(endAnchor)
    val startKnobNow = rememberUpdatedState(startKnob)
    val endKnobNow = rememberUpdatedState(endKnob)
    val layoutsNow = rememberUpdatedState(layouts)
    val parasNow = rememberUpdatedState(paras)
    val sentencesNow = rememberUpdatedState(sentences)
    val onDragHandleNow = rememberUpdatedState(onDragHandle)
    val onMagnifierNow = rememberUpdatedState(onMagnifierCenter)
    val onDismissNow = rememberUpdatedState(onDismiss)

    Canvas(
        modifier
            .fillMaxSize()
            .onGloballyPositioned { coords -> layerRoot = coords.positionInRoot() }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var which = -1
                    val sKnob = startKnobNow.value
                    val eKnob = endKnobNow.value
                    val dStart = sKnob?.let { (down.position - it).getDistance() } ?: Float.MAX_VALUE
                    val dEnd = eKnob?.let { (down.position - it).getDistance() } ?: Float.MAX_VALUE
                    if (dStart < touchRadius && dStart <= dEnd) which = 0 else if (dEnd < touchRadius) which = 1
                    val startLineHalfH = startAnchorNow.value?.let { (it.bottom - it.top) * 0.5f } ?: 0f
                    val endLineHalfH = endAnchorNow.value?.let { (it.bottom - it.top) * 0.5f } ?: 0f
                    if (which < 0) {
                        var moved = false
                        val slop = viewConfiguration.touchSlop
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) {
                                if (!moved) {
                                    ch.consume()
                                    onDismissNow.value()
                                }
                                break
                            }
                            if ((ch.position - down.position).getDistance() > slop) moved = true
                        }
                        return@awaitEachGesture
                    }
                    down.consume()
                    haptic.performHapticFeedback(
                        androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove,
                    )
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        ch.consume()
                        if (!ch.pressed) {
                            onMagnifierNow.value(Offset.Unspecified)
                            break
                        }
                        val textLocal = if (which == 0) {
                            ch.position + Offset(knobR * 0.35f, knobGap + knobR + startLineHalfH)
                        } else {
                            ch.position - Offset(knobR * 0.35f, knobGap + knobR + endLineHalfH)
                        }
                        onMagnifierNow.value(textLocal)
                        val textRoot = textLocal + layerRootNow.value
                        hitTestText(textRoot, layoutsNow.value, parasNow.value, sentencesNow.value)?.let {
                            onDragHandleNow.value(which == 0, it)
                        }
                    }
                }
            },
    ) {
        val barStroke = 2.dp.toPx()
        startAnchor?.let { a ->
            drawLine(
                color = handleColor,
                start = Offset(a.x, a.top - knobGap),
                end = Offset(a.x, a.bottom),
                strokeWidth = barStroke,
                cap = StrokeCap.Round,
            )
            drawCircle(color = handleColor, radius = knobR, center = Offset(a.x - knobR * 0.35f, a.top - knobGap - knobR))
        }
        endAnchor?.let { a ->
            drawLine(
                color = handleColor,
                start = Offset(a.x, a.top),
                end = Offset(a.x, a.bottom + knobGap),
                strokeWidth = barStroke,
                cap = StrokeCap.Round,
            )
            drawCircle(color = handleColor, radius = knobR, center = Offset(a.x + knobR * 0.35f, a.bottom + knobGap + knobR))
        }
    }
}

/** 选区操作条：划线 / 复制 / 书签 / 全选 / 分享 / 朗读 / 取消。 */
@Composable
fun SelectionActionBar(
    charCount: Int,
    modifier: Modifier = Modifier,
    showPlay: Boolean = false,
    onUnderline: () -> Unit,
    onCopy: () -> Unit,
    onBookmark: () -> Unit,
    onSelectAll: () -> Unit = {},
    onShare: () -> Unit = {},
    onPlayFrom: () -> Unit = {},
    onCancel: () -> Unit,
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
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                SelAction("划线", onUnderline, Modifier.weight(1f))
                SelAction("复制", onCopy, Modifier.weight(1f))
                SelAction("书签", onBookmark, Modifier.weight(1f))
                SelAction("全选", onSelectAll, Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                SelAction("分享", onShare, Modifier.weight(1f))
                if (showPlay) SelAction("从此句朗读", onPlayFrom, Modifier.weight(1.25f))
                SelAction("取消", onCancel, Modifier.weight(1f))
            }
        }
    }
}

@Composable
fun SelAction(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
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

/** 选区覆盖的字符数（供操作条展示）。 */
fun selectedCharCount(
    start: Pos,
    end: Pos,
    paras: List<IntRange>,
    sentences: List<String>,
): Int = RangeMath.posRangesInParas(start, end, paras, sentences)
    .sumOf { (_, range) -> range.exclusiveEnd() - range.first }
