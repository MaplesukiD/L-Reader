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
import androidx.compose.runtime.Immutable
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


/**
 * 一页中的一个片段：从（起句, 起字符）到（止句, 止字符）。
 * 片段可以跨句——放不下一整段时按行切断，断点落在句子中间，
 * 这样每页都是满的（用户反馈的"页下一大块空白"就是逐句测量的错）。
 */
@Immutable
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
@Immutable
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
@Immutable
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
internal fun spansOfAbs(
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
