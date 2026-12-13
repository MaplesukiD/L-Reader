package com.github.maplesukid.lreader.hearbook

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.github.maplesukid.lreader.hearbook.reader.PageSpan
import com.github.maplesukid.lreader.hearbook.reader.groupPageBlocks
import com.github.maplesukid.lreader.hearbook.reader.paginate
import com.github.maplesukid.lreader.hearbook.reader.paginateStyles
import com.github.maplesukid.lreader.hearbook.reader.spanText

/**
 * P1 分页自检：测量与渲染同源的不变量，用可运行的断言锁死。
 *
 * - 100 章随机正文 × 3 档字号（14/18/30）；
 * - 每章断言两件事：
 *   1. **0 漏行**：所有页的片段按顺序拼起来，必须和原文逐字相等（不多不少）；
 *   2. **0 溢出**：按渲染端的分组规则（同段合并一块、续块无缩进、每块一整份段距、
 *      首页标题单独一块）重新量一遍，每页总高必须 ≤ 页高。
 *
 * 第二个断言是独立复算——它不用 paginate 内部的 `used` 账本，
 * 而是模仿 `renderPageParagraphs` 把每页重新排一遍；
 * 两边都由同一套 `readerTextStyle` 驱动，只要样式/间距/标题预算有一处对不上，
 * 这里就会溢出。这是以后改排版的回归网。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PaginationSelfCheckTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var measurer: TextMeasurer
    private var densityDpi: Float = 1f

    private fun styles(fontSize: Int, lineHeight: Int) =
        paginateStyles(fontSize, lineHeight, FontFamily.Default)

    /** 确定性随机正文：一章 = 若干段，每段 = 若干句（含中英文标点、引号、长短句）。 */
    private fun makeChapter(seed: Int): Pair<List<String>, List<IntRange>> {
        val rnd = Random(seed.toLong())
        val pool = "的一是不了我有在人这中大来上个国和地到说时就出也子你道年得于着下之去好天如事成小多开当合用主方些子没动面起看只从还分无法本前开气正心文理今许光立题明同力量意头经长白年还分十动同各然走很三电子形闻路车站黄黑白花草树木山水火土日月星晨昏昼夜雨雪风云雷电春夏秋冬东南西北前后左右上下高低长短多少轻重大".toCharArray()
        val ends = charArrayOf('。', '。', '。', '，', '！', '？', '；', '…', '"', '”')
        val sentences = mutableListOf<String>()
        val paras = mutableListOf<IntRange>()
        val paraCount = 5 + rnd.nextInt(45)
        repeat(paraCount) {
            val sentCount = 1 + rnd.nextInt(9)
            val start = sentences.size
            repeat(sentCount) {
                val len = 3 + rnd.nextInt(45)
                val sb = StringBuilder()
                if (rnd.nextFloat() < 0.15f) sb.append('“')
                repeat(len) { sb.append(pool[rnd.nextInt(pool.size)]) }
                sb.append(ends[rnd.nextInt(ends.size)])
                sentences.add(sb.toString())
            }
            paras.add(start until sentences.size)
        }
        return sentences to paras
    }

    @Test
    fun hundredChaptersTimesThreeFontSizes_noMissingLines_noOverflow() {
        composeRule.setContent {
            measurer = rememberTextMeasurer()
            densityDpi = androidx.compose.ui.platform.LocalDensity.current.density
        }
        composeRule.waitForIdle()

        // 模拟 1080x1920 手机去掉边距后的内容区
        val widthPx = 1080f - 40f * densityDpi
        val heightPx = 1600f
        val paraGapDp = 18
        val gapPx = paraGapDp * densityDpi

        var totalPages = 0
        for (chapter in 0 until 100) {
            val (sentences, paras) = makeChapter(chapter)
            val fullText = paras.joinToString("") { r ->
                r.joinToString("") { sentences[it] }
            }
            for (fontSize in listOf(14, 18, 30)) {
                val lineHeight = fontSize + 13
                val title = "第${chapter + 1}章 测试标题"
                val st = styles(fontSize, lineHeight)
                val head = st.head
                val body = st.body
                val ts = st.title

                var pages: List<List<PageSpan>> = emptyList()
                composeRule.runOnIdle {
                    pages = paginate(
                        sentences = sentences,
                        paras = paras,
                        measurer = measurer,
                        styleHead = head,
                        styleBody = body,
                        widthPx = widthPx,
                        heightPx = heightPx,
                        blockGapPx = gapPx,
                        title = title,
                        titleStyle = ts,
                    )
                }
                totalPages += pages.size

                // 1) 0 漏行：按页拼回去必须和原文逐字相等
                val rebuilt = StringBuilder()
                for (page in pages) for (sp in page) {
                    rebuilt.append(spanText(sp, sentences))
                }
                assertEquals(
                    "第 $chapter 章/字号 $fontSize：分页丢了字或多了字",
                    fullText, rebuilt.toString(),
                )

                // 2) 0 溢出：用渲染端同一份分组规则重新量高度
                for ((pageIndex, page) in pages.withIndex()) {
                    var total = 0f
                    if (pageIndex == 0) {
                        total += measureH(title, ts, widthPx) + gapPx
                    }
                    for (block in groupPageBlocks(page, paras)) {
                        val text = block.spans.joinToString("") { spanText(it, sentences) }
                        total += measureH(
                            text,
                            if (block.isHead) head else body,
                            widthPx,
                        ) + gapPx
                    }
                    assertTrue(
                        "第 $chapter 章/字号 $fontSize/第 $pageIndex 页：内容总高 $total 超出页高 $heightPx",
                        total <= heightPx + 1f,
                    )
                }
            }
        }
        assertTrue("自检至少要排几百页才有意义，实际 $totalPages", totalPages > 300)
    }

    private fun measureH(text: String, style: TextStyle, widthPx: Float): Float {
        if (text.isEmpty()) return 0f
        return measurer.measure(
            text = AnnotatedString(text),
            style = style,
            constraints = Constraints(maxWidth = widthPx.toInt().coerceAtLeast(1)),
        ).size.height.toFloat()
    }
}
