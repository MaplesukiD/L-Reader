package com.github.maplesukid.lreader.hearbook

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.magnifier
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
 * 正文中的一个位置：**第几段 + 段内第几个字**。
 *
 * 为什么不存「第几句」：句子是分句解析器的产物，规则一改索引全部失效；
 * 而段是排版单位、字符偏移是本质位置，两者都稳定。
 * 选区（划线）用这一对定位，持久化也存它。
 */
data class TextPos(val paragraph: Int, val char: Int) : Comparable<TextPos> {
    override fun compareTo(other: TextPos): Int =
        if (paragraph != other.paragraph) paragraph - other.paragraph else char - other.char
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

/** 位置 → 段落下标；越界返回 -1 */
internal fun paragraphIndexOf(paras: List<IntRange>, pos: TextPos): Int =
    if (pos.paragraph in paras.indices) pos.paragraph else -1

/** 一段的字符总长 */
internal fun paragraphLength(paragraph: IntRange, sentences: List<String>): Int =
    paragraph.sumOf { sentences.getOrNull(it)?.length ?: 0 }


/**
 * 起点到终点所覆盖的（段落下标, 段内字符区间）列表。
 *
 * **选区高亮和划线渲染都用这一个函数**——成熟阅读器里这两者必须是同一份数据，
 * 分两条路径算就必然漂移（之前就是这么出的 bug）。
 *
 * 注意：区间右端必须是段内真实长度，不能用 Int.MAX_VALUE 占位——
 * 下游要算排他右端，Int.MAX_VALUE 会溢出成负数，把整段都吞掉。
 */
internal fun posRangesInParas(
    start: TextPos,
    end: TextPos,
    paras: List<IntRange>,
    sentences: List<String>,
): List<Pair<Int, IntRange>> {
    val (lo, hi) = if (start <= end) start to end else end to start
    val ps = lo.paragraph
    val pe = hi.paragraph
    if (ps !in paras.indices || pe !in paras.indices) return emptyList()
    val out = mutableListOf<Pair<Int, IntRange>>()
    if (ps == pe) {
        out.add(ps to (minOf(lo.char, hi.char)..maxOf(lo.char, hi.char)))
    } else {
        out.add(ps to (lo.char..paragraphLength(paras[ps], sentences)))
        for (pi in (ps + 1) until pe) {
            out.add(pi to (0..paragraphLength(paras[pi], sentences)))
        }
        out.add(pe to (0..hi.char))
    }
    return out
}

/**
 * 划线的色环：第一条橙色；与已有划线有重叠的第二条整条换下一个色，第三条再换……
 * 同时垂直位置逐条下移，重叠的几条线错开可见（用户要的效果）。
 */
internal val ANNOT_PALETTE = listOf(0xFFFF8A3D, 0xFF3D8BFF, 0xFF34B368, 0xFF9B59D0, 0xFFE5534B)

/** 两条划线是否有重叠（同章且区间相交） */
internal fun intersects(a: HearAnnotation, b: HearAnnotation): Boolean =
    a.chapter == b.chapter && a.start <= b.end && b.start <= a.end

/**
 * 这条划线与多少条**其他**划线重叠——决定它的颜色和垂直偏移。
 * 整条线一个值（不是按段），所以“后来那条整条都变色”。
 */
internal fun overlapDepth(an: HearAnnotation, all: List<HearAnnotation>): Int {
    if (all.size <= 1) return 0
    var n = 0
    for (other in all) {
        if (other === an) continue
        if (intersects(an, other)) n++
    }
    return n
}

/**
 * 区间的排他右端。**不要直接写 `r.last + 1`**——右端若是 Int.MAX_VALUE
 * （历史上用它表示“到段尾”），加 1 会溢出成负数，导致整段被静默跳过。
 */
internal fun IntRange.exclusiveEnd(): Int = if (last == Int.MAX_VALUE) last else last + 1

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
    TextPos(pi, v.startAbs + absInBlock)
}.getOrNull()

/**
 * 选区端点 → root 坐标（该段当前不可见则返回 null，不画手柄）。
 *
 * 全部几何计算都做了 clamp + try/catch：宁可画不到手柄，也绝不让阅读页崩
 * （之前用 getBoundingBox，offset 落在文本流末尾时越界 → 长按闪退）。
 */
/**
 * 选区端点 → root 坐标（该段当前不可见则返回 null，不画手柄）。
 *
 * 全部几何计算包在一层 runCatching 里：宁可画不到手柄，也绝不让阅读页崩
 * （之前用 getBoundingBox，offset 落在文本流末尾时越界 → 长按闪退）。
 */
internal fun anchorOf(
    pos: TextPos,
    layouts: Map<Int, BlockLayout>,
    paras: List<IntRange>,
    sentences: List<String>,
): Offset? = runCatching {
    val pi = pos.paragraph
    if (pi !in paras.indices) return@runCatching null
    val abs = pos.char
    // 同段可能被切到两页（两个块），取真正包含这个偏移的那个
    val v = layouts.entries.firstOrNull { (p, b) ->
        p == pi && abs >= b.startAbs && abs <= b.startAbs + b.length
    }?.value ?: layouts[pi] ?: return@runCatching null
    val local = v.layout.getCursorRect((abs - v.startAbs).coerceIn(0, v.length))
    v.root + Offset(local.left, local.top)
}.getOrNull()

/**
 * 画波浪线（划线）。[segments] 每项是（起, 止, 重叠层数）：
 * 层数决定颜色（色环）和垂直位置——与别的线重叠的那条**整条换色、整条下移**几像素，
 * 几条线叠在一起也看得清。逐行求交，行内用二次贝塞尔拼出连续波浪。
 * 几何计算全部 runCatching 包裹：画不到顶多少一笔线，不能让阅读页崩。
 */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawWavyUnderlines(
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
            val color = androidx.compose.ui.graphics.Color(
                ANNOT_PALETTE[depth.coerceIn(0, ANNOT_PALETTE.size - 1)]
            )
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
 * 交互（对齐 Kindle / iBooks / 微信读书）：
 *  - 按住手柄拖动 = 连续调整选区两端（字符级）——调整范围只能靠拖手柄
 *  - 点其他地方（正文或空白）= 取消选区；不做“点哪跳到哪”
 *  - 调整完松手选区保持，操作栏还在，可以直接点划线
 * 因为它在最上层且消费事件，选中状态下不会误触发翻页/呼出抽屉。
 */
@OptIn(ExperimentalFoundationApi::class)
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
    onDismiss: () -> Unit,
) {
    val density = LocalDensity.current
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val touchRadius = with(density) { 30.dp.toPx() }
    val startAnchor = anchorOf(selStart, layouts, paras, sentences)
    val endAnchor = anchorOf(selEnd, layouts, paras, sentences)
    // 手势协程 key 是 Unit，必须通过 updatedState 读最新手柄位置，否则拖一次后命中判定失效
    val startAnchorNow = androidx.compose.runtime.rememberUpdatedState(startAnchor)
    val endAnchorNow = androidx.compose.runtime.rememberUpdatedState(endAnchor)
    // 放大镜跟随手指：只在拖手柄时出现，API 28 以下直接不挂（minSdk 26）
    val spyglass = remember { mutableStateOf<Offset?>(null) }
    val spyglassModifier =
        if (spyglass.value != null && android.os.Build.VERSION.SDK_INT >= 28) {
            Modifier.magnifier(
                sourceCenter = { spyglass.value ?: Offset.Zero },
                zoom = 1.5f,
            )
        } else Modifier

    Canvas(
        modifier
            .fillMaxSize()
            .then(spyglassModifier)
            // key 固定为 Unit：拖动过程中选区一直在变，
            // 若把 selStart/selEnd 放进 key，手势会被反复取消重启
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    // 按下时判断抓的是哪个手柄（用按下那一刻的选区）
                    var which = -1
                    val sAnchor = startAnchorNow.value
                    val eAnchor = endAnchorNow.value
                    if (sAnchor != null &&
                        (down.position - sAnchor).getDistance() < touchRadius
                    ) which = 0
                    else if (eAnchor != null &&
                        (down.position - eAnchor).getDistance() < touchRadius
                    ) which = 1
                    if (which >= 0) {
                        haptic.performHapticFeedback(
                            androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove
                        )
                        spyglass.value = down.position
                    }

                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        ch.consume()
                        if (!ch.pressed) break
                        if (which >= 0) {
                            spyglass.value = ch.position
                            hitTestText(ch.position, layouts, paras, sentences)?.let {
                                onDragHandle(which == 0, it)
                            }
                        }
                    }
                    spyglass.value = null
                    // 没抓手柄 = 取消选区。调整范围只能拖手柄，点击不移动手柄
                    if (which < 0) onDismiss()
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
