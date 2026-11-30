package com.github.jing332.tts_server_android.hearbook

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

/**
 * 正文中的一个位置：第几句 + 句内第几个字。
 * 选区（划线）用字符级精度，和主流阅读器一致：手柄能停在句子中间。
 */
data class TextPos(val sentence: Int, val char: Int) : Comparable<TextPos> {
    override fun compareTo(other: TextPos): Int =
        if (sentence != other.sentence) sentence - other.sentence else char - other.char
}

/** 一个已注册的文本块：root 坐标 + 布局 + 块首在所属段落内的绝对字符偏移 */
data class BlockLayout(
    val root: Offset,
    val layout: TextLayoutResult,
    val startAbs: Int,
) {
    /** 块内字符数 */
    val length: Int get() = layout.getLineEnd(layout.lineCount - 1)
}

/** 位置 → 段落下标；不在任何段里返回 -1 */
internal fun paragraphOf(paras: List<IntRange>, pos: TextPos): Int =
    paras.indexOfFirst { pos.sentence in it }

/** (句, 句内字符) → 段内绝对字符偏移 */
internal fun textPosToAbs(paragraph: IntRange, sentences: List<String>, pos: TextPos): Int {
    var acc = 0
    for (si in paragraph) {
        val len = sentences.getOrNull(si)?.length ?: 0
        if (si == pos.sentence) return acc + pos.char.coerceIn(0, len)
        acc += len
    }
    return acc
}

/** 段内绝对字符偏移 → (句, 句内字符) */
internal fun absToTextPos(paragraph: IntRange, sentences: List<String>, abs: Int): TextPos {
    var acc = 0
    for (si in paragraph) {
        val len = sentences.getOrNull(si)?.length ?: 0
        if (abs <= acc + len) return TextPos(si, (abs - acc).coerceIn(0, len))
        acc += len
    }
    val last = paragraph.last
    return TextPos(last, sentences.getOrNull(last)?.length ?: 0)
}

/** 两个位置的近似距离：同句比字符，跨句视为很远（用于判断点谁近） */
internal fun posDistance(a: TextPos, b: TextPos): Int =
    if (a.sentence == b.sentence) kotlin.math.abs(a.char - b.char) else Int.MAX_VALUE / 2

/**
 * 选区覆盖的（段落下标, 段内绝对字符区间）列表。
 * 跨段选中时，中间段整段命中（用 0..MAX_VALUE 表示）。
 */
internal fun selectionParts(
    start: TextPos,
    end: TextPos,
    paras: List<IntRange>,
    sentences: List<String>,
): List<Pair<Int, IntRange>> {
    val (lo, hi) = if (start <= end) start to end else end to start
    val ps = paragraphOf(paras, lo)
    val pe = paragraphOf(paras, hi)
    if (ps < 0 || pe < 0) return emptyList()
    val a = textPosToAbs(paras[ps], sentences, lo)
    val b = textPosToAbs(paras[pe], sentences, hi)
    val out = mutableListOf<Pair<Int, IntRange>>()
    if (ps == pe) {
        out.add(ps to (minOf(a, b)..maxOf(a, b)))
    } else {
        out.add(ps to (a..Int.MAX_VALUE))
        for (pi in (ps + 1) until pe) out.add(pi to (0..Int.MAX_VALUE))
        out.add(pe to (0..b))
    }
    return out
}

/**
 * 输出一段文本，其中命中 [selection] / [annotations] 绝对区间的部分套上对应样式。
 * 选区优先于划线。片段会被区间边界切开，保证高亮精确到字。
 */
internal fun androidx.compose.ui.text.AnnotatedString.Builder.appendMarked(
    piece: String,
    absStart: Int,
    selection: List<IntRange>,
    annotations: List<IntRange>,
    selectionStyle: androidx.compose.ui.text.SpanStyle,
    annotationStyle: androidx.compose.ui.text.SpanStyle,
) {
    if (piece.isEmpty()) return
    val absEnd = absStart + piece.length
    val hits = mutableListOf<Triple<Int, Int, androidx.compose.ui.text.SpanStyle>>()
    selection.forEach { r ->
        val s = maxOf(r.first, absStart)
        val e = minOf(r.last + 1, absEnd)
        if (e > s) hits.add(Triple(s, e, selectionStyle))
    }
    annotations.forEach { r ->
        val s = maxOf(r.first, absStart)
        val e = minOf(r.last + 1, absEnd)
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

/** root 坐标 → 正文位置；没命中任何可见文本块返回 null */
internal fun hitTestText(
    point: Offset,
    layouts: Map<Int, BlockLayout>,
    paras: List<IntRange>,
    sentences: List<String>,
): TextPos? = runCatching {
    val entry = layouts.entries.firstOrNull { (pi, v) ->
        pi in paras.indices &&
                point.y >= v.root.y && point.y <= v.root.y + v.layout.size.height
    } ?: return null
    val (pi, v) = entry
    val local = Offset(point.x - v.root.x, point.y - v.root.y)
    val absInBlock = v.layout.getOffsetForPosition(local).coerceIn(0, v.length)
    absToTextPos(paras[pi], sentences, v.startAbs + absInBlock)
}.getOrNull()

/**
 * 选区端点 → root 坐标（该段当前不可见则返回 null，不画手柄）。
 *
 * 全部几何计算都做了 clamp + try/catch：宁可画不到手柄，也绝不让阅读页崩
 * （之前用 getBoundingBox，offset 落在文本流末尾时越界 → 长按闪退）。
 */
internal fun anchorOf(
    pos: TextPos,
    layouts: Map<Int, BlockLayout>,
    paras: List<IntRange>,
    sentences: List<String>,
): Offset? {
    val pi = paragraphOf(paras, pos)
    if (pi < 0) return null
    val abs = textPosToAbs(paras[pi], sentences, pos)
    // 同段可能被切到两页（两个块），取真正包含这个偏移的那个
    val v = runCatching {
        layouts.entries.firstOrNull { (p, b) ->
            p == pi && abs >= b.startAbs && abs <= b.startAbs + b.length
        }?.value ?: layouts[pi]
    }.getOrNull() ?: return null
    val local = runCatching {
        v.layout.getCursorRect((abs - v.startAbs).coerceIn(0, v.length))
    }.getOrNull() ?: return null
    return runCatching { v.root + Offset(local.left, local.top) }.getOrNull()
}

/**
 * 在 [layout] 的指定绝对字符区间下画红色波浪线（划线）。
 * 逐行求交，行内用二次贝塞尔拼出连续波浪。
 * 几何计算全部 runCatching 包裹：画不到顶多少一笔线，不能让阅读页崩。
 */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawWavyUnderlines(
    layout: TextLayoutResult,
    ranges: List<IntRange>,
    color: androidx.compose.ui.graphics.Color,
) {
    if (ranges.isEmpty()) return
    runCatching {
        val amp = 1.6.dp.toPx()
        val wave = 5.dp.toPx()
        val stroke = 1.dp.toPx()
        val length = layout.getLineEnd(layout.lineCount - 1)
        for (r in ranges) {
            for (line in 0 until layout.lineCount) {
                val lineStart = layout.getLineStart(line)
                val lineEnd = layout.getLineEnd(line)
                val s = maxOf(r.first, lineStart)
                val e = minOf(r.last + 1, lineEnd)
                if (e <= s) continue
                val x1 = if (s <= lineStart) layout.getLineLeft(line)
                else layout.getCursorRect(s.coerceIn(0, length)).left
                val x2 = if (e >= lineEnd) layout.getLineRight(line)
                else layout.getCursorRect(e.coerceIn(0, length)).left
                val y = layout.getLineBottom(line) + amp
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
                drawPath(
                    path = path,
                    color = color,
                    style = Stroke(
                        width = stroke,
                        cap = StrokeCap.Round,
                    ),
                )
            }
        }
    }
}

/**
 * 选区浮层：有选区时盖在正文之上，吞掉所有点击/拖动。
 *
 * - 按住手柄拖动 = 连续调整选区两端（字符级）
 * 点正文 = 把较近的一端挪到点中的位置
 * - 点空白 = 取消选区
 *
 * 因为它在最上层且消费事件，选中状态下不会误触发翻页/呼出抽屉。
 */
@Composable
internal fun SelectionLayer(
    layouts: Map<Int, BlockLayout>,
    paras: List<IntRange>,
    sentences: List<String>,
    selStart: TextPos,
    selEnd: TextPos,
    handleColor: Color,
    modifier: Modifier = Modifier,
    onDragHandle: (isStart: Boolean, pos: TextPos) -> Unit,
    onTapText: (pos: TextPos) -> Unit,
    onDismiss: () -> Unit,
) {
    val density = LocalDensity.current
    val touchRadius = with(density) { 30.dp.toPx() }
    val startAnchor = anchorOf(selStart, layouts, paras, sentences)
    val endAnchor = anchorOf(selEnd, layouts, paras, sentences)

    Canvas(
        modifier
            .fillMaxSize()
            // key 固定为 Unit：拖动过程中选区一直在变，
            // 若把 selStart/selEnd 放进 key，手势会被反复取消重启
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // 按下时判断抓的是哪个手柄（用按下那一刻的选区）
                    var which = -1
                    if (startAnchor != null &&
                        (down.position - startAnchor).getDistance() < touchRadius
                    ) which = 0
                    else if (endAnchor != null &&
                        (down.position - endAnchor).getDistance() < touchRadius
                    ) which = 1

                    var dragged = false
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) break
                        if (which >= 0) {
                            dragged = true
                            hitTestText(ch.position, layouts, paras, sentences)?.let {
                                onDragHandle(which == 0, it)
                            }
                        }
                    }
                    if (which < 0 && !dragged) {
                        // 纯点击：命中正文 → 移动近的手柄；空白 → 取消
                        val hit = hitTestText(down.position, layouts, paras, sentences)
                        if (hit != null) onTapText(hit) else onDismiss()
                    }
                }
            }
    ) {
        // 手柄：一个圆 + 一根往下的小竖线（主流阅读器的水滴形）
        fun handle(at: Offset) {
            val r = 9.dp.toPx()
            drawCircle(color = handleColor, radius = r, center = at)
            drawLine(
                color = handleColor,
                start = at,
                end = Offset(at.x, at.y + 26.dp.toPx()),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
        startAnchor?.let { handle(it) }
        endAnchor?.let { handle(it) }
    }
}
