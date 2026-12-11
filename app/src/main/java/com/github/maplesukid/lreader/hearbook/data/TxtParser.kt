package com.github.maplesukid.lreader.hearbook.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import com.github.maplesukid.lreader.hearbook.reader.paragraphIndexOf

/**
 * 二开新增：txt 自动分章 + 分句 + 分组（已用 hearbook-proto/parser_test.py 验证）
 * 分句细到"一点一句"保证点击精度；合成时把相邻短句拼成一组（约120字），一组一次调用。
 */
data class HearChapter(
    val index: Int,
    val title: String,
    val content: String,
    /** 卷名：splitChapters 从"第X卷/第X部"标题行解析；纯卷行只记卷，不开章 */
    val volume: String = "",
)

object TxtParser {
    /**
     * 解析规则版本号：修改分章/分句/分组逻辑时 +1，旧音频自动作废。
     * v5：移除多角色引号切片，全文走统一单音色流畅分组，不再被短对白切碎导致频繁卡顿。
     */
    const val PARSER_VERSION = 5

    /**
     * 分章规则集（导入预览里可切换，P3）。
     *
     * - STANDARD 默认，和之前完全一致；
     * - LENIENT 再认纯数字/裸数词标题（"12 夜谈"、"一、往事"），误判多了就在预览里删；
     * - MAJOR_ONLY 只要章/卷/集/部/篇（回/节误判多的书用这个）；
     * - NUMBERED 只要纯数字标题（"1 xxx"这种连"第"字都没有的书）。
     *
     * 不同规则集切出来的章节边界不一样，但规则只在导入那一刻用，
     * 同一本书不会中途换规则，所以不进音频签名、不需要加 DB 列。
     */
    enum class ChapterRules { STANDARD, LENIENT, MAJOR_ONLY, NUMBERED }

    /**
     * 章/卷/集/部/篇：后面直接接标题也认。
     * 回/节：必须是独立分隔（空格/标点/行尾），否则「第三节课」「第一回合」会被误判成章节。
     */
    private val sentencePattern = Regex("""[^。！？!?…\n]+[。！？!?…]*["”’'」』]?""")

    /**
     * 分章规则组（assets/toc_rules.json 里的一组，可被设置页选用）：
     * id 稳定、name 给人看、priority 越大越先试、patterns 按顺序匹配。
     * ignoreCase 与 patterns 等长（缺省全 false）。
     */
    @Serializable
    data class TocRuleGroup(
        val id: String,
        val name: String,
        val priority: Int = 0,
        val patterns: List<String>,
        val ignoreCase: List<Boolean> = emptyList(),
    ) {
        /** 编译后的正则：匹配逻辑只读它，不反复编译 */
        val regexes: List<Regex> by lazy {
            patterns.mapIndexed { i, p ->
                if (ignoreCase.getOrElse(i) { false }) Regex(p, RegexOption.IGNORE_CASE)
                else Regex(p)
            }
        }
    }

    @Serializable
    private data class TocLibrary(
        val version: Int = 1,
        val groups: List<TocRuleGroup> = emptyList(),
    )

    private val tocJson = Json { ignoreUnknownKeys = true }

    /** 解析规则库文件：坏了返回空，调用方回退内置 */
    fun parseTocGroups(json: String): List<TocRuleGroup> =
        runCatching {
            tocJson.decodeFromString<TocLibrary>(json).groups.sortedByDescending { it.priority }
        }.getOrDefault(emptyList())

    /** 内置规则组：与 assets/toc_rules.json 同源，asset 读不到时的退路 */
    val builtinTocGroups: List<TocRuleGroup> by lazy {
        listOf(
            TocRuleGroup(
                id = "web", name = "网络小说（推荐）", priority = 100,
                patterns = listOf(
                    """^[【《\[［\(（]*第[一二三四五六七八九十百千万零〇两0-9\s]{1,12}(?:[章卷]|集(?![合和])|部(?![分赛游门队长])|篇).*""",
                    """^[【《\[［\(（]*第[一二三四五六七八九十百千万零〇两0-9\s]{1,12}[回节](?:[\s：:、，,．.·—-].*|$)""",
                    """^[【《\[［\(（]*Chapter\s+\d+.*""",
                    """^[【《\[［\(（]*(?:序章|序言|序幕|楔子|引子|番外|终章|尾声|后记|前言|内容简介|作品简介|作品相关|内容提要|简介|序(?=[】》\]］\)）\s：:]|$)).*""",
                    """^[【《\[［\(（]*(Prologue|Epilogue).*""",
                    """^No\.\s*\d{1,4}[.\s、:：].{1,40}""",
                    """^\d{1,4}[.\s、:：].{1,40}""",
                    """^[一二三四五六七八九十]{1,3}[、\s].{1,40}""",
                ),
                ignoreCase = listOf(false, false, true, false, true, false, false, false),
            ),
            TocRuleGroup(
                id = "standard", name = "标准", priority = 80,
                patterns = listOf(
                    """^第[一二三四五六七八九十百千万零〇两0-9\s]{1,12}(?:[章卷]|集(?![合和])|部(?![分赛游门队长])|篇).*""",
                    """^第[一二三四五六七八九十百千万零〇两0-9\s]{1,12}[回节](?:[\s：:、，,．.·—-].*|$)""",
                    """^Chapter\s+\d+.*""",
                    """^(序章|楔子|引子|番外|终章|后记|前言).*""",
                ),
                ignoreCase = listOf(false, false, true, false),
            ),
            TocRuleGroup(
                id = "lenient", name = "宽松", priority = 60,
                patterns = listOf(
                    """^第[一二三四五六七八九十百千万零〇两0-9\s]{1,12}(?:[章卷]|集(?![合和])|部(?![分赛游门队长])|篇).*""",
                    """^第[一二三四五六七八九十百千万零〇两0-9\s]{1,12}[回节](?:[\s：:、，,．.·—-].*|$)""",
                    """^Chapter\s+\d+.*""",
                    """^(序章|楔子|引子|番外|终章|后记|前言).*""",
                    """^\d{1,4}[.\s、:：].{1,40}""",
                    """^[一二三四五六七八九十]{1,3}[、\s].{1,40}""",
                ),
                ignoreCase = listOf(false, false, true, false, false, false),
            ),
            TocRuleGroup(
                id = "major_only", name = "仅卷章", priority = 40,
                patterns = listOf(
                    """^第[一二三四五六七八九十百千万零〇两0-9\s]{1,12}(?:[章卷]|集(?![合和])|部(?![分赛游门队长])|篇).*""",
                    """^Chapter\s+\d+.*""",
                    """^(序章|楔子|引子|番外|终章|后记|前言).*""",
                ),
                ignoreCase = listOf(false, true, false),
            ),
            TocRuleGroup(
                id = "numbered", name = "纯数字", priority = 20,
                patterns = listOf(
                    """^\d{1,4}[.\s、:：].{1,40}""",
                    """^Chapter\s+\d+.*""",
                ),
                ignoreCase = listOf(false, true),
            ),
        ).sortedByDescending { it.priority }
    }

    /** 旧枚举 → 规则组：导入管线逐步切到组，枚举只留作兼容入口 */
    fun groupFor(rules: ChapterRules): TocRuleGroup {
        val id = when (rules) {
            ChapterRules.STANDARD -> "standard"
            ChapterRules.LENIENT -> "lenient"
            ChapterRules.MAJOR_ONLY -> "major_only"
            ChapterRules.NUMBERED -> "numbered"
        }
        return builtinTocGroups.first { it.id == id }
    }

    /** 默认规则组：网络小说（老"标准"能认的它都认，外加括号/英文/No. 体） */
    fun defaultTocGroup(): TocRuleGroup =
        builtinTocGroups.first { it.id == "web" }

    /** 卷标记：name 是卷名，rest 是同一行跟在卷后面的章节标题（可空） */
    data class VolumeMark(val name: String, val rest: String)

    private val volumeRegexes = listOf(
        Regex("""^(第[一二三四五六七八九十百千万零〇两0-9\s]{1,8}[卷部集])\s*(.*)$"""),
        Regex("""^((?:Volume|Book|Part)\s+[IVX\d]{1,8})\s*(.*)$""", RegexOption.IGNORE_CASE),
    )

    /**
     * 卷解析：只认短行（卷标题都很短），正文里"第一卷烟"这种长句不受影响。
     * 返回 null = 不是卷行，调用方走原来的章节/正文判断。
     */
    fun parseVolume(line: String): VolumeMark? {
        val t = line.trim()
        if (t.isEmpty() || t.length > 40) return null
        for (re in volumeRegexes) {
            val m = re.matchEntire(t) ?: continue
            return VolumeMark(m.groupValues[1].trim(), m.groupValues[2].trim())
        }
        return null
    }

    private enum class CandidateKind { STRONG, WEAK_ARABIC, WEAK_CN }

    private data class ChapterCandidate(
        val lineIdx: Int,
        val title: String,
        val kind: CandidateKind,
        val num: Int?,
        val isVolume: Boolean,
        var hasBodyAfter: Boolean = false,
        var bodyChars: Int = 0,
    )

    data class TocScanResult(
        val titles: List<String>,
        val acceptedLineIndices: Set<Int>,
    )

    private val reExplicitHeading = Regex(
        """^[【《\[［\(（]*(?:第[一二三四五六七八九十百千万零〇两0-9\s]{1,12}(?:[章卷回节]|集(?![合和])|部(?![分赛游门队长])|篇)|Chapter\s+\d+|No\.\s*\d+|序章|序言|序幕|楔子|引子|番外|终章|尾声|后记|前言|内容简介|作品简介|作品相关|内容提要|简介|序(?=[】》\]］\)）\s：:]|$)|Prologue|Epilogue).*""",
        RegexOption.IGNORE_CASE,
    )
    private val reBareArabicHeading = Regex("""^(\d{1,4})([.\s、:：]+)(.+)$""")
    private val reBareCnHeading = Regex("""^([一二三四五六七八九十百千万零〇两]{1,4})([、\s]+)(.+)$""")

    /** 章节归类：前置附属（简介/序言/楔子等）、正文章节、后置附属（番外/后记/终章等） */
    enum class ChapterKind { FRONT_MATTER, BODY, BACK_MATTER }

    private val reIntroPreamble = Regex(
        """^(?:内容简介|作品简介|书籍简介|内容提要|内容梗概|简介|作者|书名|文案|导语|出版|版权)(?:[\s：:].*|$)"""
    )
    private val reFrontMatterTitle = Regex(
        """^(?:未命名|全文|内容简介|作品简介|书籍简介|作品相关|内容提要|内容梗概|作者简介|人物介绍|人物设定|设定集|简介|前言|序章|序言|序幕|楔子|引子|开篇|作者的话|新书感言|上架感言|致读者|Prologue|序(?=$|[\s：:·\-—、]))(?:$|[\s：:·\-—、0-9一二三四五六七八九十].*)""",
        RegexOption.IGNORE_CASE,
    )
    private val reBackMatterTitle = Regex(
        """^(?:番外|后记|终章|尾声|完本感言|新书预告|Epilogue)(?:$|[\s：:·\-—、0-9一二三四五六七八九十].*)""",
        RegexOption.IGNORE_CASE,
    )

    /** 开篇无标题前导段落命名：含简介/书名/作者特征归为「简介」，其余保持「未命名」 */
    fun preambleTitleFor(firstNonEmptyLine: String): String {
        val t = firstNonEmptyLine.trim()
        return if (reIntroPreamble.matches(t)) "简介" else "未命名"
    }

    /** 剥除书名号/方括号等外层修饰后判断章节角色：简介、序言、楔子、番外不占正文章号 */
    fun classifyChapterKind(title: String): ChapterKind {
        val stripped = title.trim()
            .trimStart('【', '《', '[', '［', '(', '（', ' ')
            .trimEnd('】', '》', ']', '］', ')', '）', ' ')
            .trim()
        if (stripped.isEmpty()) return ChapterKind.FRONT_MATTER
        return when {
            reFrontMatterTitle.matches(stripped) -> ChapterKind.FRONT_MATTER
            reBackMatterTitle.matches(stripped) -> ChapterKind.BACK_MATTER
            else -> ChapterKind.BODY
        }
    }

    /** 短标签（导入预览/听书副标题用）：正文返回空串，附属篇返回「简介 / 序 / 外 / 后记」 */
    fun specialKindLabel(title: String): String {
        val stripped = title.trim()
            .trimStart('【', '《', '[', '［', '(', '（', ' ')
            .trimEnd('】', '》', ']', '］', ')', '）', ' ')
            .trim()
        return when {
            stripped == "未命名" || stripped == "全文" || stripped.contains("简介") ||
                stripped.contains("提要") || stripped.contains("梗概") || stripped.startsWith("作品相关") -> "简介"
            stripped.startsWith("番外") -> "外"
            stripped.startsWith("后记") || stripped.startsWith("终章") ||
                stripped.startsWith("尾声") || stripped.startsWith("完本") ||
                stripped.equals("Epilogue", ignoreCase = true) -> "后记"
            classifyChapterKind(stripped) == ChapterKind.FRONT_MATTER -> "序"
            else -> ""
        }
    }

    /**
     * 计算每章对应的正文章序：
     * 简介/序言/楔子/番外记为 0（不参与正文编号），第一篇正文章固定从 1 开始递增，
     * 避免前面有简介/序章/楔子导致正文「第一章」在 UI 中错位成「第 3 章」。
     */
    fun bodyChapterNumbers(titles: List<String>): IntArray {
        val out = IntArray(titles.size)
        var bodyNo = 0
        for (i in titles.indices) {
            if (classifyChapterKind(titles[i]) == ChapterKind.BODY) {
                bodyNo++
                out[i] = bodyNo
            }
        }
        return out
    }

    private fun parseCnNumeral(raw: String): Int? {
        if (raw.isEmpty()) return null
        val digits = mapOf(
            '零' to 0, '〇' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3,
            '四' to 4, '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9,
        )
        val units = mapOf('十' to 10, '百' to 100, '千' to 1000, '万' to 10000)
        var total = 0
        var cur = 0
        for (ch in raw) {
            val d = digits[ch]
            if (d != null) {
                cur = d
                continue
            }
            val u = units[ch] ?: return null
            if (u == 10000) {
                total = (total + cur).coerceAtLeast(1) * 10000
                cur = 0
            } else {
                total += (if (cur == 0 && u == 10) 1 else cur) * u
                cur = 0
            }
        }
        return total + cur
    }

    private fun classifyMatchedHeading(t: String): Pair<CandidateKind, Int?>? {
        if (reExplicitHeading.matches(t)) {
            return CandidateKind.STRONG to null
        }
        reBareArabicHeading.matchEntire(t)?.let { m ->
            val body = m.groupValues[3].trim()
            if (body.isEmpty() || body.length > 32) return null
            // 裸数字后若夹带句读标点或对话引号（如 `1. 孤独的美食家。「十足。」`），必然是正文列表/台词而非章名
            if (body.any { it in "。！？；，,!?;「『“" }) return null
            return CandidateKind.WEAK_ARABIC to m.groupValues[1].toIntOrNull()
        }
        reBareCnHeading.matchEntire(t)?.let { m ->
            val sep = m.groupValues[2]
            val body = m.groupValues[3].trim()
            if (body.isEmpty() || body.length > 32) return null
            if (body.any { it in "。！？；，,!?;「『“" }) return null
            // 无顿号纯空格分隔时更严格防误伤（如 `三 天后` / `一 个人`）
            if (!sep.contains('、') && (body.contains(' ') || body.length > 16)) return null
            return CandidateKind.WEAK_CN to parseCnNumeral(m.groupValues[1])
        }
        return CandidateKind.STRONG to null
    }

    fun isChapterTitle(line: String): Boolean = isChapterTitle(line, defaultTocGroup())

    fun isChapterTitle(line: String, rules: ChapterRules): Boolean =
        isChapterTitle(line, groupFor(rules))

    /** 结构护栏（长度/结尾句读含引号内句号/裸数字正文排除）所有组共用；具体匹配由规则组决定 */
    fun isChapterTitle(line: String, group: TocRuleGroup): Boolean {
        val t = line.trim()
        // 标题一般不会太长，但「第12章 关于xx（求月票）」这类也常见，放宽到 60
        if (t.isEmpty() || t.length > 60) return false
        // 剥掉末尾闭合引号再查句末标点：把 `「十足。」` / `「教程精灵。」` 这类台词行拦在门外，
        // 同时放行 `第12章 「重逢」`、`关于某某（求月票）`
        val bareEnd = t.trimEnd { it in "」』”’\"'…~～ " }
        if (bareEnd.isEmpty() || bareEnd.last() in "。！？；，、!?;,") return false
        if (group.regexes.none { it.matches(t) }) return false
        return classifyMatchedHeading(t) != null
    }

    /**
     * 流式扫描全书候选标题并做全局一致性校准：
     * 1) 主导格式锁定：若全书以 `第X章 / Chapter / No.` 为主（>=8 章且占绝对多数），忽略零散混入正文的裸数字列表；
     * 2) 序号连续性去噪：同一序列中若出现短暂倒退或跳峰（如 `79` 后插了 `1, 2, 5` 又接回 `80`），剔除内部插队编号。
     */
    fun scanChapters(
        lines: Sequence<String>,
        group: TocRuleGroup = defaultTocGroup(),
    ): TocScanResult {
        val candidates = ArrayList<ChapterCandidate>(256)
        var totalBodyChars = 0
        var preambleChars = 0
        var preambleFirstLine = ""
        lines.forEachIndexed { idx, raw ->
            val trimmed = (if (idx == 0) raw.trimStart('\uFEFF') else raw).trim()
            if (trimmed.isEmpty()) return@forEachIndexed
            val vol = parseVolume(trimmed)
            if (vol != null) {
                candidates += ChapterCandidate(idx, trimmed, CandidateKind.STRONG, num = null, isVolume = true)
                return@forEachIndexed
            }
            if (isChapterTitle(trimmed, group)) {
                val cls = classifyMatchedHeading(trimmed) ?: return@forEachIndexed
                candidates += ChapterCandidate(idx, trimmed, cls.first, cls.second, isVolume = false)
                return@forEachIndexed
            }
            totalBodyChars += trimmed.length
            val last = candidates.lastOrNull()
            if (last != null) {
                last.hasBodyAfter = true
                last.bodyChars += trimmed.length
            } else {
                if (preambleFirstLine.isEmpty()) preambleFirstLine = trimmed
                preambleChars += trimmed.length
            }
        }
        if (candidates.isEmpty()) {
            return if (preambleChars > 0) {
                TocScanResult(listOf(preambleTitleFor(preambleFirstLine)), emptySet())
            } else {
                TocScanResult(emptyList(), emptySet())
            }
        }

        val dropIndices = HashSet<Int>()
        val explicitCount = candidates.count { !it.isVolume && it.kind == CandidateKind.STRONG }
        val arabicCount = candidates.count { !it.isVolume && it.kind == CandidateKind.WEAK_ARABIC }
        val cnCount = candidates.count { !it.isVolume && it.kind == CandidateKind.WEAK_CN }
        val weakCount = arabicCount + cnCount

        // 1) 主导规则竞争锁定（对齐 Legado 规则分流思路）：
        // 若全书已能由显式章节（第X章 / Chapter / No.）切出合理密度（章均 <= 15000 字）或数量占优，
        // 锁定显式规则，关闭裸数字/中文编号避免正文列表炸章；
        // 若全书以纯阿拉伯数字（如 `77.晋升者`）为主，则抑制零星中文序号（如 `一、要点`）。
        val explicitWins = (explicitCount >= 5 && (explicitCount >= weakCount || totalBodyChars / explicitCount <= 15_000)) ||
            (explicitCount >= 3 && explicitCount >= weakCount * 2)
        if (explicitWins) {
            for (c in candidates) {
                if (!c.isVolume && c.kind != CandidateKind.STRONG) dropIndices += c.lineIdx
            }
        } else if (arabicCount >= 8 && arabicCount >= cnCount * 3) {
            for (c in candidates) {
                if (!c.isVolume && c.kind == CandidateKind.WEAK_CN) dropIndices += c.lineIdx
            }
        } else if (cnCount >= 8 && cnCount >= arabicCount * 3) {
            for (c in candidates) {
                if (!c.isVolume && c.kind == CandidateKind.WEAK_ARABIC) dropIndices += c.lineIdx
            }
        }

        val activeList = candidates.filter { it.lineIdx !in dropIndices }
        val sortedLens = activeList.asSequence()
            .filter { !it.isVolume && it.bodyChars > 0 }
            .map { it.bodyChars }
            .sorted()
            .toList()
        val medianBodyChars = if (sortedLens.isNotEmpty()) sortedLens[sortedLens.size / 2] else 0

        for (targetKind in listOf(CandidateKind.WEAK_ARABIC, CandidateKind.WEAK_CN)) {
            var lastNum: Int? = null
            for (i in activeList.indices) {
                val c = activeList[i]
                if (c.isVolume) {
                    lastNum = null
                    continue
                }
                if (c.kind != targetKind || c.num == null) continue
                val n = c.num
                val prev = lastNum
                if (prev != null && n < prev) {
                    var resumes = false
                    var checked = 0
                    for (j in (i + 1) until activeList.size) {
                        val u = activeList[j]
                        if (u.isVolume) break
                        if (u.kind == targetKind && u.num != null) {
                            if (u.num in prev..(prev + 6)) {
                                resumes = true
                                break
                            }
                            if (++checked >= 12) break
                        }
                    }
                    if (resumes) {
                        dropIndices += c.lineIdx
                        continue
                    }
                } else if (prev != null && n > prev + 15) {
                    var resumes = false
                    var checked = 0
                    for (j in (i + 1) until activeList.size) {
                        val u = activeList[j]
                        if (u.isVolume) break
                        if (u.kind == targetKind && u.num != null) {
                            if (u.num in (prev + 1)..(prev + 6)) {
                                resumes = true
                                break
                            }
                            if (++checked >= 12) break
                        }
                    }
                    if (resumes) {
                        dropIndices += c.lineIdx
                        continue
                    }
                } else if (medianBodyChars >= 300 && c.bodyChars < 50 && prev != null && n != prev + 1) {
                    dropIndices += c.lineIdx
                    continue
                }
                lastNum = n
            }
        }

        val accepted = candidates.filter { it.lineIdx !in dropIndices }
        val lineSet = HashSet<Int>(accepted.size)
        val titles = ArrayList<String>(accepted.size + 1)
        if (preambleChars > 0) {
            titles += preambleTitleFor(preambleFirstLine)
        }
        for (c in accepted) {
            lineSet += c.lineIdx
            if (!c.isVolume || c.hasBodyAfter) {
                titles += c.title
            }
        }
        return TocScanResult(titles, lineSet)
    }

    /**
     * 给 FTS 索引用：中文字符两侧加空格，英文/数字保持原样，空白压缩成单个空格。
     *
     * FTS4 默认分词把连续 CJK 当成一个 token，"测试"搜不到"测试标题"。
     * 中文字符独立成 token 后，查询侧同样处理 + 短语查询，就是精确的子串语义；
     * 英文单词不断开（"Chapter" 仍是一个 token，搜整词命中，不会把 snippet 切碎）。
     * 索引和查询必须用同一个函数处理，否则 token 对不上。
     */
    fun spaceForFts(s: String): String {
        val sb = StringBuilder(s.length * 2)
        var prev: Char? = null
        for (raw in s) {
            if (raw.isWhitespace()) {
                if (prev != null && prev != ' ') {
                    sb.append(' ')
                    prev = ' '
                }
                continue
            }
            val c = raw.lowercaseChar()
            if (prev != null && prev != ' ' && (isCjkish(c) || isCjkish(prev))) sb.append(' ')
            sb.append(c)
            prev = c
        }
        return sb.toString().trim()
    }

    private fun isCjkish(c: Char): Boolean =
        c in '\u2E80'..'\u9FFF' || c in '\uFF00'..'\uFFEF'

    /**
     * 用户输入 → FTS MATCH 查询。返回 null 表示输了个空查询，别搜了。
     * 查询超长截断（40 字够了，太长只是把条件拉长，不会更准）。
     *
     * 每个 token 单独列限定再用 AND 连起来（形如 `text:月 AND text:色`），
     * 不要拼成一个带列限定的短语 `text:"月 色"`：
     * 老版本 SQLite（Robolectric 自带的 sqlite4java 就是）的 FTS
     * 对"列限定 + 复合查询"支持有 bug，会直接返回 0 条；
     * 单 token 列限定 + AND 在新老版本上都正常。
     *
     * 限定只查 text 列：不限定的话，一个纯数字查询会把 bookId/idx/sent
     * 这些数字列里含该数字的行也捞出来。
     * AND 不是严格相邻，但 FTS 行本来就是按句存的——同句内同时出现，
     * 实际效果和"包含该子串"基本一致。
     */
    fun buildFtsQuery(raw: String): String? {
        val spaced = spaceForFts(raw.take(40)).replace(Regex("[\"*():^+\\-/\\[\\]{}\\\\]"), "")
        val tokens = spaced.split(' ').filter { it.isNotBlank() }
            .filterNot { it.equals("and", ignoreCase = true) }
            .filterNot { it.equals("or", ignoreCase = true) }
            .filterNot { it.equals("not", ignoreCase = true) }
            .filterNot { it.equals("near", ignoreCase = true) }
        if (tokens.isEmpty()) return null
        return tokens.joinToString(" AND ") { "text:$it" }
    }

    fun splitChapters(
        text: String,
        rules: ChapterRules = ChapterRules.STANDARD,
    ): List<HearChapter> = splitChapters(text, groupFor(rules))

    fun splitChapters(
        text: String,
        group: TocRuleGroup,
    ): List<HearChapter> {
        val accepted = scanChapters(text.lineSequence(), group).acceptedLineIndices
        val result = mutableListOf<HearChapter>()
        var title = "未命名"
        var hasSeenHeading = false
        var volume = ""
        val buf = mutableListOf<String>()
        fun flush() {
            val content = buf.joinToString("\n").trim()
            if (content.isNotEmpty()) result.add(HearChapter(result.size, title, content, volume))
            buf.clear()
        }
        text.lineSequence().forEachIndexed { lineIdx, raw ->
            val line = (if (lineIdx == 0) raw.trimStart('\uFEFF') else raw).trim()
            if (line.isEmpty()) return@forEachIndexed
            if (lineIdx in accepted) {
                hasSeenHeading = true
                val vol = parseVolume(line)
                if (vol != null) {
                    // 卷名一定记下来；纯卷行只记卷，"第X卷 第Y章"按章开，
                    // rest 不是章节（如"第一卷 星尘"）整行当章节标题。
                    flush()
                    volume = vol.name
                    title = if (vol.rest.isNotEmpty() && isChapterTitle(vol.rest, group)) vol.rest else line
                    return@forEachIndexed
                }
                flush(); title = line
            } else {
                if (!hasSeenHeading && buf.isEmpty()) {
                    title = preambleTitleFor(line)
                }
                buf.add(line)
            }
        }
        flush()
        return result
    }

    private const val SPEECH_END_PUNCT = "。！？；，、,.!?;:…”」』\"'—…"

    /**
     * 把一组内的多句文本拼成自然停顿的朗读串：
     * 若前一句末尾没有句读标点（如章节标题、无标点换行、属性行），自动补全逗号防止连字吞音。
     */
    fun joinForSpeech(sentences: List<String>, indices: IntRange): String {
        if (indices.isEmpty()) return ""
        val sb = StringBuilder()
        for (idx in indices) {
            val s = sentences.getOrNull(idx)?.trim().orEmpty()
            if (s.isEmpty()) continue
            if (sb.isNotEmpty() && sb[sb.length - 1] !in SPEECH_END_PUNCT) {
                sb.append('，')
            }
            sb.append(s)
        }
        return sb.toString()
    }

    /** 括号清理用：编译一次，全局复用（原来每次调用都 new 6 个 Regex） */
    private val reBracketCn = Regex("（[^）]{0,80}）")
    private val reBracketEn = Regex("\\([^)]{0,80}\\)")
    private val reBracketLenticular = Regex("【[^】]{0,80}】")
    private val reBracketSquare = Regex("\\[[^\\]]{0,80}\\]")
    private val reBracketTortoise = Regex("〔[^〕]{0,80}〕")
    private val reMultiSpace = Regex("[ \\t]{2,}")

    /**
     * 去掉括号里的注释内容，朗读时不念出来。
     * （笑）（PS：…）【注】[1] 都会被清掉；结果为空时调用方应回退原文。
     */
    fun stripBrackets(s: String): String {
        if (s.isEmpty()) return s
        var out = s
            .replace(reBracketCn, "")
            .replace(reBracketEn, "")
            .replace(reBracketLenticular, "")
            .replace(reBracketSquare, "")
            .replace(reBracketTortoise, "")
        out = out.replace(reMultiSpace, " ")
        return out.trim()
    }

    fun splitSentences(content: String, hardMax: Int = 120): List<String> {
        val out = mutableListOf<String>()
        sentencePattern.findAll(content).forEach { m ->
            var tok = m.value.trim()
            if (tok.isEmpty()) return@forEach
            while (tok.length > hardMax) {
                val cut = maxOf(
                    tok.lastIndexOf('，', hardMax), tok.lastIndexOf(',', hardMax),
                    tok.lastIndexOf('；', hardMax), tok.lastIndexOf(';', hardMax)
                ).let { if (it > 0) it + 1 else hardMax }
                out.add(tok.substring(0, cut).trim())
                tok = tok.substring(cut).trim()
            }
            if (tok.isNotEmpty()) out.add(tok)
        }
        return out
    }

    /**
     * 按段落切分：一行一段，段内再切句。
     * 返回 [句子列表, 每段对应的句子下标区间]。
     *
     * TXT 里如果整章没有换行（一大坨），按句子数兜底切成段，避免出现"一整章就是一段"。
     */
    fun splitByParagraph(content: String): Pair<List<String>, List<IntRange>> {
        val sentences = mutableListOf<String>()
        val paras = mutableListOf<IntRange>()

        val lines = content.split('\n', '\r').map { it.trim() }.filter { it.isNotEmpty() }
        for (line in lines) {
            val start = sentences.size
            sentences.addAll(splitSentences(line))
            if (sentences.size > start) paras.add(start until sentences.size)
        }

        // 兜底：整章只有一段且很长时，每 5 句拆一段，读起来才有段落感
        if (paras.size <= 1 && sentences.size > 10) {
            paras.clear()
            var s = 0
            while (s < sentences.size) {
                val e = minOf(s + 5, sentences.size)
                paras.add(s until e)
                s = e
            }
        }
        if (paras.isEmpty() && sentences.isNotEmpty()) paras.add(0 until sentences.size)
        return sentences to paras
    }

    /** 某句属于第几段 */
    fun paragraphIndexOf(paragraphs: List<IntRange>, sentence: Int): Int {
        for (i in paragraphs.indices) {
            if (sentence in paragraphs[i]) return i
        }
        return -1
    }

    /** 分组：相邻短句拼到一组（约 maxChars 字）。返回每组的句子下标区间 */
    fun groupSentences(sentences: List<String>, maxChars: Int = 120): List<IntRange> {
        if (sentences.isEmpty()) return emptyList()
        val limit = if (maxChars < 20) 20 else maxChars
        val out = mutableListOf<IntRange>()
        var start = 0
        var len = 0
        sentences.forEachIndexed { i, s ->
            if (len > 0 && len + s.length > limit) {
                out.add(start..i - 1)
                start = i
                len = 0
            }
            len += s.length
        }
        out.add(start..sentences.lastIndex)
        return out
    }

    /**
     * 自适应分组：首组小（起播快），之后放大（减少 TTS 调用次数）。
     * 本地引擎固定开销很贵，400 字一组能把调用次数压到 1/3。
     */
    fun groupSentencesAdaptive(
        sentences: List<String>,
        firstMax: Int = 120,
        restMax: Int = 400,
    ): List<IntRange> {
        if (sentences.isEmpty()) return emptyList()
        val first = if (firstMax < 20) 20 else firstMax
        val rest = if (restMax < first) first else restMax
        val out = mutableListOf<IntRange>()
        var start = 0
        var len = 0
        var limit = first
        sentences.forEachIndexed { i, s ->
            if (len > 0 && len + s.length > limit) {
                out.add(start..i - 1)
                start = i
                len = 0
                limit = rest
            }
            len += s.length
        }
        out.add(start..sentences.lastIndex)
        return out
    }

    /** 句 -> 组 的下标；找不到返回 0 */
    fun groupIndexOf(groups: List<IntRange>, sentence: Int): Int {
        if (groups.isEmpty()) return 0
        for (i in groups.indices) {
            val r = groups[i]
            if (sentence in r) return i
        }
        return if (sentence >= groups.last().last) groups.lastIndex else 0
    }
}
