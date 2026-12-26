package com.github.maplesukid.lreader.hearbook.audio

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/**
 * 端侧 `gender.int8.onnx`（marker 条件模型）的输入编码、Round 2 校准单句打分与保守先验词表：
 * - 输入布局：`[CLS] + prevTokens + [unused3](3) + targetTokens + [unused4](4) + nextTokens + [SEP]`
 * - `MAX_SEQ_LEN = 224`；上下文裁剪时保留紧邻 target 的最近 token；
 * - 输出标签：`0=UNKNOWN, 1=MALE, 2=FEMALE`。
 */
internal object GenderScorer {

    const val MAX_SEQ_LEN = 224
    const val MAX_CONTEXT_CHARS = 150
    const val LABEL_UNKNOWN = 0
    const val LABEL_MALE = 1
    const val LABEL_FEMALE = 2

    private const val SENTENCE_BOUND_CHARS = "。！？!?…\n"

    /** Phase 0 验证过的 12 个强性别线索词（先剔除目标名自身与复数/泛指词后再匹配） */
    val STRONG_CLUE_WORDS: List<String> = listOf(
        "她", "他", "小姐", "姑娘", "少女", "少年", "先生", "哥", "姐", "叔", "姨", "夫人",
    )

    private val NON_SINGULAR_PRONOUN_WORDS: List<String> = listOf("她们", "他们", "其他", "其她")

    data class TargetedMention(
        val chapterIndex: Int,
        val prevCtx: String,
        val target: String,
        val nextCtx: String,
        val isStrong: Boolean,
    )

    // A1-Clean-Drop（103.0 MB）dev 标定参数（6 本真书 N=20/N=30 实测 40/40，prior_weight = 0.0）
    const val TEMPERATURE = 1.2f
    const val T_UNKNOWN_SKIP = 0.65f
    const val T_EVIDENCE_MIN = 0.35f
    const val CLIP_C = 2.0f
    const val T_DECIDE = 0.2f
    private const val EPS = 1e-6

    // 全书 3 桶定向采样强共识早停阈值（须已交错覆盖前/中/后 3 桶）：
    // - 零反对票：至少 10 条有效高置信推理、effSum >= 8.0、|scoreSum| >= 12.0；
    // - 极少噪音票：至少 12 条有效高置信推理且净差比 |F-M|/(F+M) >= 0.85（≈92.5%+ 单边压倒性共识）；
    // - 摇摆/低证据角色绝不触发早停，跑满全部采样样本保证精度。
    internal const val EARLY_STOP_MIN_VALID = 10
    internal const val EARLY_STOP_MIN_VALID_WITH_NOISE = 12
    internal const val EARLY_STOP_MIN_EFF = 8.0f
    internal const val EARLY_STOP_MIN_ABS_SCORE = 12.0f
    internal const val EARLY_STOP_MIN_NET_MARGIN = 0.85f

    /** Round 2 扩展的显式称谓/自称先验词表（用于模型给出 UNKNOWN 时的保守兜底救援） */
    val FEMALE_PRIOR: List<String> = listOf(
        "姑娘", "小姐", "夫人", "娘子", "仙子", "郡主", "公主", "女侠", "师姐", "师妹",
        "丫鬟", "侍女", "丫头", "娘娘", "贵妃", "女皇", "皇后", "太后", "王妃", "姐姐",
        "妹妹", "少女", "女子", "女人", "妇人", "美女", "美人", "本小姐", "本姑娘", "本宫",
        "老娘", "妾身", "奴家", "小女子", "姑奶奶",
    )

    val MALE_PRIOR: List<String> = listOf(
        "公子", "少爷", "王爷", "陛下", "皇帝", "先生", "老头", "大叔", "汉子", "男子",
        "少年", "青年", "将军", "大人", "殿下", "世子", "太子", "兄台", "师父", "师尊",
        "师叔", "师兄", "师弟", "本王", "本座", "老夫", "老子", "本大爷", "本少", "本尊",
        "贫道", "贫僧", "在下",
    )

    /**
     * 开源严格性别称谓词表（来源：词林扩展版 `=` 行 + OpenHowNet 交叉复核，仅自用测试）：
     * - 仅允许用于完整词条精确匹配（如 `name.trim()`），严禁在句子里做无边界子串匹配，
     *   防止“老婆/女儿/大爷/老公/丈夫/男人/太太”污染句中另一位说话人的性别；
     * - 下面 7 个集合/抽象词做性别先验没问题，但不能作为单人角色名，故在运行时词表中剔除（文件原样保留便于审计）。
     */
    private val NON_SINGLETON_TITLE_WORDS: Set<String> = linkedSetOf(
        "娘子军", "妻妾", "娘儿们", "妇女", "女性", "家庭妇女", "男人家",
    )
    private const val FEMALE_TITLES_ASSET = "gender_titles_female.txt"
    private const val MALE_TITLES_ASSET = "gender_titles_male.txt"

    @Volatile
    private var femaleTitlesOverride: Set<String>? = null
    @Volatile
    private var maleTitlesOverride: Set<String>? = null

    private val bundledFemaleTitles: Set<String> by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        filterStrictSingleTitles(BundledLexiconLoader.loadWords(FEMALE_TITLES_ASSET))
    }
    private val bundledMaleTitles: Set<String> by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        filterStrictSingleTitles(BundledLexiconLoader.loadWords(MALE_TITLES_ASSET))
    }
    private val loadedFemaleTitles: Set<String> get() = femaleTitlesOverride ?: bundledFemaleTitles
    private val loadedMaleTitles: Set<String> get() = maleTitlesOverride ?: bundledMaleTitles

    internal fun filterStrictSingleTitles(raw: Set<String>): Set<String> =
        raw.filter { it.length >= 2 && it !in NON_SINGLETON_TITLE_WORDS }.toSet()

    /** 只读访问运行时实际生效的严格称谓集合（已过滤集合/抽象词），供测试与诊断核验 */
    internal val runtimeFemaleTitles: Set<String> get() = loadedFemaleTitles
    internal val runtimeMaleTitles: Set<String> get() = loadedMaleTitles

    /** 仅用于纯 JVM 单测显式注入词表；传 null 恢复生产默认加载 */
    internal fun setStrictTitlesForTest(female: Set<String>?, male: Set<String>?) {
        femaleTitlesOverride = female?.let(::filterStrictSingleTitles)
        maleTitlesOverride = male?.let(::filterStrictSingleTitles)
    }

    data class EncodedGenderInput(
        val inputIds: LongArray,
        val attentionMask: LongArray,
        val markerPositions: LongArray,
    )

    data class EvidenceDelta(
        val skipped: Boolean,
        val scoreDelta: Float,
        val effWeight: Float,
        val pUnknown: Float,
        val pMale: Float,
        val pFemale: Float,
    )

    /** 构造与 Python 训练/golden_vectors 完全一致的 `[CLS] prev [unused3] target [unused4] next [SEP]` 编码 */
    fun encodeMention(
        wordPiece: WordPieceTokenizer,
        prevCtx: String,
        target: String,
        nextCtx: String,
    ): EncodedGenderInput {
        val clsId = wordPiece.specialTokenId("[CLS]", 101).toLong()
        val sepId = wordPiece.specialTokenId("[SEP]", 102).toLong()
        val unused3Id = wordPiece.specialTokenId("[unused3]", 3).toLong()
        val unused4Id = wordPiece.specialTokenId("[unused4]", 4).toLong()

        val prevClean = WordPieceTokenizer.normalizeQuotes(WordPieceTokenizer.sanitize(prevCtx))
        val targetClean = WordPieceTokenizer.normalizeQuotes(WordPieceTokenizer.sanitize(target))
        val nextClean = WordPieceTokenizer.normalizeQuotes(WordPieceTokenizer.sanitize(nextCtx))

        val rawPrev = wordPiece.tokenizeSegment(prevClean)
        val rawTarget = wordPiece.tokenizeSegment(targetClean)
        val rawNext = wordPiece.tokenizeSegment(nextClean)

        val maxTarget = MAX_SEQ_LEN - 4
        val targetToks = if (rawTarget.size > maxTarget) rawTarget.subList(0, maxTarget) else rawTarget
        val budget = (MAX_SEQ_LEN - 4 - targetToks.size).coerceAtLeast(0)

        var prevCap = budget / 2
        var nextCap = budget - prevCap
        if (rawPrev.size < prevCap) {
            nextCap = (nextCap + (prevCap - rawPrev.size)).coerceAtMost(rawNext.size)
            prevCap = rawPrev.size
        } else if (rawNext.size < nextCap) {
            prevCap = (prevCap + (nextCap - rawNext.size)).coerceAtMost(rawPrev.size)
            nextCap = rawNext.size
        } else {
            prevCap = prevCap.coerceAtMost(rawPrev.size)
            nextCap = nextCap.coerceAtMost(rawNext.size)
        }

        val prevToks = if (rawPrev.size > prevCap) rawPrev.subList(rawPrev.size - prevCap, rawPrev.size) else rawPrev
        val nextToks = if (rawNext.size > nextCap) rawNext.subList(0, nextCap) else rawNext

        val total = 4 + prevToks.size + targetToks.size + nextToks.size
        val ids = LongArray(total)
        val mask = LongArray(total) { 1L }
        var p = 0
        ids[p++] = clsId
        for (id in prevToks) ids[p++] = id.toLong()
        val pos3 = p.toLong()
        ids[p++] = unused3Id
        for (id in targetToks) ids[p++] = id.toLong()
        val pos4 = p.toLong()
        ids[p++] = unused4Id
        for (id in nextToks) ids[p++] = id.toLong()
        ids[p] = sepId

        return EncodedGenderInput(
            inputIds = ids,
            attentionMask = mask,
            markerPositions = longArrayOf(pos3, pos4),
        )
    }

    /** 按 Round 2 校准参数把单条 `gender_logits [3]` 转为有界对数几率增量 */
    fun scoreLogits(logits: FloatArray): EvidenceDelta {
        if (logits.size < 3) {
            return EvidenceDelta(skipped = true, scoreDelta = 0f, effWeight = 0f, pUnknown = 1f, pMale = 0f, pFemale = 0f)
        }
        val t = TEMPERATURE.toDouble()
        val l0 = logits[0].toDouble() / t
        val l1 = logits[1].toDouble() / t
        val l2 = logits[2].toDouble() / t
        val maxL = maxOf(l0, maxOf(l1, l2))
        val e0 = exp(l0 - maxL)
        val e1 = exp(l1 - maxL)
        val e2 = exp(l2 - maxL)
        val sum = (e0 + e1 + e2).coerceAtLeast(1e-12)
        val pU = (e0 / sum).toFloat()
        val pM = (e1 / sum).toFloat()
        val pF = (e2 / sum).toFloat()

        if (pU >= T_UNKNOWN_SKIP || maxOf(pM, pF) < T_EVIDENCE_MIN) {
            return EvidenceDelta(skipped = true, scoreDelta = 0f, effWeight = 0f, pUnknown = pU, pMale = pM, pFemale = pF)
        }
        val rawLogRatio = ln((pF.toDouble() + EPS) / (pM.toDouble() + EPS))
        val clipped = rawLogRatio.coerceIn(-CLIP_C.toDouble(), CLIP_C.toDouble())
        val eff = (1f - pU).coerceIn(0f, 1f)
        val delta = (clipped * eff.toDouble()).toFloat()
        return EvidenceDelta(skipped = false, scoreDelta = delta, effWeight = eff, pUnknown = pU, pMale = pM, pFemale = pF)
    }

    /**
     * 按句界向相邻句扩展，最多各保留 [maxChars] 个字符；若目标所在单句片段本身超长，则紧邻目标硬截断。
     * 与训练及 Phase 0 评估口径严格一致。
     */
    fun extractSentenceBoundContext(
        text: String,
        start: Int,
        end: Int,
        maxChars: Int = MAX_CONTEXT_CHARS,
    ): Pair<String, String> {
        val len = text.length
        val s = start.coerceIn(0, len)
        val e = end.coerceIn(s, len)
        val cap = maxChars.coerceAtLeast(0)

        val floor = (s - cap).coerceAtLeast(0)
        val prevStart = if (floor == 0) {
            0
        } else {
            var bestCut = -1
            for (i in s - 1 downTo floor) {
                if (text[i] in SENTENCE_BOUND_CHARS && i + 1 < s) {
                    bestCut = i + 1
                }
            }
            if (bestCut >= 0) bestCut else floor
        }

        val ceil = (e + cap).coerceAtMost(len)
        val nextEnd = if (ceil == len) {
            len
        } else {
            var bestEnd = -1
            for (i in e until ceil) {
                if (text[i] in SENTENCE_BOUND_CHARS && i + 1 > e) {
                    bestEnd = i + 1
                }
            }
            if (bestEnd >= 0) bestEnd else ceil
        }

        return text.substring(prevStart, s) to text.substring(e, nextEnd)
    }

    /** 定位 [pos] 所在句子的 `[sentStart, sentEnd)`（句界为 `。！？!?…\n`） */
    fun sentenceBoundsAt(text: String, pos: Int, endPos: Int = pos): Pair<Int, Int> {
        val len = text.length
        val p = pos.coerceIn(0, len)
        val e = endPos.coerceIn(p, len)
        var sStart = p
        while (sStart > 0 && text[sStart - 1] !in SENTENCE_BOUND_CHARS) sStart--
        var sEnd = e
        while (sEnd < len && text[sEnd] !in SENTENCE_BOUND_CHARS) sEnd++
        if (sEnd < len && text[sEnd] in SENTENCE_BOUND_CHARS) sEnd++
        return sStart to sEnd
    }

    /** 移除目标名自身及复数/泛指代词后，检查句内是否包含强性别线索词（避免“阿宝叔”自触发） */
    fun hasStrongClue(sentenceText: String, targetName: String): Boolean {
        if (sentenceText.isBlank()) return false
        var cleaned = if (targetName.isNotEmpty()) sentenceText.replace(targetName, "") else sentenceText
        if (cleaned.isBlank()) return false
        for (w in NON_SINGULAR_PRONOUN_WORDS) {
            if (w in cleaned) cleaned = cleaned.replace(w, "")
        }
        if (cleaned.isBlank()) return false
        // 仅使用精调的 12 个强线索词，严禁并入 gender_titles_*.txt 做无边界子串匹配
        return STRONG_CLUE_WORDS.any { it in cleaned }
    }

    private data class MentionCandidate(
        val chapterIndex: Int,
        val chapterPos: Int,
        val charStart: Int,
        val globalPos: Long,
        val isStrong: Boolean,
    )

    private fun <T> pickEvenly(src: List<T>, k: Int): List<T> {
        if (k <= 0 || src.isEmpty()) return emptyList()
        if (src.size <= k) return src
        val out = ArrayList<T>(k)
        for (j in 0 until k) {
            val idx = (((j + 0.5) * src.size) / k).toInt().coerceIn(0, src.lastIndex)
            out.add(src[idx])
        }
        return out
    }

    /**
     * 按 Phase 0 4b 确定性规则为单个角色做全书 3 桶定向抽样：
     * 1. 纯字符串 `indexOf` 扫全书并按 `(chapterIndex, sentStart)` 句去重（每句只取首次出现）；
     * 2. 去名后用强线索词标出 strong 候选；
     * 3. 按全书字符位置分前/中/后 3 桶（配额 `ceil(N/3), ceil((N-1)/3), floor(N/3)`）；
     * 4. 每桶 strong 优先等距选、不足再非 strong 等距补；仍不足则从全书未选池按同样优先级补齐；
     * 5. 仅对最终选中的 <=[targetCount] 条提取句界 <=[maxCtxChars] 字上下文。
     */
    fun sampleTargetedMentions(
        chapters: List<Pair<Int, String>>,
        targetName: String,
        targetCount: Int = 30,
        maxCtxChars: Int = MAX_CONTEXT_CHARS,
    ): List<TargetedMention> {
        if (targetName.isBlank() || chapters.isEmpty() || targetCount <= 0) return emptyList()
        val totalChars = chapters.sumOf { it.second.length.toLong() }
        if (totalChars <= 0L) return emptyList()

        val candidates = ArrayList<MentionCandidate>(64)
        var chapterBase = 0L
        for (posIdx in chapters.indices) {
            val (chIdx, text) = chapters[posIdx]
            if (text.isNotEmpty()) {
                val seenSentStarts = HashSet<Int>()
                var from = 0
                while (from < text.length) {
                    val found = text.indexOf(targetName, from)
                    if (found < 0) break
                    val foundEnd = found + targetName.length
                    val (sentStart, sentEnd) = sentenceBoundsAt(text, found, foundEnd)
                    if (seenSentStarts.add(sentStart)) {
                        val sent = text.substring(sentStart, sentEnd)
                        val isStrong = hasStrongClue(sent, targetName)
                        candidates.add(
                            MentionCandidate(
                                chapterIndex = chIdx,
                                chapterPos = posIdx,
                                charStart = found,
                                globalPos = chapterBase + found,
                                isStrong = isStrong,
                            )
                        )
                    }
                    from = foundEnd
                }
                chapterBase += text.length
            }
        }
        if (candidates.isEmpty()) return emptyList()
        if (candidates.size <= targetCount) {
            return candidates.map { c ->
                val text = chapters[c.chapterPos].second
                val (prev, next) = extractSentenceBoundContext(text, c.charStart, c.charStart + targetName.length, maxCtxChars)
                TargetedMention(c.chapterIndex, prev, targetName, next, c.isStrong)
            }
        }

        val buckets = Array(3) { ArrayList<Int>() }
        for (i in candidates.indices) {
            val b = ((candidates[i].globalPos * 3L) / totalChars).toInt().coerceIn(0, 2)
            buckets[b].add(i)
        }
        val quotas = intArrayOf((targetCount + 2) / 3, (targetCount + 1) / 3, targetCount / 3)
        val pickedSet = LinkedHashSet<Int>(targetCount)

        for (b in 0..2) {
            val q = quotas[b]
            if (q <= 0 || buckets[b].isEmpty()) continue
            val strong = buckets[b].filter { candidates[it].isStrong }
            val chosen = pickEvenly(strong, q)
            pickedSet.addAll(chosen)
            val rem = q - chosen.size
            if (rem > 0) {
                val weak = buckets[b].filter { !candidates[it].isStrong }
                pickedSet.addAll(pickEvenly(weak, rem))
            }
        }
        if (pickedSet.size < targetCount) {
            val remStrong = candidates.indices.filter { it !in pickedSet && candidates[it].isStrong }
            pickedSet.addAll(pickEvenly(remStrong, targetCount - pickedSet.size))
        }
        if (pickedSet.size < targetCount) {
            val remWeak = candidates.indices.filter { it !in pickedSet && !candidates[it].isStrong }
            pickedSet.addAll(pickEvenly(remWeak, targetCount - pickedSet.size))
        }

        return pickedSet.sorted().map { idx ->
            val c = candidates[idx]
            val text = chapters[c.chapterPos].second
            val (prev, next) = extractSentenceBoundContext(text, c.charStart, c.charStart + targetName.length, maxCtxChars)
            TargetedMention(c.chapterIndex, prev, targetName, next, c.isStrong)
        }
    }

    /**
     * 轻量两遍流式全书 3 桶定向抽样（与 Phase 0 4b / [sampleTargetedMentions] 严格同口径，同时保持单章内存峰值）：
     * 1. 第一遍逐章读盘，仅统计 `totalChars` 与各角色命中的轻量坐标 `(chapterIndex, charStart, globalPos, isStrong)`，不驻留原文与窗口字符串；
     * 2. 按精确 `globalPos * 3 / totalChars` 分前/中/后 3 桶，strong 优先等距抽样并按同样优先级补齐至 [targetCount]；
     * 3. 第二遍仅重读被最终样本命中的少数章节（每章至多一次），提取句界 <=[maxCtxChars] 字上下文。
     */
    suspend fun sampleTargetedMentionsStreaming(
        chapterCount: Int,
        readChapter: suspend (Int) -> String?,
        targetNames: List<String>,
        targetCount: Int = 30,
        maxCtxChars: Int = MAX_CONTEXT_CHARS,
        shouldPause: () -> Boolean = { false },
        readChapterBatch: (suspend (List<Int>) -> Map<Int, String>)? = null,
        batchSize: Int = 64,
        awaitForegroundIdle: (suspend () -> Boolean)? = null,
    ): Map<String, List<TargetedMention>> {
        val names = targetNames.filter { it.isNotBlank() }.distinct()
        if (chapterCount <= 0 || names.isEmpty() || targetCount <= 0) return emptyMap()

        val candidatesBySpeaker = HashMap<String, ArrayList<MentionCandidate>>(names.size)
        for (name in names) {
            candidatesBySpeaker[name] = ArrayList(64)
        }

        // Pass 1: 顺序分批扫盘，仅保留轻量坐标
        var totalChars = 0L
        fun scanChapterText(chIdx: Int, text: String?) {
            if (text.isNullOrEmpty()) return
            val chapterBase = totalChars
            for (name in names) {
                val seenSentStarts = HashSet<Int>()
                var from = 0
                while (from < text.length) {
                    val found = text.indexOf(name, from)
                    if (found < 0) break
                    val foundEnd = found + name.length
                    val (sentStart, sentEnd) = sentenceBoundsAt(text, found, foundEnd)
                    if (seenSentStarts.add(sentStart)) {
                        val sent = text.substring(sentStart, sentEnd)
                        val isStrong = hasStrongClue(sent, name)
                        candidatesBySpeaker[name]!!.add(
                            MentionCandidate(
                                chapterIndex = chIdx,
                                chapterPos = chIdx,
                                charStart = found,
                                globalPos = chapterBase + found,
                                isStrong = isStrong,
                            )
                        )
                    }
                    from = foundEnd
                }
            }
            totalChars += text.length
        }

        if (readChapterBatch != null) {
            val step = batchSize.coerceAtLeast(1)
            var startIdx = 0
            while (startIdx < chapterCount) {
                if (shouldPause()) return emptyMap()
                if (awaitForegroundIdle != null && !awaitForegroundIdle()) return emptyMap()
                val endIdx = minOf(startIdx + step, chapterCount)
                val batchMap = readChapterBatch((startIdx until endIdx).toList())
                for (chIdx in startIdx until endIdx) {
                    if (shouldPause()) return emptyMap()
                    scanChapterText(chIdx, batchMap[chIdx])
                }
                startIdx = endIdx
            }
        } else {
            for (chIdx in 0 until chapterCount) {
                if (shouldPause()) return emptyMap()
                if (chIdx % 16 == 0 && awaitForegroundIdle != null && !awaitForegroundIdle()) return emptyMap()
                scanChapterText(chIdx, readChapter(chIdx))
            }
        }

        if (totalChars <= 0L) {
            return names.associateWith { emptyList() }
        }

        // Exact Phase 0 4b 3-bucket selection using true totalChars
        val quotas = intArrayOf((targetCount + 2) / 3, (targetCount + 1) / 3, targetCount / 3)
        val pickedBySpeaker = LinkedHashMap<String, List<MentionCandidate>>(names.size)
        val neededChapters = HashMap<Int, ArrayList<Pair<String, MentionCandidate>>>()

        for (name in names) {
            val candidates = candidatesBySpeaker[name]!!
            if (candidates.isEmpty()) {
                pickedBySpeaker[name] = emptyList()
                continue
            }
            val selected = if (candidates.size <= targetCount) {
                candidates
            } else {
                val buckets = Array(3) { ArrayList<Int>() }
                for (i in candidates.indices) {
                    val b = ((candidates[i].globalPos * 3L) / totalChars).toInt().coerceIn(0, 2)
                    buckets[b].add(i)
                }
                val pickedSet = LinkedHashSet<Int>(targetCount)
                for (b in 0..2) {
                    val q = quotas[b]
                    if (q <= 0 || buckets[b].isEmpty()) continue
                    val strong = buckets[b].filter { candidates[it].isStrong }
                    val chosen = pickEvenly(strong, q)
                    pickedSet.addAll(chosen)
                    val rem = q - chosen.size
                    if (rem > 0) {
                        val weak = buckets[b].filter { !candidates[it].isStrong }
                        pickedSet.addAll(pickEvenly(weak, rem))
                    }
                }
                if (pickedSet.size < targetCount) {
                    val remStrong = candidates.indices.filter { it !in pickedSet && candidates[it].isStrong }
                    pickedSet.addAll(pickEvenly(remStrong, targetCount - pickedSet.size))
                }
                if (pickedSet.size < targetCount) {
                    val remWeak = candidates.indices.filter { it !in pickedSet && !candidates[it].isStrong }
                    pickedSet.addAll(pickEvenly(remWeak, targetCount - pickedSet.size))
                }
                pickedSet.sorted().map { candidates[it] }
            }
            pickedBySpeaker[name] = selected
            for (c in selected) {
                neededChapters.getOrPut(c.chapterIndex) { ArrayList() }.add(name to c)
            }
        }

        // Pass 2: 仅重读命中的少数章节（每章至多一次），提取句界上下文
        val outBySpeaker = LinkedHashMap<String, ArrayList<Pair<Long, TargetedMention>>>(names.size)
        for (name in names) {
            outBySpeaker[name] = ArrayList(pickedBySpeaker[name]!!.size)
        }
        val sortedNeeded = neededChapters.keys.sorted()
        if (readChapterBatch != null) {
            val step = batchSize.coerceAtLeast(1)
            for (chunk in sortedNeeded.chunked(step)) {
                if (shouldPause()) return emptyMap()
                if (awaitForegroundIdle != null && !awaitForegroundIdle()) return emptyMap()
                val batchMap = readChapterBatch(chunk)
                for (chIdx in chunk) {
                    if (shouldPause()) return emptyMap()
                    val text = batchMap[chIdx]
                    if (text.isNullOrEmpty()) continue
                    for ((name, c) in neededChapters[chIdx]!!) {
                        val (prev, next) = extractSentenceBoundContext(text, c.charStart, c.charStart + name.length, maxCtxChars)
                        outBySpeaker[name]!!.add(c.globalPos to TargetedMention(chIdx, prev, name, next, c.isStrong))
                    }
                }
            }
        } else {
            for (chIdx in sortedNeeded) {
                if (shouldPause()) return emptyMap()
                val text = readChapter(chIdx)
                if (text.isNullOrEmpty()) continue
                for ((name, c) in neededChapters[chIdx]!!) {
                    val (prev, next) = extractSentenceBoundContext(text, c.charStart, c.charStart + name.length, maxCtxChars)
                    outBySpeaker[name]!!.add(c.globalPos to TargetedMention(chIdx, prev, name, next, c.isStrong))
                }
            }
        }

        val result = LinkedHashMap<String, List<TargetedMention>>(names.size)
        for (name in names) {
            result[name] = outBySpeaker[name]!!.sortedBy { it.first }.map { it.second }
        }
        return result
    }

    /**
     * 将按全书位置升序排列的样本划分为前/中/后 3 段并轮转交错重排，
     * 使前 9–12 次推理即已均匀覆盖全书前、中、后 3 桶，配合 [hasEarlyStopConsensus] 在压倒性单边共识下安全早停。
     */
    internal fun <T> interleaveThreeBuckets(items: List<T>): List<T> {
        val n = items.size
        if (n <= 3) return items
        val b0End = (n + 2) / 3
        val b1End = b0End + (n + 1) / 3
        val b0 = items.subList(0, b0End)
        val b1 = items.subList(b0End, b1End)
        val b2 = items.subList(b1End, n)
        val maxLen = maxOf(b0.size, maxOf(b1.size, b2.size))
        val out = ArrayList<T>(n)
        for (i in 0 until maxLen) {
            if (i < b0.size) out.add(b0[i])
            if (i < b1.size) out.add(b1[i])
            if (i < b2.size) out.add(b2[i])
        }
        return out
    }

    /**
     * 判断经 3 桶交错推理后的累积证据是否已达成压倒性单边共识，可安全早停省去剩余重复推理。
     */
    internal fun hasEarlyStopConsensus(
        validCount: Int,
        scoreSum: Float,
        effSum: Float,
        femaleVotes: Int,
        maleVotes: Int,
    ): Boolean {
        if (validCount < EARLY_STOP_MIN_VALID) return false
        if (effSum < EARLY_STOP_MIN_EFF || abs(scoreSum) < EARLY_STOP_MIN_ABS_SCORE) return false
        val totalVotes = femaleVotes + maleVotes
        if (totalVotes < EARLY_STOP_MIN_VALID) return false
        if (minOf(femaleVotes, maleVotes) == 0) return true
        if (validCount < EARLY_STOP_MIN_VALID_WITH_NOISE) return false
        val netMargin = abs(femaleVotes - maleVotes).toFloat() / totalVotes.toFloat()
        return netMargin >= EARLY_STOP_MIN_NET_MARGIN
    }

    /** 按聚合后的 scoreSum / effSum 给出三态结果 */
    fun decideGender(scoreSum: Float, effSum: Float, minEff: Float = 0f): CharacterGender {
        if (effSum < minEff || effSum <= 0f) return CharacterGender.UNKNOWN
        if (abs(scoreSum) < T_DECIDE) return CharacterGender.UNKNOWN
        return if (scoreSum > 0f) CharacterGender.FEMALE else CharacterGender.MALE
    }

    /**
     * 计算文本命中的显式称谓/自称先验分值（限制在 [-2, +2]，正为女、负为男）：
     * - 内置精调自称/称谓表保持原有口径；
     * - 开源严格词表（`gender_titles_*.txt`）仅当完整词条 `text.trim()` 精确命中时计分，严禁在句子中做子串扫描。
     */
    fun priorScoreText(text: String): Float {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed in NON_SINGLETON_TITLE_WORDS) return 0f
        var f = 0
        for (w in FEMALE_PRIOR) if (trimmed.contains(w)) f++
        if (f == 0 && trimmed in loadedFemaleTitles) f++
        var m = 0
        for (w in MALE_PRIOR) if (trimmed.contains(w)) m++
        if (m == 0 && trimmed in loadedMaleTitles) m++
        return (f - m).toFloat().coerceIn(-2f, 2f)
    }
}
