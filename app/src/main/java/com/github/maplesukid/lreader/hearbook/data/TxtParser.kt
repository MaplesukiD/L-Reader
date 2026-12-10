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
     * v4：分组按旁白/对白切细（splitRangesBySpeaker 接入），同组内音色一致；
     * 存量音频的组界全部过期，打开即按新签名重合成。
     */
    const val PARSER_VERSION = 4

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
                    """^[【《\[［\(（]*第[一二三四五六七八九十百千万零〇两0-9\s]{1,12}[章卷集部篇].*""",
                    """^[【《\[［\(（]*第[一二三四五六七八九十百千万零〇两0-9\s]{1,12}[回节](?:[\s：:、，,．.·—-].*|$)""",
                    """^[【《\[［\(（]*Chapter\s+\d+.*""",
                    """^[【《\[［\(（]*(序章|楔子|引子|番外|终章|后记|前言|序言).*""",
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
                    """^第[一二三四五六七八九十百千万零〇两0-9\s]{1,12}[章卷集部篇].*""",
                    """^第[一二三四五六七八九十百千万零〇两0-9\s]{1,12}[回节](?:[\s：:、，,．.·—-].*|$)""",
                    """^Chapter\s+\d+.*""",
                    """^(序章|楔子|引子|番外|终章|后记|前言).*""",
                ),
                ignoreCase = listOf(false, false, true, false),
            ),
            TocRuleGroup(
                id = "lenient", name = "宽松", priority = 60,
                patterns = listOf(
                    """^第[一二三四五六七八九十百千万零〇两0-9\s]{1,12}[章卷集部篇].*""",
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
                    """^第[一二三四五六七八九十百千万零〇两0-9\s]{1,12}[章卷集部篇].*""",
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

    fun groupById(groups: List<TocRuleGroup>, id: String): TocRuleGroup =
        groups.firstOrNull { it.id == id } ?: defaultTocGroup()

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

    fun isChapterTitle(line: String): Boolean = isChapterTitle(line, defaultTocGroup())

    fun isChapterTitle(line: String, rules: ChapterRules): Boolean =
        isChapterTitle(line, groupFor(rules))

    /** 结构护栏（长度/结尾句读）所有组共用；真正认不认由规则组的正则决定 */
    fun isChapterTitle(line: String, group: TocRuleGroup): Boolean {
        val t = line.trim()
        // 标题一般不会太长，但「第12章 关于xx（求月票）」这类也常见，放宽到 60
        if (t.isEmpty() || t.length > 60) return false
        // 以句读结尾的多半是正文，不是标题
        if (t.last() in "。！？；，、!?;,") return false
        return group.regexes.any { it.matches(t) }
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
        val result = mutableListOf<HearChapter>()
        var title = "未命名"
        var volume = ""
        val buf = mutableListOf<String>()
        fun flush() {
            val content = buf.joinToString("\n").trim()
            if (content.isNotEmpty()) result.add(HearChapter(result.size, title, content, volume))
            buf.clear()
        }
        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty()) return@forEach
            val vol = parseVolume(line)
            if (vol != null) {
                // 卷名一定记下来；纯卷行只记卷，"第X卷 第Y章"按章开，
                // rest 不是章节（如"第一卷 星尘"）整行当章节标题。
                // 误判的 prose 短行（≤40 字）本来也会被章节正则吃掉，行为一致。
                flush()
                volume = vol.name
                title = if (vol.rest.isNotEmpty() && isChapterTitle(vol.rest, group)) vol.rest else line
                return@forEach
            }
            if (isChapterTitle(line, group)) {
                flush(); title = line
            } else buf.add(line)
        }
        flush()
        return result
    }

    /** 判断一句是不是对白（引号开头）——多角色朗读用 */
    fun isDialog(s: String): Boolean {
        val t = s.trimStart()
        if (t.isEmpty()) return false
        return when (t[0]) {
            '“', '「', '"', '‘', '＂' -> true
            else -> false
        }
    }

    /** 一段文本里的引号状态：跨片段/跨句子的长对白，后半段仍算对白 */
    fun scanQuoteState(inside: Boolean, s: String): Boolean {
        var q = inside
        for (c in s) {
            when (c) {
                '“', '「', '‘' -> q = true
                '”', '」', '’' -> q = false
                '"', '＂' -> q = !q
            }
        }
        return q
    }

    /** 按引号边界切出来的 [旁白/对白] 片段：合成时各用各的音色 */
    data class RoleSeg(val text: String, val dialog: Boolean)

    /** 多角色声线角色类型（支持旁白、男角色、女角色及交替区分） */
    enum class SpeakerRole { NARRATOR, MALE_A, MALE_B, FEMALE_A, FEMALE_B, DIALOG }

    data class SmartRoleSeg(val text: String, val role: SpeakerRole)

    private val maleCues = listOf(
        "他", "少年", "男子", "男人", "青年", "大汉", "汉子", "大哥", "兄弟",
        "师兄", "师弟", "老者", "老人", "老头", "老爷", "少爷", "公子", "先生",
        "父亲", "爸爸", "爷爷", "伯父", "叔叔", "皇上", "王爷", "道长", "和尚",
        "队长", "老板", "男",
    )

    private val femaleCues = listOf(
        "她", "少女", "女子", "女人", "姑娘", "小姐", "丫头", "妹子", "姐姐",
        "妹妹", "师姐", "师妹", "母亲", "妈妈", "奶奶", "阿姨", "夫人", "公主",
        "皇后", "仙子", "丫鬟", "闺蜜", "女",
    )

    /**
     * 基于上下文人称/称谓与对话轮换的多角色识别切分：
     * - 引号外固定为 [SpeakerRole.NARRATOR]
     * - 引号内查看前后各 24 字上下文线索识别男/女说话人，并在连续同性不同人对话时自动轮换 A/B 声线。
     */
    fun splitSmartRoleSegments(text: String): List<SmartRoleSeg> {
        val raw = splitRoleSegments(text)
        if (raw.isEmpty()) return emptyList()
        val out = ArrayList<SmartRoleSeg>(raw.size)
        var maleToggle = false
        var femaleToggle = false
        var lastGender = 0 // 0 未知，1 男，-1 女
        for (idx in raw.indices) {
            val seg = raw[idx]
            if (!seg.dialog) {
                out.add(SmartRoleSeg(seg.text, SpeakerRole.NARRATOR))
                continue
            }
            val prevNarr = raw.getOrNull(idx - 1)?.takeIf { !it.dialog }?.text?.takeLast(24).orEmpty()
            val nextNarr = raw.getOrNull(idx + 1)?.takeIf { !it.dialog }?.text?.take(24).orEmpty()
            // 前句紧邻对白的称呼优先级更高，其次看后句动作提示
            val clueWindow = prevNarr.takeLast(14) + " " + nextNarr.take(14)
            var mScore = 0
            var fScore = 0
            for (c in maleCues) if (clueWindow.contains(c)) mScore++
            for (c in femaleCues) if (clueWindow.contains(c)) fScore++
            val gender = when {
                mScore > fScore -> 1
                fScore > mScore -> -1
                lastGender != 0 -> -lastGender // 两人连续接话通常互为对谈，交替切换
                else -> 0
            }
            val role = when (gender) {
                1 -> {
                    val r = if (!maleToggle) SpeakerRole.MALE_A else SpeakerRole.MALE_B
                    if (lastGender == 1) maleToggle = !maleToggle
                    lastGender = 1
                    r
                }
                -1 -> {
                    val r = if (!femaleToggle) SpeakerRole.FEMALE_A else SpeakerRole.FEMALE_B
                    if (lastGender == -1) femaleToggle = !femaleToggle
                    lastGender = -1
                    r
                }
                else -> SpeakerRole.DIALOG
            }
            out.add(SmartRoleSeg(seg.text, role))
        }
        return out
    }

    /**
     * 按引号把一段文本切成旁白/对白交替的片段。
     * - 开引号（“「‘）之后到闭引号（”」’）之前是是 dialog=true 的片段；
     * - ASCII 引号和全角 ＂ 按 toggle 处理（通常成对出现）；
     * - 引号没闭合就一直延续到文本末尾（跨句子的长对白不断）；
     * - 嵌套引号（「“……”」）不特殊处理，内层按外层角色走。
     */
    fun splitRoleSegments(text: String): List<RoleSeg> {
        val out = ArrayList<RoleSeg>()
        val buf = StringBuilder()
        var dialog = false
        var depth = 0
        fun flush() {
            if (buf.isNotEmpty()) {
                out.add(RoleSeg(buf.toString(), dialog))
                buf.clear()
            }
        }
        for (c in text) {
            when (c) {
                '“', '「', '‘' -> {
                    if (!dialog) {
                        flush()
                        dialog = true
                    }
                    depth++
                    buf.append(c)
                }
                '”', '」', '’' -> {
                    buf.append(c)
                    if (depth > 0) depth--
                    if (depth == 0 && dialog) {
                        flush()
                        dialog = false
                    }
                }
                '"', '＂' -> {
                    if (dialog) {
                        buf.append(c)
                        flush()
                        dialog = false
                    } else {
                        flush()
                        dialog = true
                        buf.append(c)
                    }
                }
                else -> buf.append(c)
            }
        }
        flush()
        return out
    }

    /**
     * 整章每句的对白标记：isDialog（引号开头）或上一句有没闭合的引号。
     * 跨句子的长对白（"第一句。第二句。" 切成两句）后半句也能认出来。
     */
    fun sentenceDialogFlags(sentences: List<String>): BooleanArray {
        val out = BooleanArray(sentences.size)
        var carry = false
        for (i in sentences.indices) {
            val s = sentences[i]
            out[i] = isDialog(s) || carry
            carry = scanQuoteState(carry, s)
        }
        return out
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

    /**
     * 按「旁白 / 对白」把已有的分组再切细，保证每组音色一致。
     * 用整章统一算好的对白标记切（跨句子的长对白不断），而不是每组各自从头算。
     */
    fun splitRangesBySpeaker(ranges: List<IntRange>, sentences: List<String>): List<IntRange> {
        if (ranges.isEmpty()) return ranges
        val flags = sentenceDialogFlags(sentences)
        val out = mutableListOf<IntRange>()
        for (r in ranges) {
            if (r.first > r.last) continue
            var start = r.first
            var curDialog = flags.getOrElse(start) { false }
            var i = r.first + 1
            while (i <= r.last) {
                val d = flags.getOrElse(i) { curDialog }
                if (d != curDialog) {
                    out.add(start until i)
                    start = i
                    curDialog = d
                }
                i++
            }
            out.add(start..r.last)
        }
        return out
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
