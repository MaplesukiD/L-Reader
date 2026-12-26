package com.github.maplesukid.lreader.hearbook.audio

import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.DialogRole
import com.github.maplesukid.tts.local.OnnxDialogClassifier
import kotlin.math.exp
import kotlin.math.ln

/**
 * Speaker v5.4 B-Lite 100M 多句联合聚类解码器（严格对齐 `speaker_v5_4_decoder.py`）：
 * - **Fix-1**：迭代口语前缀剥离 + 无逗号礼貌呼语 + 句尾呼语 + 窗内/跨窗全成员双向防自呼合并守卫；
 * - **Fix-2**：单/复数人称代词（`他/她/他们/她们/它们`）仅贡献 `pronVote`，绝不作为 `canonical` 或写入整书角色表；
 * - **Fix-3**：原始性别票交叉守卫（防单条 `她` 毒化实名男簇）+ 簇级 `logsumexp(C) - diag` 边际打分；
 * - **Fix-4**：窗内同名显式实名锚点即时预合并（先于 Coref，根治长窗内同人分裂簇）；
 * - **Fix-5**：`backAnchor`（`OFF` / `STRICT`）防显式实名句错误回并到无锚点纯隐式簇，严禁退而选次优 `C2`；
 * - **`compMargin`**：Top-1 与 Top-2 竞争簇 `LSE(C1) - max_{C!=C1} LSE(C) >= compMargin`，不过线保持单簇，严禁退选 `C2`。
 *
 * 同时支持离线整章批解码 [decodeScene]（用于 10 章金标/回归验收）与端侧按窗增量流式解码 [IncrementalSession]。
 */
internal object SpeakerV5ClusterDecoder {

    enum class BackAnchorMode { OFF, STRICT }

    data class Config(
        val narrTh: Float = 0.30f,
        val marginTh: Float = 1.5f,
        val corefTh: Float = 0.30f,
        val corefMargin: Float = 1.50f,
        val compMargin: Float? = 1.20f,
        val backAnchor: BackAnchorMode = BackAnchorMode.STRICT,
        val temperature: Float = 1.0f,
        val useFix4: Boolean = true,
    ) {
        companion object {
            /**
             * Android 端侧默认听书安全档（`Strict93`）：
             * 10 章实测 `Wrong Voice = 1.65%`、`同性别串人 = 3.17%`、`Fallback = 20.16%`、`Poison = 1.35%`。
             */
            val STRICT_93 = Config(
                narrTh = 0.30f,
                marginTh = 1.5f,
                corefTh = 0.30f,
                corefMargin = 1.50f,
                compMargin = 1.20f,
                backAnchor = BackAnchorMode.STRICT,
                temperature = 1.0f,
            )

            /**
             * 离线报告主档（`Strict92`，与 `eval_full_chapters_v5_4_predictions.jsonl` / `manifest.json` 完全一致）：
             * 10 章实测 `Wrong Voice = 2.26%`、`同性别串人 = 2.88%`、`Fallback = 18.72%`、`Poison = 1.35%`。
             */
            val STRICT_92 = Config(
                narrTh = 0.30f,
                marginTh = 1.5f,
                corefTh = 0.30f,
                corefMargin = 1.00f,
                compMargin = 1.00f,
                backAnchor = BackAnchorMode.STRICT,
                temperature = 1.0f,
            )

            /** 均衡召回档（`Balanced91`） */
            val BALANCED_91 = Config(
                narrTh = 0.30f,
                marginTh = 1.5f,
                corefTh = 0.45f,
                corefMargin = 1.50f,
                compMargin = 0.30f,
                backAnchor = BackAnchorMode.STRICT,
                temperature = 1.0f,
            )

            /** 无竞争簇剪枝基线（`S0_baseline_no_comp`，仅离线对照用，不建议线上启用） */
            val S0_BASELINE = Config(
                narrTh = 0.30f,
                marginTh = 1.5f,
                corefTh = 0.30f,
                corefMargin = 0.50f,
                compMargin = null,
                backAnchor = BackAnchorMode.STRICT,
                temperature = 1.0f,
            )
        }
    }

    /**
     * 端侧可切换的 3 个正式标定档位（均由 dev_clean 标定，严禁用 test/10 章反调）：
     * - [STRICT_93]：默认听书安全档（最防播错男女声）；
     * - [STRICT_92]：均衡主交付档（退旁白略低）；
     * - [BALANCED_91]：积极召回档（更多隐式对白配音，串音风险略高）。
     */
    enum class Preset(
        val id: String,
        val label: String,
        val summary: String,
        val config: Config,
    ) {
        STRICT_93(
            id = "strict93",
            label = "保守（防播错）",
            summary = "优先避免播错男女声，不确定对白保守退回旁白",
            config = Config.STRICT_93,
        ),
        STRICT_92(
            id = "strict92",
            label = "均衡（标准）",
            summary = "兼顾多角色覆盖率与准确度，减少退回旁白",
            config = Config.STRICT_92,
        ),
        BALANCED_91(
            id = "balanced91",
            label = "积极（少旁白）",
            summary = "尽可能给隐式对白配音，复杂多人场景串音风险略高",
            config = Config.BALANCED_91,
        );

        companion object {
            val DEFAULT: Preset = STRICT_93

            fun fromId(id: String?): Preset =
                values().firstOrNull { it.id.equals(id, ignoreCase = true) } ?: DEFAULT
        }
    }

    data class ResolvedSpan(
        val span: String,
        val gender: CharacterGender = CharacterGender.UNKNOWN,
        val canonical: String? = null,
        val kind: String = "generic",
        val isPronoun: Boolean = false,
        val isGeneric: Boolean = false,
        val isConcrete: Boolean = false,
        val titleVote: CharacterGender? = null,
        val pronVote: CharacterGender? = null,
    )

    interface SpanResolver {
        fun resolve(spanText: String, contextText: String = "", spanCharStart: Int = -1): ResolvedSpan
        fun aliasesOf(name: String): Set<String>
    }

    data class RawQuotePrediction(
        val qIdx: Int,
        val narrationProb: Float,
        val isSfxPunct: Boolean,
        val bestSpan: String?,
        val absStart: Int,
        val absEnd: Int,
        val margin: Float,
    )

    data class WindowPredictionInput(
        val windowIndex: Int,
        val start: Int,
        val end: Int,
        val actualOverlap: Int,
        val quoteQIdx: IntArray,
        val quotes: List<RawQuotePrediction>,
        val corefLogits: Array<FloatArray>,
    )

    data class AnchorRecord(
        val qIdx: Int,
        val span: String,
        val absStart: Int,
        val absEnd: Int,
        val resolved: ResolvedSpan,
    )

    data class ClusterVotes(
        val tf: Int,
        val tm: Int,
        val pf: Int,
        val pm: Int,
    )

    data class ClusterSummary(
        val id: Int,
        val members: List<Int>,
        val gender: CharacterGender,
        val canonical: String?,
        val display: String?,
        val concreteNames: List<String>,
        val votes: ClusterVotes,
        val hasAnchor: Boolean,
    )

    data class QuoteDecision(
        val qIdx: Int,
        val type: Int,
        val narrationProb: Float,
        val sfxPunct: Boolean,
        val rawBestSpan: String?,
        val rawBestAbsStart: Int,
        val rawBestAbsEnd: Int,
        val margin: Float,
        val acceptedExplicit: Boolean,
        val rawSpan: String?,
        val rawSpanAbsStart: Int,
        val rawSpanAbsEnd: Int,
        val clusterId: Int?,
        val clusterGender: CharacterGender,
        val clusterCanonical: String?,
        val clusterDisplay: String?,
        val predVoice: DialogRole,
    )

    data class SceneDecodeResult(
        val quotes: Map<Int, QuoteDecision>,
        val clusters: Map<Int, ClusterSummary>,
    )

    // ---------------- Fix-2: 人称代词表（仅计 pronVote，永不作为 canonical / 永不入整书角色表） ----------------
    internal val PRONOUN_GENDER: Map<String, CharacterGender> = mapOf(
        "他" to CharacterGender.MALE,
        "她" to CharacterGender.FEMALE,
        "他们" to CharacterGender.MALE,
        "她们" to CharacterGender.FEMALE,
        "它们" to CharacterGender.UNKNOWN,
    )

    internal fun isPronounSpan(span: String): Boolean = span.trim() in PRONOUN_GENDER

    // ---------------- Fix-1: 呼语提取与防自呼匹配（严格对齐 speaker_v5_4_decoder.py） ----------------
    private const val VOC_PARTICLES = "啊呀吧呢哦嘛啦呐哟哇咧哒"
    private const val QUOTE_STRIP_CHARS = "“”\"'‘’"

    private val AV_LEADING_VOCATIVE_REGEX = Regex(
        """^\s*([\u4e00-\u9fffA-Za-z]{2,5})[，,！!？?、…—]"""
    )
    private val AV_VOCATIVE_ROLE_SUFFIX_REGEX = Regex(
        """(?:秘书|警官|医生|护士|教授|老师|老板|队长|经理|总监|主任|院长|局长|校长|师兄|师姐|师弟|师妹|师父|师叔|夫人|小姐|公子|少爷|王爷|公主|郡主|大人|前辈|道友|哥|姐|叔|伯|爷|姨|婶|弟|妹)$"""
    )
    private val FILLER_PREFIX_REGEX = Regex(
        """^(?:没事的|没关系|不好意思|对不起|谢谢|多谢|麻烦|抱歉|请问|劳驾|好的|好吧|嗯|好|行|喂|哎|啊|哦|那个|可是|但是|不过|其实|等等|听着|对呀|是啊|没错|[，,、\s])+"""
    )
    private val LEADING_TOK_REGEX = Regex(
        """^[“"'‘]?\s*([\u4e00-\u9fffA-Za-z]{1,6})(?=[，,！!？?、…—。\s]|$)"""
    )
    private val TAIL_VOC_REGEX = Regex(
        """[，,、\s]\s*([^，,。！？!\s]{1,4}?(?:师父|小姐|先生|大人|队长|船长|老板|哥|姐|叔|姨|伯|爷|奶|兄|弟|妹))[。！？!…\s]*$"""
    )
    private val TIGHT_POLITE_REGEX = Regex(
        """^(?:谢谢|多谢|麻烦|抱歉|对不起|不好意思|请问|劳驾)([\u4e00-\u9fff]{1,5})"""
    )

    private fun stripQuotes(s: String): String = s.trim().trim { it in QUOTE_STRIP_CHARS }

    internal fun vocCore(word: String): String {
        var cur = stripQuotes(word)
        var prev: String? = null
        while (cur.isNotEmpty() && cur != prev) {
            prev = cur
            cur = AV_VOCATIVE_ROLE_SUFFIX_REGEX.replace(cur, "")
            while (cur.isNotEmpty() && cur.last() in VOC_PARTICLES) {
                cur = cur.dropLast(1)
            }
        }
        return cur
    }

    internal fun extractVocatives(quoteText: String): List<String> {
        val raw = quoteText.trim()
        if (raw.isEmpty()) return emptyList()
        val s = stripQuotes(raw)
        if (s.isEmpty()) return emptyList()
        val out = ArrayList<String>(4)
        val seen = HashSet<String>(4)
        fun add(x: String) {
            val cleaned = stripQuotes(x)
            if (cleaned.isNotEmpty() && seen.add(cleaned)) {
                out.add(cleaned)
            }
        }
        AV_LEADING_VOCATIVE_REGEX.find(s)?.let { add(it.groupValues[1]) }
        var cur = s
        for (step in 0 until 8) {
            val nxt = FILLER_PREFIX_REGEX.replaceFirst(cur, "")
            if (nxt == cur) break
            cur = nxt
        }
        LEADING_TOK_REGEX.find(cur)?.let { add(it.groupValues[1]) }
        val tailSrc = s.trimEnd('”', '"', '\'', '’')
        for (m in TAIL_VOC_REGEX.findAll(tailSrc)) {
            add(m.groupValues[1])
        }
        TIGHT_POLITE_REGEX.find(s)?.let { add(it.groupValues[1]) }
        return out
    }

    internal fun vocMatchesName(voc: String, name: String): Boolean {
        val nm = name.trim()
        if (voc.isBlank() || nm.isEmpty()) return false
        val raw = stripQuotes(voc)
        val core = vocCore(voc)
        val cands = LinkedHashSet<String>(2).apply {
            if (raw.isNotEmpty()) add(raw)
            if (core.isNotEmpty()) add(core)
        }
        for (c in cands) {
            if (c == nm) return true
            if (c.length >= 2 && (c in nm || nm in c)) return true
            if (c.length == 1 && nm.length >= 2 && nm.endsWith(c)) return true
        }
        return false
    }

    private fun avSelfVocativeMismatch(quoteText: String, candidateSpan: String): Boolean {
        val s = stripQuotes(quoteText)
        val m = AV_LEADING_VOCATIVE_REGEX.find(s) ?: return false
        val voc = m.groupValues[1].trim()
        val span = candidateSpan.trim()
        if (voc.length < 2 || span.length < 2) return false
        if (voc.equals(span, ignoreCase = true)) return true
        val vocCore = AV_VOCATIVE_ROLE_SUFFIX_REGEX.replace(voc, "")
        val spanCore = AV_VOCATIVE_ROLE_SUFFIX_REGEX.replace(span, "")
        if (vocCore.isEmpty() || spanCore.isEmpty()) return false
        if (vocCore.length >= 2 && (vocCore == spanCore || vocCore in span)) return true
        if (vocCore.length == 1 && voc != vocCore) {
            val ch = vocCore[0]
            if (span.startsWith(ch) || span.endsWith(ch)) return true
        }
        return false
    }

    internal fun isSelfVocativeMismatch(quoteText: String, candidateSpan: String): Boolean {
        if (quoteText.isBlank() || candidateSpan.isBlank()) return false
        val cand = candidateSpan.trim()
        if (avSelfVocativeMismatch(quoteText, cand)) return true
        for (voc in extractVocatives(quoteText)) {
            if (vocMatchesName(voc, cand)) return true
        }
        return false
    }

    // ---------------- SpanResolver 实现：1) 场景静态表（验收/回放）；2) 整书角色表（Android 线上） ----------------

    /**
     * 基于场景级 `character_genders` + `speaker_aliases` 静态表的精确解析器（1:1 对齐 `speaker_v5_4_decoder.py:resolve_span`）。
     */
    class SceneTableSpanResolver(
        private val characterGenders: Map<String, CharacterGender>,
        private val speakerAliases: Map<String, List<String>> = emptyMap(),
    ) : SpanResolver {

        private val aliasToCanon: Map<String, String> = HashMap<String, String>().apply {
            for ((canon, alts) in speakerAliases) {
                for (a in alts) {
                    if (a.isNotEmpty()) put(a, canon)
                }
            }
        }

        override fun resolve(spanText: String, contextText: String, spanCharStart: Int): ResolvedSpan {
            val span = spanText.trim()
            if (span.isEmpty()) return ResolvedSpan(span = "")
            PRONOUN_GENDER[span]?.let { g ->
                return ResolvedSpan(
                    span = span,
                    gender = g,
                    canonical = null,
                    kind = "pronoun",
                    isPronoun = true,
                    isGeneric = false,
                    isConcrete = false,
                    titleVote = null,
                    pronVote = g.takeIf { it != CharacterGender.UNKNOWN },
                )
            }
            aliasToCanon[span]?.let { canon ->
                val g = characterGenders[canon] ?: CharacterGender.UNKNOWN
                return ResolvedSpan(
                    span = span,
                    gender = g,
                    canonical = canon,
                    kind = "alias",
                    isConcrete = true,
                    titleVote = g.takeIf { it != CharacterGender.UNKNOWN },
                )
            }
            characterGenders[span]?.let { g ->
                return ResolvedSpan(
                    span = span,
                    gender = g,
                    canonical = span,
                    kind = "table",
                    isConcrete = true,
                    titleVote = g.takeIf { it != CharacterGender.UNKNOWN },
                )
            }
            val titleGender = roleToGender(BookCharacterGenderStore.directTitleRoleStatic(span))
            val tv = titleGender.takeIf { it != CharacterGender.UNKNOWN }
            val kind0 = if (titleGender != CharacterGender.UNKNOWN) "title" else "generic"
            if (BookCharacterGenderStore.isPureGenericTitle(span)) {
                return ResolvedSpan(
                    span = span,
                    gender = titleGender,
                    canonical = null,
                    kind = kind0,
                    isGeneric = true,
                    isConcrete = false,
                    titleVote = tv,
                )
            }
            val stripped = BookCharacterGenderStore.stripNeutralTitleSuffix(span)
            if (stripped != span && stripped.length in 2..4) {
                characterGenders[stripped]?.let { g ->
                    return ResolvedSpan(
                        span = span,
                        gender = g,
                        canonical = stripped,
                        kind = "neck_strip",
                        isConcrete = true,
                        titleVote = g.takeIf { it != CharacterGender.UNKNOWN },
                    )
                }
                if (BookCharacterGenderStore.isCjk(stripped[0]) &&
                    stripped.all { BookCharacterGenderStore.isCjk(it) || it == '·' || it == '・' }
                ) {
                    return ResolvedSpan(
                        span = span,
                        gender = titleGender,
                        canonical = stripped,
                        kind = "neck_strip",
                        isConcrete = true,
                        titleVote = tv,
                    )
                }
            }
            if (span.length == 2 && titleGender == CharacterGender.UNKNOWN) {
                val cands = characterGenders.keys.filter { it.length == 3 && it.endsWith(span) }
                if (cands.size == 1) {
                    val k = cands[0]
                    val g = characterGenders[k] ?: CharacterGender.UNKNOWN
                    return ResolvedSpan(
                        span = span,
                        gender = g,
                        canonical = k,
                        kind = "tail2",
                        isConcrete = true,
                        titleVote = g.takeIf { it != CharacterGender.UNKNOWN },
                    )
                }
            }
            if (span.length in 2..4 && span.all { BookCharacterGenderStore.isCjk(it) || it == '·' || it == '・' }) {
                return ResolvedSpan(
                    span = span,
                    gender = titleGender,
                    canonical = span,
                    kind = "name",
                    isConcrete = true,
                    titleVote = tv,
                )
            }
            return ResolvedSpan(
                span = span,
                gender = titleGender,
                canonical = null,
                kind = kind0,
                titleVote = tv,
            )
        }

        override fun aliasesOf(name: String): Set<String> {
            if (name.isBlank()) return emptySet()
            val out = LinkedHashSet<String>()
            out.add(name)
            if (name.length >= 3) out.add(name.takeLast(2))
            for ((canon, alts) in speakerAliases) {
                if (canon == name || name in alts) {
                    if (canon.isNotEmpty()) out.add(canon)
                    for (a in alts) if (a.isNotEmpty()) out.add(a)
                }
            }
            return out
        }
    }

    /**
     * 基于端侧 [BookCharacterGenderStore] 的线上解析器：
     * 尊重用户手动更正、屏蔽词、别名簇、前补 1 字、称谓剥离与唯一 2 字尾名匹配，同时严格执行 Fix-2。
     */
    class BookStoreSpanResolver(
        private val store: BookCharacterGenderStore,
        private val bookId: String,
    ) : SpanResolver {

        override fun resolve(spanText: String, contextText: String, spanCharStart: Int): ResolvedSpan {
            val span = spanText.trim()
            if (span.isEmpty()) return ResolvedSpan(span = "")
            PRONOUN_GENDER[span]?.let { g ->
                return ResolvedSpan(
                    span = span,
                    gender = g,
                    canonical = null,
                    kind = "pronoun",
                    isPronoun = true,
                    isGeneric = false,
                    isConcrete = false,
                    titleVote = null,
                    pronVote = g.takeIf { it != CharacterGender.UNKNOWN },
                )
            }

            val res = store.resolveSpeakerWithTrace(bookId, span, contextText, spanCharStart)
            val gender = roleToGender(res.role)
            val tv = gender.takeIf { it != CharacterGender.UNKNOWN }
            val pureGeneric = BookCharacterGenderStore.isPureGenericTitle(span)

            if (res.source in TABLE_SOURCES) {
                val canon = if (pureGeneric) null else res.canonicalKey.ifEmpty { span }
                return ResolvedSpan(
                    span = span,
                    gender = gender,
                    canonical = canon,
                    kind = res.source,
                    isGeneric = pureGeneric,
                    isConcrete = !pureGeneric && canon != null,
                    titleVote = tv,
                )
            }

            if (pureGeneric) {
                return ResolvedSpan(
                    span = span,
                    gender = gender,
                    canonical = null,
                    kind = if (gender != CharacterGender.UNKNOWN) "title" else "generic",
                    isGeneric = true,
                    isConcrete = false,
                    titleVote = tv,
                )
            }

            val stripped = BookCharacterGenderStore.stripNeutralTitleSuffix(span)
            if (stripped != span && stripped.length in 2..4 &&
                BookCharacterGenderStore.isCjk(stripped[0]) &&
                stripped.all { BookCharacterGenderStore.isCjk(it) || it == '·' || it == '・' }
            ) {
                val canon = store.canonicalName(bookId, stripped).ifEmpty { stripped }
                return ResolvedSpan(
                    span = span,
                    gender = gender,
                    canonical = canon,
                    kind = "neck_strip",
                    isConcrete = true,
                    titleVote = tv,
                )
            }

            if (span.length in 2..4 && span.all { BookCharacterGenderStore.isCjk(it) || it == '·' || it == '・' }) {
                val canon = res.canonicalKey.ifEmpty { store.canonicalName(bookId, span).ifEmpty { span } }
                return ResolvedSpan(
                    span = span,
                    gender = gender,
                    canonical = canon,
                    kind = if (res.source == "title") "title" else "name",
                    isConcrete = true,
                    titleVote = tv,
                )
            }

            return ResolvedSpan(
                span = span,
                gender = gender,
                canonical = null,
                kind = res.source,
                titleVote = tv,
            )
        }

        override fun aliasesOf(name: String): Set<String> {
            if (name.isBlank()) return emptySet()
            val out = LinkedHashSet<String>()
            out.add(name)
            if (name.length >= 3) out.add(name.takeLast(2))
            for (al in store.aliasesOf(bookId, name)) {
                if (al.isNotEmpty()) {
                    out.add(al)
                    if (al.length >= 3) out.add(al.takeLast(2))
                }
            }
            return out
        }

        private companion object {
            val TABLE_SOURCES = setOf("manual", "manual_ext", "manual_strip", "table", "table_ext", "table_strip", "tail2")
        }
    }

    // ---------------- 簇统计与合并守卫（Fix-1 / Fix-2 / Fix-3） ----------------

    internal fun computeClusterSummary(
        id: Int,
        members: List<Int>,
        anchors: List<AnchorRecord>,
    ): ClusterSummary {
        var tf = 0
        var tm = 0
        var pf = 0
        var pm = 0
        val nameCounts = LinkedHashMap<String, Int>()
        val nonPronSpanCounts = LinkedHashMap<String, Int>()
        val allSpanCounts = LinkedHashMap<String, Int>()
        val concreteNames = ArrayList<String>()
        val concreteSeen = HashSet<String>()

        for (a in anchors) {
            val r = a.resolved
            when (r.titleVote) {
                CharacterGender.FEMALE -> tf++
                CharacterGender.MALE -> tm++
                CharacterGender.UNKNOWN, null -> {}
            }
            when (r.pronVote) {
                CharacterGender.FEMALE -> pf++
                CharacterGender.MALE -> pm++
                CharacterGender.UNKNOWN, null -> {}
            }
            if (r.isConcrete && !r.canonical.isNullOrEmpty()) {
                val c = r.canonical
                nameCounts[c] = (nameCounts[c] ?: 0) + 1
                if (concreteSeen.add(c)) concreteNames.add(c)
            }
            if (r.span.isNotEmpty()) {
                allSpanCounts[r.span] = (allSpanCounts[r.span] ?: 0) + 1
                if (!r.isPronoun) {
                    nonPronSpanCounts[r.span] = (nonPronSpanCounts[r.span] ?: 0) + 1
                }
            }
        }

        val gender = when {
            (tf + pf) > 0 && (tm + pm) > 0 -> CharacterGender.UNKNOWN
            tf >= 1 -> CharacterGender.FEMALE
            tm >= 1 -> CharacterGender.MALE
            pf >= 2 -> CharacterGender.FEMALE
            pm >= 2 -> CharacterGender.MALE
            else -> CharacterGender.UNKNOWN
        }

        val canonical = mostCommonKey(nameCounts)
        val display = mostCommonKey(nonPronSpanCounts) ?: canonical ?: mostCommonKey(allSpanCounts)
        return ClusterSummary(
            id = id,
            members = members.sorted(),
            gender = gender,
            canonical = canonical,
            display = display,
            concreteNames = concreteNames,
            votes = ClusterVotes(tf = tf, tm = tm, pf = pf, pm = pm),
            hasAnchor = anchors.isNotEmpty(),
        )
    }

    private fun mostCommonKey(counts: LinkedHashMap<String, Int>): String? {
        var bestKey: String? = null
        var bestVal = -1
        for ((k, v) in counts) {
            if (v > bestVal) {
                bestVal = v
                bestKey = k
            }
        }
        return bestKey
    }

    private fun namesCompatible(a: String, b: String): Boolean =
        a == b || a in b || b in a

    private fun logSumExp(vals: List<Double>): Double {
        if (vals.isEmpty()) return -1e18
        var m = Double.NEGATIVE_INFINITY
        for (v in vals) if (v > m) m = v
        var sum = 0.0
        for (v in vals) sum += exp(v - m)
        return m + ln(sum)
    }

    internal fun roleToGender(role: DialogRole?): CharacterGender = when (role) {
        DialogRole.FEMALE -> CharacterGender.FEMALE
        DialogRole.MALE -> CharacterGender.MALE
        DialogRole.NARRATION, null -> CharacterGender.UNKNOWN
    }

    internal fun genderToVoice(gender: CharacterGender, hasAnchor: Boolean): DialogRole {
        if (!hasAnchor) return DialogRole.NARRATION
        return when (gender) {
            CharacterGender.FEMALE -> DialogRole.FEMALE
            CharacterGender.MALE -> DialogRole.MALE
            CharacterGender.UNKNOWN -> DialogRole.NARRATION
        }
    }

    /**
     * 增量式多窗聚类解码会话：
     * - 离线批评测调用：依次 `consumeWindow(...)` 全部窗口后调用 `finalizeCrossWindowMerges()` + `snapshot()`（与 Python `decode_scene_patched` 100% 顺序一致）；
     * - Android 端侧流式播报调用：设置 `mergeCrossWindowPerWindow = true`，每解码 1 个窗口立即刷新跨窗同名安全归并，
     *   让第 `w` 窗的新对白立刻继承前窗同名实体的锚点与性别，不阻塞等待整章末尾。
     */
    class IncrementalSession(
        private val quoteTexts: Map<Int, String>,
        private val sourceText: String,
        private val resolver: SpanResolver,
        private val config: Config = Config.STRICT_93,
        private val mergeCrossWindowPerWindow: Boolean = false,
        private val onAcceptedExplicit: ((qIdx: Int, resolved: ResolvedSpan, absStart: Int, absEnd: Int) -> Unit)? = null,
    ) {
        private class MutableCluster(
            val id: Int,
            val members: LinkedHashSet<Int>,
            val anchors: ArrayList<AnchorRecord>,
        )

        private class MutableQuoteState(
            val qIdx: Int,
            val type: Int,
            val narrationProb: Float,
            val sfxPunct: Boolean,
            val rawBestSpan: String?,
            val rawBestAbsStart: Int,
            val rawBestAbsEnd: Int,
            val margin: Float,
            val acceptedExplicit: Boolean,
            val rawSpan: String?,
            val rawSpanAbsStart: Int,
            val rawSpanAbsEnd: Int,
            var clusterId: Int?,
        )

        private data class CandidateClusterStat(
            val prob: Double,
            val marginOverDiag: Double,
            val lseScore: Double,
            val maxLogit: Double,
            val clusterId: Int,
        )

        private val quotes = LinkedHashMap<Int, MutableQuoteState>()
        private val clusters = LinkedHashMap<Int, MutableCluster>()
        private val quoteCluster = HashMap<Int, Int>()

        private fun summaryOf(cl: MutableCluster): ClusterSummary =
            computeClusterSummary(cl.id, cl.members.toList(), cl.anchors)

        private fun clusterNamesOf(cl: MutableCluster): Set<String> {
            val sum = summaryOf(cl)
            val base = LinkedHashSet<String>()
            base.addAll(sum.concreteNames)
            sum.canonical?.let { if (it.isNotEmpty()) base.add(it) }
            val names = LinkedHashSet<String>()
            for (nm in base) {
                names.add(nm)
                if (nm.length >= 3) names.add(nm.takeLast(2))
                for (al in resolver.aliasesOf(nm)) {
                    if (al.isNotEmpty()) names.add(al)
                }
            }
            return names
        }

        private fun guardMergeV2(ci: MutableCluster, cj: MutableCluster): Pair<Boolean, String> {
            val gi = summaryOf(ci)
            val gj = summaryOf(cj)
            val vi = gi.votes
            val vj = gj.votes
            val fi = (vi.tf + vi.pf) > 0
            val mi = (vi.tm + vi.pm) > 0
            val fj = (vj.tf + vj.pf) > 0
            val mj = (vj.tm + vj.pm) > 0
            val oppResolved = (gi.gender == CharacterGender.MALE && gj.gender == CharacterGender.FEMALE) ||
                (gi.gender == CharacterGender.FEMALE && gj.gender == CharacterGender.MALE)
            if ((fi && mj) || (fj && mi) || oppResolved) {
                return false to "cross_gender"
            }
            val ni = gi.concreteNames
            val nj = gj.concreteNames
            if (ni.isNotEmpty() && nj.isNotEmpty()) {
                val anyCompat = ni.any { a -> nj.any { b -> namesCompatible(a, b) } }
                if (!anyCompat) return false to "different_real_name"
            }
            val namesI = clusterNamesOf(ci)
            val namesJ = clusterNamesOf(cj)
            if (namesJ.isNotEmpty()) {
                for (m in ci.members) {
                    val txt = quoteTexts[m].orEmpty()
                    for (voc in extractVocatives(txt)) {
                        if (namesJ.any { nm -> vocMatchesName(voc, nm) }) {
                            return false to "self_vocative_ci_calls_cj:$m:$voc"
                        }
                    }
                }
            }
            if (namesI.isNotEmpty()) {
                for (m in cj.members) {
                    val txt = quoteTexts[m].orEmpty()
                    for (voc in extractVocatives(txt)) {
                        if (namesI.any { nm -> vocMatchesName(voc, nm) }) {
                            return false to "self_vocative_cj_calls_ci:$m:$voc"
                        }
                    }
                }
            }
            return true to "ok"
        }

        private fun mergeInto(targetId: Int, sourceId: Int) {
            if (targetId == sourceId) return
            val target = clusters[targetId] ?: return
            val source = clusters[sourceId] ?: return
            target.members.addAll(source.members)
            target.anchors.addAll(source.anchors)
            for (mq in source.members) {
                quoteCluster[mq] = targetId
                quotes[mq]?.clusterId = targetId
            }
            clusters.remove(sourceId)
        }

        /** 消费单个编码窗口与模型输出（端侧直接调用入口）。 */
        fun consumeEncodedWindow(
            window: SpeakerV5WindowEncoder.EncodedWindow,
            output: OnnxDialogClassifier.WindowOutput,
            sfxFlags: BooleanArray,
        ) {
            val kCount = window.k
            val rawQuotes = ArrayList<RawQuotePrediction>(kCount)
            for (k in 0 until kCount) {
                val decoded = SpeakerV5WindowEncoder.decodeBestSpan(
                    window = window,
                    k = k,
                    startLogits = output.startLogits[k],
                    endLogits = output.endLogits[k],
                )
                rawQuotes.add(
                    RawQuotePrediction(
                        qIdx = window.quoteQIdx[k],
                        narrationProb = output.narrationProbs[k],
                        isSfxPunct = k < sfxFlags.size && sfxFlags[k],
                        bestSpan = decoded.text,
                        absStart = decoded.absStart,
                        absEnd = decoded.absEnd,
                        margin = decoded.margin,
                    )
                )
            }
            consumeWindow(
                WindowPredictionInput(
                    windowIndex = window.windowIndex,
                    start = window.start,
                    end = window.end,
                    actualOverlap = window.actualOverlap,
                    quoteQIdx = window.quoteQIdx,
                    quotes = rawQuotes,
                    corefLogits = output.corefLogits,
                )
            )
        }

        /** 消费单个窗口原始预测，执行 Fix-1..5 + `compMargin` 决策。 */
        fun consumeWindow(w: WindowPredictionInput) {
            val kCount = w.quoteQIdx.size
            if (kCount == 0) return
            val predTypes = IntArray(kCount) { -1 }
            val temp = config.temperature.toDouble().let { if (it > 0.0) it else 1.0 }

            for (k in 0 until kCount) {
                val qIdx = w.quoteQIdx[k]
                val rq = w.quotes[k]
                if (w.windowIndex > 0 && k < w.actualOverlap && qIdx in quotes) {
                    predTypes[k] = quotes[qIdx]!!.type
                    continue
                }

                val isNarr = rq.isSfxPunct || rq.narrationProb >= config.narrTh
                val qText = quoteTexts[qIdx].orEmpty()
                var span: String? = null
                var absStart = -1
                var absEnd = -1
                var accepted = false
                if (!isNarr &&
                    rq.bestSpan != null &&
                    rq.margin >= config.marginTh &&
                    !isSelfVocativeMismatch(qText, rq.bestSpan)
                ) {
                    span = rq.bestSpan
                    absStart = rq.absStart
                    absEnd = rq.absEnd
                    accepted = true
                }
                predTypes[k] = if (isNarr) 1 else 0

                val state = MutableQuoteState(
                    qIdx = qIdx,
                    type = if (isNarr) 1 else 0,
                    narrationProb = rq.narrationProb,
                    sfxPunct = rq.isSfxPunct,
                    rawBestSpan = rq.bestSpan,
                    rawBestAbsStart = rq.absStart,
                    rawBestAbsEnd = rq.absEnd,
                    margin = rq.margin,
                    acceptedExplicit = accepted,
                    rawSpan = span,
                    rawSpanAbsStart = absStart,
                    rawSpanAbsEnd = absEnd,
                    clusterId = null,
                )

                var resolvedExplicit: ResolvedSpan? = null
                if (!isNarr) {
                    val cid = qIdx
                    val cl = MutableCluster(
                        id = cid,
                        members = LinkedHashSet<Int>().apply { add(qIdx) },
                        anchors = ArrayList(2),
                    )
                    if (accepted && span != null) {
                        val resSpan = resolver.resolve(span, sourceText, absStart)
                        resolvedExplicit = resSpan
                        cl.anchors.add(AnchorRecord(qIdx, span, absStart, absEnd, resSpan))
                        onAcceptedExplicit?.invoke(qIdx, resSpan, absStart, absEnd)
                    }
                    clusters[cid] = cl
                    quoteCluster[qIdx] = cid
                    state.clusterId = cid
                }
                quotes[qIdx] = state

                if (isNarr || k == 0) continue

                // Fix-4: 窗内同名显式实名锚点即时预合并（先于 Coref）
                if (config.useFix4 && accepted && resolvedExplicit != null &&
                    resolvedExplicit.isConcrete && !resolvedExplicit.isPronoun &&
                    !resolvedExplicit.canonical.isNullOrEmpty() && !resolvedExplicit.isGeneric
                ) {
                    val curCanon = resolvedExplicit.canonical
                    val ci0Id = quoteCluster[qIdx]
                    val ci0 = ci0Id?.let { clusters[it] }
                    if (ci0Id != null && ci0 != null) {
                        val priorQids = HashSet<Int>(k)
                        for (j in 0 until k) {
                            if (predTypes[j] == 0) priorQids.add(w.quoteQIdx[j])
                        }
                        val cands4 = ArrayList<Pair<Int, Int>>() // (latestMember, cjId)
                        for ((cjId, cj) in clusters) {
                            if (cjId == ci0Id) continue
                            if (cj.members.none { it in priorQids }) continue
                            val infj = summaryOf(cj)
                            if (infj.concreteNames.any { nm -> namesCompatible(nm, curCanon) }) {
                                val latest = cj.members.maxOrNull() ?: -1
                                cands4.add(latest to cjId)
                            }
                        }
                        cands4.sortByDescending { it.first }
                        var merged4 = false
                        for ((_, cjId) in cands4) {
                            val curCi = clusters[ci0Id] ?: break
                            val curCj = clusters[cjId] ?: continue
                            val (ok4, _) = guardMergeV2(curCi, curCj)
                            if (!ok4) continue
                            mergeInto(targetId = cjId, sourceId = ci0Id)
                            merged4 = true
                            break
                        }
                        if (merged4) continue
                    }
                }

                // 收集窗内先前合法对话行（j < k 且 predTypes[j] == 0）
                val priorDialog = ArrayList<Int>(k)
                for (j in 0 until k) {
                    if (predTypes[j] == 0) priorDialog.add(j)
                }
                if (priorDialog.isEmpty()) continue

                val rowRaw = w.corefLogits[k]
                val row = DoubleArray(kCount) { j -> rowRaw[j].toDouble() / temp }

                // 仅在合法列（priorDialog + self k）上做数值稳定 softmax
                var mx = row[k]
                for (j in priorDialog) if (row[j] > mx) mx = row[j]
                val ex = DoubleArray(kCount)
                var sumEx = 0.0
                for (j in priorDialog) {
                    val v = exp(row[j] - mx)
                    ex[j] = v
                    sumEx += v
                }
                val selfEx = exp(row[k] - mx)
                ex[k] = selfEx
                sumEx += selfEx
                if (sumEx <= 0.0) continue
                for (j in priorDialog) ex[j] /= sumEx
                ex[k] /= sumEx

                val groups = LinkedHashMap<Int, ArrayList<Int>>()
                for (j in priorDialog) {
                    val cj = quoteCluster[w.quoteQIdx[j]] ?: continue
                    groups.getOrPut(cj) { ArrayList(2) }.add(j)
                }

                val stats = ArrayList<CandidateClusterStat>(groups.size)
                for ((cj, js) in groups) {
                    var prob = 0.0
                    var maxLogit = Double.NEGATIVE_INFINITY
                    val logitList = ArrayList<Double>(js.size)
                    for (j in js) {
                        prob += ex[j]
                        val v = row[j]
                        if (v > maxLogit) maxLogit = v
                        logitList.add(v)
                    }
                    val lse = logSumExp(logitList)
                    stats.add(
                        CandidateClusterStat(
                            prob = prob,
                            marginOverDiag = lse - row[k],
                            lseScore = lse,
                            maxLogit = maxLogit,
                            clusterId = cj,
                        )
                    )
                }
                stats.sortWith(
                    compareByDescending<CandidateClusterStat> { it.prob }
                        .thenByDescending { it.marginOverDiag }
                )

                val c1 = stats.firstOrNull {
                    it.prob >= config.corefTh.toDouble() && it.marginOverDiag >= config.corefMargin.toDouble()
                } ?: continue

                // comp_margin：只检验 Top-1 胜出幅度，不过线保持单簇，严禁退选 C2。
                // 防孤岛雪崩分裂：若对手簇 R 无任何显式锚点且其单句最高 logit 严格弱于 c1（仅是同人连段独白被切碎的残片），
                // 不得将 R 视作“异人竞争者”卡死 c1；凡有显式锚点或单句最高 logit >= c1 的无锚点对手（真异人轮替）仍严格竞争。
                val othersAll = stats.filter { it.clusterId != c1.clusterId && it.prob > 0.0 }
                val compRivals = othersAll.filter { rival ->
                    val rivalAnchored = clusters[rival.clusterId]?.anchors?.isNotEmpty() == true
                    rivalAnchored || rival.maxLogit >= c1.maxLogit
                }
                val score2 = compRivals.maxOfOrNull { it.lseScore }
                val compMargin = config.compMargin
                if (compMargin != null && score2 != null) {
                    if (c1.lseScore - score2 < compMargin.toDouble()) continue
                }

                // Fix-5: 显式锚点句尝试回并到无锚点纯隐式簇（始终使用全量 othersAll 严格竞争）
                if (accepted) {
                    val target = clusters[c1.clusterId]
                    if (target != null && target.anchors.isEmpty()) {
                        val backScore2 = othersAll.maxOfOrNull { it.lseScore }
                        when (config.backAnchor) {
                            BackAnchorMode.OFF -> continue
                            BackAnchorMode.STRICT -> {
                                val compOk = backScore2 == null || (c1.lseScore - backScore2) >= 1.5
                                if (!(c1.prob >= 0.70 && c1.marginOverDiag >= 2.5 && compOk)) continue
                            }
                        }
                    }
                }

                val ciId = quoteCluster[qIdx] ?: continue
                if (ciId != c1.clusterId && ciId in clusters && c1.clusterId in clusters) {
                    val ci = clusters[ciId]!!
                    val cj = clusters[c1.clusterId]!!
                    val (allowedMerge, _) = guardMergeV2(ci, cj)
                    if (allowedMerge) {
                        mergeInto(targetId = c1.clusterId, sourceId = ciId)
                    }
                }
            }

            if (mergeCrossWindowPerWindow) {
                finalizeCrossWindowMerges()
            }
        }

        /** 跨窗同名实名安全归并（受 Fix-1/2/3 对称 `guardMergeV2` 全成员保护）。 */
        fun finalizeCrossWindowMerges() {
            while (true) {
                val nameToCids = LinkedHashMap<String, ArrayList<Int>>()
                for ((cid, cl) in clusters) {
                    val inf = summaryOf(cl)
                    for (nm in inf.concreteNames) {
                        if (nm.isNotEmpty()) {
                            nameToCids.getOrPut(nm) { ArrayList(2) }.add(cid)
                        }
                    }
                }
                var mergedAny = false
                outer@ for ((_, rawCids) in nameToCids) {
                    val cids = rawCids.filter { it in clusters }
                    for (i in cids.indices) {
                        for (j in (i + 1) until cids.size) {
                            val a = cids[i]
                            val b = cids[j]
                            val ca = clusters[a] ?: continue
                            val cb = clusters[b] ?: continue
                            val (ok, _) = guardMergeV2(ca, cb)
                            if (!ok) continue
                            mergeInto(targetId = a, sourceId = b)
                            mergedAny = true
                            break@outer
                        }
                    }
                }
                if (!mergedAny) break
            }
        }

        fun decisionFor(qIdx: Int): QuoteDecision? {
            val st = quotes[qIdx] ?: return null
            val cid = if (st.type == 0) quoteCluster[qIdx] else null
            val sum = cid?.let { clusters[it] }?.let { summaryOf(it) }
            val voice = if (st.type == 1) {
                DialogRole.NARRATION
            } else if (sum != null) {
                genderToVoice(sum.gender, sum.hasAnchor)
            } else {
                DialogRole.NARRATION
            }
            return QuoteDecision(
                qIdx = st.qIdx,
                type = st.type,
                narrationProb = st.narrationProb,
                sfxPunct = st.sfxPunct,
                rawBestSpan = st.rawBestSpan,
                rawBestAbsStart = st.rawBestAbsStart,
                rawBestAbsEnd = st.rawBestAbsEnd,
                margin = st.margin,
                acceptedExplicit = st.acceptedExplicit,
                rawSpan = st.rawSpan,
                rawSpanAbsStart = st.rawSpanAbsStart,
                rawSpanAbsEnd = st.rawSpanAbsEnd,
                clusterId = cid,
                clusterGender = sum?.gender ?: CharacterGender.UNKNOWN,
                clusterCanonical = sum?.canonical,
                clusterDisplay = sum?.display,
                predVoice = voice,
            )
        }

        fun snapshot(): SceneDecodeResult {
            val clMap = LinkedHashMap<Int, ClusterSummary>(clusters.size)
            for ((cid, cl) in clusters) {
                clMap[cid] = summaryOf(cl)
            }
            val qMap = LinkedHashMap<Int, QuoteDecision>(quotes.size)
            for ((qIdx, st) in quotes) {
                val cid = if (st.type == 0) quoteCluster[qIdx] else null
                val sum = cid?.let { clMap[it] }
                val voice = if (st.type == 1) {
                    DialogRole.NARRATION
                } else if (sum != null) {
                    genderToVoice(sum.gender, sum.hasAnchor)
                } else {
                    DialogRole.NARRATION
                }
                qMap[qIdx] = QuoteDecision(
                    qIdx = st.qIdx,
                    type = st.type,
                    narrationProb = st.narrationProb,
                    sfxPunct = st.sfxPunct,
                    rawBestSpan = st.rawBestSpan,
                    rawBestAbsStart = st.rawBestAbsStart,
                    rawBestAbsEnd = st.rawBestAbsEnd,
                    margin = st.margin,
                    acceptedExplicit = st.acceptedExplicit,
                    rawSpan = st.rawSpan,
                    rawSpanAbsStart = st.rawSpanAbsStart,
                    rawSpanAbsEnd = st.rawSpanAbsEnd,
                    clusterId = cid,
                    clusterGender = sum?.gender ?: CharacterGender.UNKNOWN,
                    clusterCanonical = sum?.canonical,
                    clusterDisplay = sum?.display,
                    predVoice = voice,
                )
            }
            return SceneDecodeResult(quotes = qMap, clusters = clMap)
        }
    }

    /** 整章批解码入口（1:1 对齐 Python `decode_scene_patched`）。 */
    fun decodeScene(
        quoteTexts: Map<Int, String>,
        sourceText: String,
        windows: List<WindowPredictionInput>,
        resolver: SpanResolver,
        config: Config = Config.STRICT_93,
    ): SceneDecodeResult {
        val session = IncrementalSession(
            quoteTexts = quoteTexts,
            sourceText = sourceText,
            resolver = resolver,
            config = config,
            mergeCrossWindowPerWindow = false,
        )
        for (w in windows) {
            session.consumeWindow(w)
        }
        session.finalizeCrossWindowMerges()
        return session.snapshot()
    }
}
