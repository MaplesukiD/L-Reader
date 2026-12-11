package com.github.maplesukid.lreader.hearbook.data

/**
 * 章节三态分类 + 自编号 + 标题清洗（纯函数现算，不改库、不迁移缓存）。
 *
 * 规则：
 * 1) 每章只属于 FRONT / BODY / BACK 之一：
 *    - 终章永远是 BODY；
 *    - 命中后置词（番外/后记/尾声/感言/完本感言/新书预告/请假条）→ BACK（全书任意位置）；
 *    - 第一章正文出现之前命中前置词（简介/内容简介/作品简介/书名/作者/文案/序言/序/前言/引子/引言/导语/楔子/楔/序章/序幕）→ FRONT；
 *    - 其余全部 → BODY（正文开始后出现的前置词也按 BODY 处理）；
 *    - 若整本书没有一个 BODY，全部回退为 BODY。
 * 2) 章号只按 BODY 顺序从 1 自编号；BACK 同标签单独从 1 编号；FRONT 同词多个才加序号。
 * 3) cleanTitle：去空白压空格 → 剥外层成对括号 → 剥开头编号前缀 → 超 24 字截断加 …。
 * 4) 目录仅三种句式：
 *    - BODY  -> 第{bodyNo}章 {cleanTitle}（cleanTitle 为空时只显示 第{bodyNo}章）
 *    - FRONT -> 固定词：简介 / 序言 / 楔子
 *    - BACK  -> 固定词：番外一 / 番外二 / 后记 / 尾声 / 感言 / 新书预告 / 请假条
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

        /** 按书缓存目录分类结果（跨页面共享，避免 MainPager/目录/阅读页重复 O(n) 正则扫描） */
        fun forBook(book: BookMeta): ChapterCatalog {
            val chapters = book.chapters
            if (chapters.isEmpty()) return ChapterCatalog(emptyList(), 0)
            val key = "${book.id}|${chapters.size}|${book.script}|${chapters.first().title}|${chapters.last().title}"
            synchronized(cacheLock) {
                bookCache[key]?.let { return it }
            }
            val titles = if (book.script == ScriptConverter.ORIG) {
                chapters.map { it.title }
            } else {
                chapters.map { ScriptConverter.convert(it.title, book.script) }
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

        private val RE_MULTI_SPACE = Regex("""\s+""")

        // 显式正文章号前缀：用于区分 "第一章 序幕"（BODY）与 "序幕"（FRONT）
        private val RE_EXPLICIT_BODY_PREFIX = Regex(
            """^(?:第\s*[0-9一二三四五六七八九十百千万零〇两]+\s*[章回节卷集部篇]|(?:Chapter|Ch\.?)\s*\d+|No\.?\s*\d+)""",
            RegexOption.IGNORE_CASE,
        )

        // 剥离开头编号前缀（按顺序匹配）
        private val LEADING_PREFIX_REGEXES = listOf(
            Regex("""^第\s*[0-9一二三四五六七八九十百千万零〇两]+\s*[章回节卷集部篇](?:[\s:：、.．·—\-]+|$)"""),
            Regex("""^(?:Chapter|Ch\.?)\s*\d+(?:[\s:：、.．·—\-]+|$)""", RegexOption.IGNORE_CASE),
            Regex("""^No\.?\s*\d+(?:[\s:：、.．·—\-]+|$)""", RegexOption.IGNORE_CASE),
            Regex("""^\d{1,4}[\s:：、.．·—\-]+"""),
            Regex("""^[一二三四五六七八九十]{1,3}[、:：.．·—\-]+"""),
        )

        private val RE_LEADING_SEP = Regex("""^[\s:：、.．·—\-]+""")

        private data class KeywordRule(val pattern: Regex, val fixedLabel: String)

        private val RE_FINAL_CHAPTER = Regex("""^(?:终章|大结局)(?:[\s:：、.．·—\-]|$)""")

        private val BACK_RULES = listOf(
            KeywordRule(Regex("""^(?:番外)(?:[\s:：、.．·—\-0-9一二三四五六七八九十]|$)"""), "番外"),
            KeywordRule(Regex("""^(?:完本感言|作者感言|感言)(?:[\s:：、.．·—\-]|$)"""), "感言"),
            KeywordRule(Regex("""^(?:后记)(?:[\s:：、.．·—\-0-9一二三四五六七八九十]|$)"""), "后记"),
            KeywordRule(Regex("""^(?:尾声)(?:[\s:：、.．·—\-0-9一二三四五六七八九十]|$)"""), "尾声"),
            KeywordRule(Regex("""^(?:新书预告)(?:[\s:：、.．·—\-]|$)"""), "新书预告"),
            KeywordRule(Regex("""^(?:请假条)(?:[\s:：、.．·—\-]|$)"""), "请假条"),
        )

        private val FRONT_RULES = listOf(
            KeywordRule(Regex("""^(?:内容简介|作品简介|简介|书名|作者|文案)(?:[\s:：、.．·—\-]|$)"""), "简介"),
            KeywordRule(Regex("""^(?:序言|前言|引子|引言|导语|序)(?:[\s:：、.．·—\-0-9一二三四五六七八九十]|$)"""), "序言"),
            KeywordRule(Regex("""^(?:楔子|序章|序幕|楔)(?:[\s:：、.．·—\-0-9一二三四五六七八九十]|$)"""), "楔子"),
        )

        /** 第一步 + 第二步：去空白、压空格、剥外层成对括号 */
        private fun normalizeOuter(raw: String): String {
            var s = RE_MULTI_SPACE.replace(raw.trim(), " ").trim()
            while (s.length >= 2) {
                val first = s.first()
                val last = s.last()
                val matched = BRACKET_PAIRS.any { (l, r) -> l == first && r == last }
                if (!matched) break
                s = s.substring(1, s.length - 1).trim()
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
                    ChapterKind.FRONT -> frontTotals[r.fixedLabel] = (frontTotals[r.fixedLabel] ?: 0) + 1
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
                        val no = (frontCounters[r.fixedLabel] ?: 0) + 1
                        frontCounters[r.fixedLabel] = no
                        val total = frontTotals[r.fixedLabel] ?: 1
                        val disp = if (total > 1) "${r.fixedLabel}${toChineseNumeral(no)}" else r.fixedLabel
                        items += ChapterDisplayItem(
                            index = r.index,
                            kind = ChapterKind.FRONT,
                            bodyNo = 0,
                            auxNo = no,
                            cleanTitle = r.clean,
                            displayTitle = disp,
                        )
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
