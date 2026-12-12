package com.github.maplesukid.lreader.core.text

import com.github.maplesukid.lreader.core.model.book.BookSummary
import com.github.maplesukid.lreader.core.model.settings.Script

/**
 * 章节三态分类 + 自编号 + 标题清洗（纯函数现算，不改库、不迁移缓存）。
 *
 * 规则：
 * 1) 每章只属于 FRONT / BODY / BACK 之一：
 *    - 终章永远是 BODY；
 *    - 命中后置词（番外/后记/尾声/感言/新书预告/请假条）→ BACK（全书任意位置）；
 *    - 第一章正文出现之前命中前置词（简介/书名/作者/文案/序言/序/前言/引子/引言/导语/楔子/序章/序幕）→ FRONT；
 *    - 第一章正文之前的其他卷首杂项（版权声明/公告/作者的话/作品相关……）→ FRONT 但不并进固定词，
 *      标题原样显示，同样不占正文编号；
 *    - 其余全部 → BODY（正文开始后出现的前置词也按 BODY 处理）；
 *    - 若整本书没有一个 BODY，全部回退为 BODY。
 * 2) 章号只按 BODY 顺序从 1 自编号（不采信作者自己的"第X章"，作者跳号/补章一律重排）；
 *    BACK 同标签单独从 1 编号；FRONT 同词多个才加序号。
 * 3) cleanTitle：去空白压空格 → 拆开"【第一章】/《序章》"式的前导括号 → 剥外层成对括号
 *    → 剥开头编号前缀 → 超 24 字截断加 …。
 *    空白按 [SP] 处理（Java/Android 的 \s 不认全角空格 U+3000），否则中文标题里最常见的
 *    "第一章　标题" 会剥不掉编号、番外也认不出来。
 * 4) 目录仅三种句式：
 *    - BODY  -> 第{bodyNo}章 {cleanTitle}（cleanTitle 为空时只显示 第{bodyNo}章）
 *    - FRONT -> 固定词：简介 / 序言 / 楔子；杂项标题原样
 *    - BACK  -> 固定词：番外一 / 番外二 / 后记 / 尾声 / 感言 / 新书预告 / 请假条
 * 5) 分类词表同时收简繁（簡介/後記/尾聲/新書預告/請假條），繁体原书或切繁体显示都能认。
 */
enum class ChapterKind { FRONT, BODY, BACK }

data class ChapterDisplayItem(
    val index: Int,
    val kind: ChapterKind,
    /** 正文自编号（1-based）；非 BODY 为 0 */
    val bodyNo: Int,
    /** 同类附属编号（1-based）；BODY 为 0 */
    val auxNo: Int,
    val cleanTitle: String,
    val displayTitle: String,
)

class ChapterCatalog private constructor(
    val items: List<ChapterDisplayItem>,
    val bodyCount: Int,
) {
    private val bodyIndexMap: Map<Int, Int> = buildMap {
        for (item in items) {
            if (item.kind == ChapterKind.BODY && item.bodyNo > 0) {
                put(item.bodyNo, item.index)
            }
        }
    }

    fun itemAt(index: Int): ChapterDisplayItem? = items.getOrNull(index)

    fun displayTitle(index: Int): String =
        items.getOrNull(index)?.displayTitle ?: "第 ${index + 1} 章"

    /** "跳到第 N 章" 语义：第 N 个 BODY 章对应的存储下标 */
    fun indexForBodyNo(bodyNo: Int): Int? = bodyIndexMap[bodyNo]

    /** 正文进度（bodyNo / bodyCount）：FRONT 为 0，BACK 为 bodyCount */
    fun bodyProgress(index: Int): Pair<Int, Int> {
        val item = items.getOrNull(index) ?: return 0 to bodyCount
        return when (item.kind) {
            ChapterKind.FRONT -> 0 to bodyCount
            ChapterKind.BODY -> item.bodyNo to bodyCount
            ChapterKind.BACK -> bodyCount to bodyCount
        }
    }

    companion object {
        private const val MAX_TITLE_CHARS = 24
        private const val CACHE_MAX_ENTRIES = 8

        private val cacheLock = Any()
        private val bookCache = object : LinkedHashMap<String, ChapterCatalog>(CACHE_MAX_ENTRIES + 1, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ChapterCatalog>?): Boolean =
                size > CACHE_MAX_ENTRIES
        }

        /**
         * Build and cache a catalog from title strings. The caller supplies the
         * chapter titles because [BookSummary] intentionally does not embed the
         * chapter index.
         */
        fun forBook(book: BookSummary, chapterTitles: List<String>): ChapterCatalog {
            if (chapterTitles.isEmpty()) return ChapterCatalog(emptyList(), 0)
            val key = "${book.id.value}|${chapterTitles.size}|${book.script.wireValue}|" +
                "${chapterTitles.first()}|${chapterTitles.last()}"
            synchronized(cacheLock) {
                bookCache[key]?.let { return it }
            }
            val titles = if (book.script == Script.ORIGINAL) {
                chapterTitles
            } else {
                chapterTitles.map { ScriptConverter.convert(it, book.script) }
            }
            val built = build(titles)
            synchronized(cacheLock) {
                bookCache[key] = built
            }
            return built
        }

        private val BRACKET_PAIRS = listOf(
            '【' to '】',
            '《' to '》',
            '〈' to '〉',
            '「' to '」',
            '『' to '』',
            '[' to ']',
            '（' to '）',
            '(' to ')',
        )

        // Java/Android 的 \s 只认 ASCII 空白（Pattern 里走 ASCII_SPACE），
        // 中文标题里全角空格 U+3000、不换行空格 U+00A0 极常见，所以空白一律用这个显式集合。
        private const val SP = """\s\u3000\u00A0"""

        /** 章号之后允许出现的分隔符（一个或多个） */
        private val SEP_RUN = """[$SP:：、.．·—\-]+"""

        /** 同上，单个 */
        private val SEP_ONE = """[$SP:：、.．·—\-]"""

        private val RE_MULTI_SPACE = Regex("""[$SP]+""")

        // 显式正文章号前缀：用于区分 "第一章 序幕"（BODY）与 "序幕"（FRONT）
        private val RE_EXPLICIT_BODY_PREFIX = Regex(
            """^(?:第[$SP]*[0-9一二三四五六七八九十百千万零〇两]+[$SP]*[章回节卷集部篇]|(?:Chapter|Ch\.?)[$SP]*\d+|No\.?[$SP]*\d+)""",
            RegexOption.IGNORE_CASE,
        )

        // 剥离开头编号前缀（按顺序匹配）
        private val LEADING_PREFIX_REGEXES = listOf(
            Regex("""^第[$SP]*[0-9一二三四五六七八九十百千万零〇两]+[$SP]*[章回节卷集部篇](?:$SEP_RUN|$)"""),
            Regex("""^(?:Chapter|Ch\.?)[$SP]*\d+(?:$SEP_RUN|$)""", RegexOption.IGNORE_CASE),
            Regex("""^No\.?[$SP]*\d+(?:$SEP_RUN|$)""", RegexOption.IGNORE_CASE),
            Regex("""^\d{1,4}$SEP_RUN"""),
            Regex("""^[一二三四五六七八九十]{1,3}[、:：.．·—\-]+"""),
            // 章号后面不带分隔符的连写："第909章第九场" -> "第九场"（部/篇 容易吃进词里，这里不剥）
            Regex("""^第[$SP]*[0-9一二三四五六七八九十百千万零〇两]+[$SP]*[章回节卷集](?=[^0-9０-９])"""),
        )

        private val RE_LEADING_SEP = Regex("""^[$SP:：、.．·—\-]+""")

        private data class KeywordRule(val pattern: Regex, val fixedLabel: String)

        private val RE_FINAL_CHAPTER = Regex("""^(?:终章|終章|大结局|大結局)(?:$SEP_ONE|$)""")

        /** 后置词：命中即 BACK，全书任意位置生效 */
        private val BACK_RULES = listOf(
            KeywordRule(Regex("""^(?:番外)(?:[$SP:：、.．·—\-0-9一二三四五六七八九十]|$)"""), "番外"),
            KeywordRule(Regex("""^(?:完本感言|作者感言|上架感言|感言)(?:$SEP_ONE|$)"""), "感言"),
            KeywordRule(Regex("""^(?:后记|後記)(?:[$SP:：、.．·—\-0-9一二三四五六七八九十]|$)"""), "后记"),
            KeywordRule(Regex("""^(?:尾声|尾聲)(?:[$SP:：、.．·—\-0-9一二三四五六七八九十]|$)"""), "尾声"),
            KeywordRule(Regex("""^(?:新书预告|新書預告)(?:$SEP_ONE|$)"""), "新书预告"),
            KeywordRule(Regex("""^(?:请假条|請假條)(?:$SEP_ONE|$)"""), "请假条"),
        )

        /**
         * 前置词：只在第一章正文出现之前生效。
         * 固定词为空 = "杂项"：保留自己的标题，不并进简介/序言，也不占正文编号。
         */
        private val FRONT_RULES = listOf(
            KeywordRule(Regex("""^(?:内容简介|內容簡介|作品简介|作品簡介|简介|簡介|书名|書名|作者|文案)(?:$SEP_ONE|$)"""), "简介"),
            KeywordRule(Regex("""^(?:序言|前言|引子|引言|导语|導語|序)(?:[$SP:：、.．·—\-0-9一二三四五六七八九十]|$)"""), "序言"),
            KeywordRule(Regex("""^(?:楔子|序章|序幕|楔)(?:[$SP:：、.．·—\-0-9一二三四五六七八九十]|$)"""), "楔子"),
            KeywordRule(
                Regex(
                    """^(?:版权声明|版權聲明|免责声明|免責聲明|版权|版權|免责|免責|公告|通知|更新说明|更新說明|""" +
                        """作者的话|作者的話|关于本书|關於本書|作品相关|作品相關|内容提要|內容提要|导读|導讀)(?:$SEP_ONE|$)""",
                ),
                "",
            ),
        )

        /** 第一步 + 第二步：去空白、压空格、剥外层成对括号 */
        private fun normalizeOuter(raw: String): String {
            var s = RE_MULTI_SPACE.replace(raw.trim(), " ").trim()
            // 【第一章】风起 / 《序章》世界线：括号只包住章号或前置词时，先拆成 "第一章 风起"
            s = unwrapLeadingMarker(s)
            while (s.length >= 2) {
                val first = s.first()
                val last = s.last()
                val matched = BRACKET_PAIRS.any { (l, r) -> l == first && r == last }
                if (!matched) break
                s = s.substring(1, s.length - 1).trim()
            }
            return s
        }

        /** 开头括号里是不是"章号/序章/番外"这类标记（是才拆，避免把【正文】这种误伤） */
        private fun looksLikeMarker(s: String): Boolean {
            if (s.isEmpty()) return false
            if (RE_EXPLICIT_BODY_PREFIX.containsMatchIn(s)) return true
            if (RE_FINAL_CHAPTER.containsMatchIn(s)) return true
            if (BACK_RULES.any { it.pattern.containsMatchIn(s) }) return true
            return FRONT_RULES.any { it.pattern.containsMatchIn(s) }
        }

        /** 【第一章】风起青萍 -> 第一章 风起青萍；《序章》世界线 -> 序章 世界线 */
        private fun unwrapLeadingMarker(raw: String): String {
            var s = raw
            repeat(2) {
                val open = s.firstOrNull() ?: return s
                val close = BRACKET_PAIRS.firstOrNull { it.first == open }?.second ?: return s
                val end = s.indexOf(close)
                if (end <= 1) return s
                val inner = s.substring(1, end).trim()
                if (!looksLikeMarker(inner)) return s
                val rest = s.substring(end + 1).trim()
                s = if (rest.isEmpty()) inner else "$inner $rest"
            }
            return s
        }

        /** 规则 3：cleanTitle 四步 */
        fun cleanTitle(raw: String): String {
            var s = normalizeOuter(raw)
            if (s.isEmpty()) return ""
            for (re in LEADING_PREFIX_REGEXES) {
                val m = re.find(s)
                if (m != null) {
                    s = s.substring(m.range.last + 1)
                    s = RE_LEADING_SEP.replace(s, "").trim()
                    break
                }
            }
            if (s.isEmpty()) return ""
            return if (s.length > MAX_TITLE_CHARS) s.take(MAX_TITLE_CHARS) + "…" else s
        }

        private fun matchBackLabel(outer: String, stripped: String): String? {
            for (r in BACK_RULES) {
                if (r.pattern.containsMatchIn(outer)) return r.fixedLabel
            }
            if (stripped.isNotEmpty() && stripped != outer) {
                for (r in BACK_RULES) {
                    if (r.pattern.containsMatchIn(stripped)) return r.fixedLabel
                }
            }
            return null
        }

        private fun matchFrontLabel(outer: String): String? {
            if (RE_EXPLICIT_BODY_PREFIX.containsMatchIn(outer)) return null
            for (r in FRONT_RULES) {
                if (r.pattern.containsMatchIn(outer)) return r.fixedLabel
            }
            return null
        }

        private fun toChineseNumeral(n: Int): String {
            if (n <= 0) return n.toString()
            val digits = arrayOf("零", "一", "二", "三", "四", "五", "六", "七", "八", "九")
            if (n < 10) return digits[n]
            if (n < 100) {
                val tens = n / 10
                val ones = n % 10
                return buildString {
                    if (tens > 1) append(digits[tens])
                    append('十')
                    if (ones > 0) append(digits[ones])
                }
            }
            return n.toString()
        }

        fun build(titles: List<String>): ChapterCatalog {
            if (titles.isEmpty()) return ChapterCatalog(emptyList(), 0)

            data class RawClassified(
                val index: Int,
                val kind: ChapterKind,
                val fixedLabel: String,
                val clean: String,
            )

            var seenBody = false
            val rawList = ArrayList<RawClassified>(titles.size)

            for ((idx, raw) in titles.withIndex()) {
                val outer = normalizeOuter(raw)
                val clean = cleanTitle(raw)

                // 硬性兜底 1：终章永远是 BODY
                val isFinal = RE_FINAL_CHAPTER.containsMatchIn(outer) ||
                    (clean.isNotEmpty() && RE_FINAL_CHAPTER.containsMatchIn(clean))
                if (isFinal) {
                    seenBody = true
                    rawList += RawClassified(idx, ChapterKind.BODY, "", clean)
                    continue
                }

                // 1) 后置词：全书任意位置都算 BACK
                val backLabel = matchBackLabel(outer, clean)
                if (backLabel != null) {
                    rawList += RawClassified(idx, ChapterKind.BACK, backLabel, clean)
                    continue
                }

                // 2) 前置词：仅在第一章正文出现之前才算 FRONT
                if (!seenBody) {
                    val frontLabel = matchFrontLabel(outer)
                    if (frontLabel != null) {
                        rawList += RawClassified(idx, ChapterKind.FRONT, frontLabel, clean)
                        continue
                    }
                }

                // 3) 其余全部为 BODY
                seenBody = true
                rawList += RawClassified(idx, ChapterKind.BODY, "", clean)
            }

            // 硬性兜底 3：如果整本书一个 BODY 都没有，全部回退为 BODY
            val hasBody = rawList.any { it.kind == ChapterKind.BODY }
            val effective = if (hasBody) rawList else rawList.map { it.copy(kind = ChapterKind.BODY, fixedLabel = "") }

            val frontTotals = HashMap<String, Int>()
            val backTotals = HashMap<String, Int>()
            for (r in effective) {
                when (r.kind) {
                    ChapterKind.FRONT -> if (r.fixedLabel.isNotEmpty()) {
                        frontTotals[r.fixedLabel] = (frontTotals[r.fixedLabel] ?: 0) + 1
                    }
                    ChapterKind.BACK -> backTotals[r.fixedLabel] = (backTotals[r.fixedLabel] ?: 0) + 1
                    ChapterKind.BODY -> Unit
                }
            }

            var bodyCounter = 0
            val frontCounters = HashMap<String, Int>()
            val backCounters = HashMap<String, Int>()
            val items = ArrayList<ChapterDisplayItem>(effective.size)

            for (r in effective) {
                when (r.kind) {
                    ChapterKind.BODY -> {
                        bodyCounter++
                        val disp = if (r.clean.isEmpty()) "第${bodyCounter}章" else "第${bodyCounter}章 ${r.clean}"
                        items += ChapterDisplayItem(
                            index = r.index,
                            kind = ChapterKind.BODY,
                            bodyNo = bodyCounter,
                            auxNo = 0,
                            cleanTitle = r.clean,
                            displayTitle = disp,
                        )
                    }
                    ChapterKind.FRONT -> {
                        val label = r.fixedLabel
                        if (label.isEmpty()) {
                            // 杂项（版权声明/公告……）：显示自己的标题，不编号
                            items += ChapterDisplayItem(
                                index = r.index,
                                kind = ChapterKind.FRONT,
                                bodyNo = 0,
                                auxNo = 0,
                                cleanTitle = r.clean,
                                displayTitle = r.clean.ifEmpty { "开篇" },
                            )
                        } else {
                            val no = (frontCounters[label] ?: 0) + 1
                            frontCounters[label] = no
                            val total = frontTotals[label] ?: 1
                            val disp = if (total > 1) "$label${toChineseNumeral(no)}" else label
                            items += ChapterDisplayItem(
                                index = r.index,
                                kind = ChapterKind.FRONT,
                                bodyNo = 0,
                                auxNo = no,
                                cleanTitle = r.clean,
                                displayTitle = disp,
                            )
                        }
                    }
                    ChapterKind.BACK -> {
                        val no = (backCounters[r.fixedLabel] ?: 0) + 1
                        backCounters[r.fixedLabel] = no
                        val total = backTotals[r.fixedLabel] ?: 1
                        val disp = if (r.fixedLabel == "番外" || total > 1) {
                            "${r.fixedLabel}${toChineseNumeral(no)}"
                        } else {
                            r.fixedLabel
                        }
                        items += ChapterDisplayItem(
                            index = r.index,
                            kind = ChapterKind.BACK,
                            bodyNo = 0,
                            auxNo = no,
                            cleanTitle = r.clean,
                            displayTitle = disp,
                        )
                    }
                }
            }

            return ChapterCatalog(items = items, bodyCount = bodyCounter)
        }
    }
}
