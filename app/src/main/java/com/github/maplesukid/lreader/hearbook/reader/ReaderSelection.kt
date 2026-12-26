package com.github.maplesukid.lreader.hearbook.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.magnifier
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
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.github.maplesukid.lreader.core.data.HearAnnotation
import com.github.maplesukid.lreader.core.data.TextPos
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/** 跨章选区位置：支持滚动模式在连续章节流中跨屏、跨章拖拽选字 */
internal data class StreamTextPos(
    val chapter: Int,
    val paragraph: Int,
    val char: Int,
) : Comparable<StreamTextPos> {
    override fun compareTo(other: StreamTextPos): Int = when {
        chapter != other.chapter -> chapter - other.chapter
        paragraph != other.paragraph -> paragraph - other.paragraph
        else -> char - other.char
    }

    fun toTextPos(): TextPos = TextPos(paragraph, char)
}

/** 跨章选区映射到各章各段字符区间，供滚动流正文高亮与跨章划线复用 */
internal fun streamSelectionRanges(
    start: StreamTextPos,
    end: StreamTextPos,
    stream: List<StreamChapter>,
): Map<Int, Map<Int, List<IntRange>>> {
    val (lo, hi) = if (start <= end) start to end else end to start
    val out = LinkedHashMap<Int, Map<Int, List<IntRange>>>()
    for (sc in stream) {
        val ch = sc.chapter
        if (ch < lo.chapter || ch > hi.chapter) continue
        val lastPi = sc.paras.lastIndex
        if (lastPi < 0) continue
        val lastLen = paragraphLength(sc.paras[lastPi], sc.sentences)
        val chStart = if (ch == lo.chapter) lo.toTextPos() else TextPos(0, 0)
        val chEnd = if (ch == hi.chapter) hi.toTextPos() else TextPos(lastPi, lastLen)
        val grouped = posRangesInParas(chStart, chEnd, sc.paras, sc.sentences)
            .groupBy({ it.first }, { it.second })
        if (grouped.isNotEmpty()) out[ch] = grouped
    }
    return out
}

/** 提取滚动流选区正文（单章与跨章共用；段间保留换行，跨章自动附带下一章标题） */
internal fun extractStreamSelectionText(
    start: StreamTextPos,
    end: StreamTextPos,
    stream: List<StreamChapter>,
    titleOf: (StreamChapter) -> String = { it.title },
): String {
    val (lo, hi) = if (start <= end) start to end else end to start
    val sb = StringBuilder()
    for (sc in stream) {
        val ch = sc.chapter
        if (ch < lo.chapter || ch > hi.chapter) continue
        val lastPi = sc.paras.lastIndex
        if (lastPi < 0) continue
        if (sb.isNotEmpty()) {
            if (!sb.endsWith('\n')) sb.append('\n')
            val t = titleOf(sc).trim()
            if (t.isNotEmpty()) {
                sb.append(t).append('\n')
            }
        }
        val pStart = (if (ch == lo.chapter) lo.paragraph else 0).coerceIn(0, lastPi)
        val pEnd = (if (ch == hi.chapter) hi.paragraph else lastPi).coerceIn(0, lastPi)
        for (pi in pStart..pEnd) {
            val text = sc.paras.getOrNull(pi)
                ?.joinToString("") { sc.sentences.getOrNull(it) ?: "" }
                ?: continue
            val from = if (ch == lo.chapter && pi == lo.paragraph) lo.char.coerceIn(0, text.length) else 0
            val to = if (ch == hi.chapter && pi == hi.paragraph) hi.char.coerceIn(0, text.length) else text.length
            if (to > from) {
                if (sb.isNotEmpty() && !sb.endsWith('\n')) sb.append('\n')
                sb.append(text, from, to)
            }
        }
    }
    return sb.toString()
}

/**
 * 拖动手柄接近视口上/下边缘热区时的单帧自动滚动像素增量（负=向上滚，正=向下滚）：
 * 在热区边界缓起步，越贴近边缘越平滑加速，避免一碰边就猛窜。
 */
internal fun computeEdgeAutoScrollDelta(
    fingerY: Float,
    viewportTop: Float,
    viewportBottom: Float,
    edgeZonePx: Float,
    maxStepPx: Float,
): Float {
    if (viewportBottom <= viewportTop || edgeZonePx <= 0f || maxStepPx <= 0f) return 0f
    val topBoundary = viewportTop + edgeZonePx
    val bottomBoundary = viewportBottom - edgeZonePx
    return when {
        fingerY < topBoundary -> {
            val ratio = ((topBoundary - fingerY) / edgeZonePx).coerceIn(0f, 1.5f)
            -(maxStepPx * (0.18f + 0.82f * ratio))
        }
        fingerY > bottomBoundary -> {
            val ratio = ((fingerY - bottomBoundary) / edgeZonePx).coerceIn(0f, 1.5f)
            maxStepPx * (0.18f + 0.82f * ratio)
        }
        else -> 0f
    }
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
 * 根据段内（paraIdx, absChar）定位其所属句子并生成默认选区 `[lo, hi)`。
 * 长按直接选中整句（首尾相异），避免起止角标叠在一起且选区为 0 字。
 */
internal fun sentenceSelectionAt(
    paraIdx: Int,
    absChar: Int,
    paras: List<IntRange>,
    sentences: List<String>,
): Pair<TextPos, TextPos> {
    val range = paras.getOrNull(paraIdx) ?: return TextPos(paraIdx, absChar) to TextPos(paraIdx, absChar + 1)
    var acc = 0
    var sFrom = 0
    var sTo = 0
    for (si in range) {
        val len = sentences.getOrNull(si)?.length ?: 0
        val end = acc + len
        if (absChar < end || si == range.last) {
            sFrom = acc
            sTo = end
            break
        }
        acc = end
    }
    if (sTo <= sFrom) {
        val paraLen = acc
        val from = absChar.coerceIn(0, (paraLen - 1).coerceAtLeast(0))
        val to = (from + 1).coerceAtMost(paraLen)
        return TextPos(paraIdx, from) to TextPos(paraIdx, to)
    }
    return TextPos(paraIdx, sFrom) to TextPos(paraIdx, sTo)
}

/**
 * 根据段内（paraIdx, absChar）换算对应的全局句子索引（听书模式长按直跳朗读用）。
 */
internal fun sentenceIndexAt(
    paraIdx: Int,
    absChar: Int,
    paras: List<IntRange>,
    sentences: List<String>,
): Int {
    val range = paras.getOrNull(paraIdx) ?: return 0
    var acc = 0
    for (si in range) {
        val len = sentences.getOrNull(si)?.length ?: 0
        if (absChar < acc + len) return si
        acc += len
    }
    return range.first
}

/**
 * 起点到终点 `[start, end)` 所覆盖的（段落下标, 段内字符闭区间）列表。
 *
 * **选区高亮和划线渲染都用这一个函数**（使用 `from until to` 即闭区间 `[from, to - 1]`，
 * 与 [exclusiveEnd] 配对后精确等于半开区间 `[from, to)`，与截取字符串 `substring(from, to)` 完全对齐）。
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
        val from = minOf(lo.char, hi.char).coerceAtLeast(0)
        val to = maxOf(lo.char, hi.char).coerceAtMost(paragraphLength(paras[ps], sentences))
        if (to > from) out.add(ps to (from until to))
    } else {
        val lenStart = paragraphLength(paras[ps], sentences)
        val startFrom = lo.char.coerceIn(0, lenStart)
        if (lenStart > startFrom) out.add(ps to (startFrom until lenStart))
        for (pi in (ps + 1) until pe) {
            val lenMid = paragraphLength(paras[pi], sentences)
            if (lenMid > 0) out.add(pi to (0 until lenMid))
        }
        val lenEnd = paragraphLength(paras[pe], sentences)
        val endTo = hi.char.coerceIn(0, lenEnd)
        if (endTo > 0) out.add(pe to (0 until endTo))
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
    // 优先精确命中 y 范围，落在段间距空白时吸附到垂直距离最近的段落（拖动不卡死）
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
    val pi = bestPi
    val local = Offset(point.x - v.root.x, point.y - v.root.y)
    val absInBlock = v.layout.getOffsetForPosition(local).coerceIn(0, v.length)
    TextPos(pi, v.startAbs + absInBlock)
}.getOrNull()

/** 滚动流全局命中测试：跨当前流内全部可见章寻找垂直最近的段落与精确字符偏移 */
internal fun hitTestStreamText(
    point: Offset,
    stream: List<StreamChapter>,
    layoutsByChapter: Map<Int, Map<Int, BlockLayout>>,
): StreamTextPos? = runCatching {
    var bestCh = -1
    var bestPi = -1
    var bestBlock: BlockLayout? = null
    var bestDist = Float.MAX_VALUE
    for (sc in stream) {
        val layouts = layoutsByChapter[sc.chapter] ?: continue
        for ((pi, v) in layouts) {
            if (pi !in sc.paras.indices) continue
            val top = v.root.y
            val bottom = v.root.y + v.layout.size.height
            val dist = when {
                point.y < top -> top - point.y
                point.y > bottom -> point.y - bottom
                else -> 0f
            }
            if (dist < bestDist) {
                bestDist = dist
                bestCh = sc.chapter
                bestPi = pi
                bestBlock = v
                if (dist == 0f) break
            }
        }
        if (bestDist == 0f) break
    }
    val v = bestBlock ?: return null
    val local = Offset(point.x - v.root.x, point.y - v.root.y)
    val absInBlock = v.layout.getOffsetForPosition(local).coerceIn(0, v.length)
    StreamTextPos(bestCh, bestPi, v.startAbs + absInBlock)
}.getOrNull()

/**
 * 选区端点 → root 坐标（该段当前不可见则返回 null，不画手柄）。
 *
 * 全部几何计算都做了 clamp + try/catch：宁可画不到手柄，也绝不让阅读页崩
 * （之前用 getBoundingBox，offset 落在文本流末尾时越界 → 长按闪退）。
 */
/** 手柄竖线与文字行在 SelectionLayer 本地坐标中的定位点 */
internal data class HandleAnchor(
    val x: Float,
    val top: Float,
    val bottom: Float,
)

private fun findBlockLayout(
    pos: TextPos,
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

/**
 * 选区上端（起点）角标定位：贴合首个选中字左侧边界，水滴球朝上在行顶上方。
 */
internal fun startAnchorOf(
    pos: TextPos,
    layouts: Map<Int, BlockLayout>,
    paras: List<IntRange>,
    layerRoot: Offset = Offset.Zero,
): HandleAnchor? = runCatching {
    val v = findBlockLayout(pos, layouts, paras) ?: return@runCatching null
    val off = (pos.char - v.startAbs).coerceIn(0, v.length)
    val rect = v.layout.getCursorRect(off)
    val origin = v.root - layerRoot
    HandleAnchor(
        x = origin.x + rect.left,
        top = origin.y + rect.top,
        bottom = origin.y + rect.bottom,
    )
}.getOrNull()

/**
 * 选区下端（终点）角标定位：用前一个已选字的实际包围盒右边界，
 * 避免选区恰好停在自动换行尾时被 getCursorRect 错画到下一行行首。
 */
internal fun endAnchorOf(
    pos: TextPos,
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
            return@runCatching HandleAnchor(
                x = origin.x + box.right,
                top = origin.y + box.top,
                bottom = origin.y + box.bottom,
            )
        }
    }
    val rect = v.layout.getCursorRect(off)
    HandleAnchor(
        x = origin.x + rect.left,
        top = origin.y + rect.top,
        bottom = origin.y + rect.bottom,
    )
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

internal fun startAnchorOfStream(
    pos: StreamTextPos,
    stream: List<StreamChapter>,
    layoutsByChapter: Map<Int, Map<Int, BlockLayout>>,
    layerRoot: Offset = Offset.Zero,
): HandleAnchor? {
    val sc = stream.firstOrNull { it.chapter == pos.chapter } ?: return null
    val layouts = layoutsByChapter[pos.chapter] ?: return null
    return startAnchorOf(pos.toTextPos(), layouts, sc.paras, layerRoot)
}

internal fun endAnchorOfStream(
    pos: StreamTextPos,
    stream: List<StreamChapter>,
    layoutsByChapter: Map<Int, Map<Int, BlockLayout>>,
    layerRoot: Offset = Offset.Zero,
): HandleAnchor? {
    val sc = stream.firstOrNull { it.chapter == pos.chapter } ?: return null
    val layouts = layoutsByChapter[pos.chapter] ?: return null
    return endAnchorOf(pos.toTextPos(), layouts, sc.paras, layerRoot)
}

/**
 * 选区浮层：有选区时盖在正文之上。
 *
 * 交互（对齐 Kindle / iBooks / 微信读书）：
 *  - 按住手柄拖动 = 连续调整选区两端（字符级），拖动到视口上/下边缘热区时平滑自动滚动并持续扩选；
 *  - 点其他地方（正文或空白）= 取消选区；不做“点哪跳到哪”；
 *  - 调整完松手选区保持，操作栏恢复显示；
 * 只有真正抓到手柄才消费事件：选区激活时仍然可以滚动/翻页（看完再拖手柄扩选），
 * 点空白取消时抬手事件会被吞掉，不会误触发正文点击。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SelectionLayer(
    startAnchorProvider: (layerRoot: Offset) -> HandleAnchor?,
    endAnchorProvider: (layerRoot: Offset) -> HandleAnchor?,
    handleColor: Color,
    modifier: Modifier = Modifier,
    viewportTopRoot: Float = 0f,
    viewportBottomRoot: Float = 0f,
    onAutoScrollStep: (suspend (deltaPx: Float) -> Float)? = null,
    onDragStart: (isStart: Boolean) -> Unit = {},
    onDragMove: (textRoot: Offset) -> Unit,
    onDragEnd: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    val density = LocalDensity.current
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val autoScrollScope = rememberCoroutineScope()
    val touchRadius = with(density) { 30.dp.toPx() }
    val knobR = with(density) { 7.5.dp.toPx() }
    val knobGap = with(density) { 2.dp.toPx() }
    val edgeZonePx = with(density) { 64.dp.toPx() }
    val maxStepPx = with(density) { 18.dp.toPx() }
    var layerRoot by remember { mutableStateOf(Offset.Zero) }
    var layerHeight by remember { mutableStateOf(0f) }
    val layerRootNow = rememberUpdatedState(layerRoot)
    val layerHeightNow = rememberUpdatedState(layerHeight)
    val viewportTopRootNow = rememberUpdatedState(viewportTopRoot)
    val viewportBottomRootNow = rememberUpdatedState(viewportBottomRoot)

    val startAnchor = startAnchorProvider(layerRoot)
    val endAnchor = endAnchorProvider(layerRoot)
    val startKnob = startAnchor?.let { Offset(it.x - knobR * 0.35f, it.top - knobGap - knobR) }
    val endKnob = endAnchor?.let { Offset(it.x + knobR * 0.35f, it.bottom + knobGap + knobR) }
    // 手势协程 key 是 Unit，必须通过 updatedState 读最新手柄位置与回调，否则拖一次后命中判定失效
    val startAnchorNow = rememberUpdatedState(startAnchor)
    val endAnchorNow = rememberUpdatedState(endAnchor)
    val startKnobNow = rememberUpdatedState(startKnob)
    val endKnobNow = rememberUpdatedState(endKnob)
    val onAutoScrollStepNow = rememberUpdatedState(onAutoScrollStep)
    val onDragStartNow = rememberUpdatedState(onDragStart)
    val onDragMoveNow = rememberUpdatedState(onDragMove)
    val onDragEndNow = rememberUpdatedState(onDragEnd)
    val onDismissNow = rememberUpdatedState(onDismiss)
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
            .onGloballyPositioned { coords ->
                layerRoot = coords.positionInRoot()
                layerHeight = coords.size.height.toFloat()
            }
            // key 固定为 Unit 且必须在 spyglassModifier 之前：
            // 否则按下瞬间动态拼接 Modifier.magnifier 会重建 pointerInput 节点导致拖拽中断
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // 按下时判断抓的是哪个手柄（用球心位置命中，手感最跟手）
                    var which = -1
                    val sKnob = startKnobNow.value
                    val eKnob = endKnobNow.value
                    val dStart = sKnob?.let { (down.position - it).getDistance() } ?: Float.MAX_VALUE
                    val dEnd = eKnob?.let { (down.position - it).getDistance() } ?: Float.MAX_VALUE
                    if (dStart < touchRadius && dStart <= dEnd) which = 0
                    else if (dEnd < touchRadius) which = 1
                    val startLineHalfH = startAnchorNow.value?.let { (it.bottom - it.top) * 0.5f } ?: 0f
                    val endLineHalfH = endAnchorNow.value?.let { (it.bottom - it.top) * 0.5f } ?: 0f
                    if (which < 0) {
                        // 没抓到角标：不吞事件，让下面的翻页/滚动正常工作（选区激活时也能滑）。
                        // 抬手基本没位移才算"点别处取消"，并吞掉这次抬手，避免同时触发正文点击。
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
                        androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove
                    )
                    fun toTextLocal(finger: Offset): Offset = if (which == 0) {
                        finger + Offset(knobR * 0.35f, knobGap + knobR + startLineHalfH)
                    } else {
                        finger - Offset(knobR * 0.35f, knobGap + knobR + endLineHalfH)
                    }
                    var curFingerLocal = down.position
                    var curTextLocal = toTextLocal(down.position)
                    spyglass.value = curTextLocal
                    onDragStartNow.value(which == 0)

                    val scrollStepFn = onAutoScrollStepNow.value
                    val autoScrollJob = if (scrollStepFn != null) {
                        autoScrollScope.launch {
                            while (true) {
                                delay(16L)
                                val lr = layerRootNow.value
                                val vpTop = if (viewportBottomRootNow.value > viewportTopRootNow.value) {
                                    viewportTopRootNow.value - lr.y
                                } else {
                                    0f
                                }
                                val vpBottom = if (viewportBottomRootNow.value > viewportTopRootNow.value) {
                                    viewportBottomRootNow.value - lr.y
                                } else {
                                    layerHeightNow.value
                                }
                                val delta = computeEdgeAutoScrollDelta(
                                    fingerY = curFingerLocal.y,
                                    viewportTop = vpTop,
                                    viewportBottom = vpBottom,
                                    edgeZonePx = edgeZonePx,
                                    maxStepPx = maxStepPx,
                                )
                                if (delta != 0f) {
                                    val scrolled = scrollStepFn(delta)
                                    if (abs(scrolled) > 0.1f) {
                                        onDragMoveNow.value(curTextLocal + layerRootNow.value)
                                    }
                                }
                            }
                        }
                    } else null

                    try {
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            ch.consume()
                            if (!ch.pressed) break
                            curFingerLocal = ch.position
                            // 将手指从角标圆球中心补偿回对应正文行中心，避免拖动时误选中上一行/下一行
                            curTextLocal = toTextLocal(ch.position)
                            spyglass.value = curTextLocal
                            onDragMoveNow.value(curTextLocal + layerRootNow.value)
                        }
                    } finally {
                        autoScrollJob?.cancel()
                        spyglass.value = null
                        onDragEndNow.value()
                    }
                }
            }
            .then(spyglassModifier)
    ) {
        val barStroke = 2.dp.toPx()
        // 上端角标（选区起点）：竖线贴字行左沿，水滴球朝上在行顶上方
        startAnchor?.let { a ->
            val knobCenter = Offset(a.x - knobR * 0.35f, a.top - knobGap - knobR)
            drawLine(
                color = handleColor,
                start = Offset(a.x, a.top - knobGap),
                end = Offset(a.x, a.bottom),
                strokeWidth = barStroke,
                cap = StrokeCap.Round,
            )
            drawCircle(color = handleColor, radius = knobR, center = knobCenter)
        }
        // 下端角标（选区终点）：竖线贴末字右沿，水滴球朝下在行底下方
        endAnchor?.let { a ->
            val knobCenter = Offset(a.x + knobR * 0.35f, a.bottom + knobGap + knobR)
            drawLine(
                color = handleColor,
                start = Offset(a.x, a.top),
                end = Offset(a.x, a.bottom + knobGap),
                strokeWidth = barStroke,
                cap = StrokeCap.Round,
            )
            drawCircle(color = handleColor, radius = knobR, center = knobCenter)
        }
    }
}

/** 选区操作条：阅读模式展示「划线/复制/书签」，听书模式增加「从此句朗读」；第二行「分享/全选/取消」 */
@Composable
internal fun SelectionActionBar(
    charCount: Int,
    hearMode: Boolean,
    modifier: Modifier = Modifier,
    onUnderline: () -> Unit,
    onBookmark: () -> Unit,
    onCopy: () -> Unit,
    onPlayFrom: () -> Unit,
    onCancel: () -> Unit = {},
    onShare: () -> Unit = {},
    onSelectAll: () -> Unit = {},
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
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                SelAction("划线", onUnderline, Modifier.weight(1f))
                SelAction("复制", onCopy, Modifier.weight(1f))
                SelAction("书签", onBookmark, Modifier.weight(1f))
                if (hearMode) {
                    SelAction("从此句朗读", onPlayFrom, Modifier.weight(1.25f))
                }
            }
            // 第二行：以前 onShare/onSelectAll/onCancel 传了但没渲染，等于三个动作是死的
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                SelAction("分享", onShare, Modifier.weight(1f))
                SelAction("全选", onSelectAll, Modifier.weight(1f))
                SelAction("取消", onCancel, Modifier.weight(1f))
            }
        }
    }
}

@Composable
internal fun SelAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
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
