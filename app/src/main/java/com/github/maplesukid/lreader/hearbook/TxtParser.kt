package com.github.maplesukid.lreader.hearbook

/**
 * 二开新增：txt 自动分章 + 分句 + 分组（已用 hearbook-proto/parser_test.py 验证）
 * 分句细到"一点一句"保证点击精度；合成时把相邻短句拼成一组（约120字），一组一次调用。
 */
data class HearChapter(val index: Int, val title: String, val content: String)

object TxtParser {
    /** 解析规则版本号：修改分章/分句/分组逻辑时 +1，旧音频自动作废 */
    const val PARSER_VERSION = 3

    /**
     * 章/卷/集/部/篇：后面直接接标题也认。
     * 回/节：必须是独立分隔（空格/标点/行尾），否则「第三节课」「第一回合」会被误判成章节。
     */
    private val chapterRegexes = listOf(
        Regex("""^第[一二三四五六七八九十百千万零〇两0-9\s]{1,12}[章卷集部篇].*"""),
        Regex("""^第[一二三四五六七八九十百千万零〇两0-9\s]{1,12}[回节](?:[\s：:、，,．.·—-].*|$)"""),
        Regex("""^Chapter\s+\d+.*""", RegexOption.IGNORE_CASE),
        Regex("""^(序章|楔子|引子|番外|终章|后记|前言).*""")
    )
    private val sentencePattern = Regex("""[^。！？!?…\n]+[。！？!?…]*["”’']?""")

    fun isChapterTitle(line: String): Boolean {
        val t = line.trim()
        // 标题一般不会太长，但「第12章 关于xx（求月票）」这类也常见，放宽到 60
        if (t.isEmpty() || t.length > 60) return false
        // 以句读结尾的多半是正文，不是标题
        if (t.last() in "。！？；，、!?;,") return false
        return chapterRegexes.any { it.matches(t) }
    }

    fun splitChapters(text: String): List<HearChapter> {
        val result = mutableListOf<HearChapter>()
        var title = "未命名"
        val buf = mutableListOf<String>()
        fun flush() {
            val content = buf.joinToString("\n").trim()
            if (content.isNotEmpty()) result.add(HearChapter(result.size, title, content))
            buf.clear()
        }
        text.lineSequence().forEach { line ->
            if (isChapterTitle(line)) {
                flush(); title = line.trim()
            } else if (line.isNotBlank()) buf.add(line.trim())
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

    /** 按「旁白 / 对白」把已有的分组再切细，保证每组音色一致 */
    fun splitRangesBySpeaker(ranges: List<IntRange>, sentences: List<String>): List<IntRange> {
        if (ranges.isEmpty()) return ranges
        val out = mutableListOf<IntRange>()
        for (r in ranges) {
            if (r.first > r.last) continue
            var start = r.first
            var curDialog = isDialog(sentences.getOrNull(start).orEmpty())
            var i = r.first + 1
            while (i <= r.last) {
                val d = isDialog(sentences.getOrNull(i).orEmpty())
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
