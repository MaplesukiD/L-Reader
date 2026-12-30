package com.github.maplesukid.lreader.hearbook.audio

import com.github.maplesukid.lreader.core.data.HearBookLog
import com.github.maplesukid.lreader.core.data.TxtParser
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.DialogRole
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.DialogSpan
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.ScriptPiece
import com.github.maplesukid.tts.local.OnnxDialogClassifier
import java.io.File
import java.util.Locale

/**
 * 端侧 Speaker v5.4 多句联合窗口预测器接口（供 [OnnxDialogClassifier] 或单测 Mock 实现）。
 */
internal interface DialogWindowPredictor {
    fun predictWindow(window: SpeakerV5WindowEncoder.EncodedWindow): OnnxDialogClassifier.WindowOutput?
}

/**
 * 剧本角色解析策略接口：
 * - [RuleDialogScriptEngine]：无状态内置规则引擎（兜底结构切段与离线规则）；
 * - [BookRuleDialogScriptEngine]：未下载模型包时默认使用，复用整书 [BookCharacterGenderStore]；
 * - [SpeakerV5DialogScriptEngine]：下载模型包后自动切换，采用 Speaker v5.4 动态多句滑窗联合 Span + Coref 聚类。
 */
internal interface DialogScriptEngine {
    /** 整章加载时的预处理钩子（构建整章完整引号索引与动态窗口，0 次 ONNX 推理） */
    fun prepareChapter(chapterKey: String, allSentences: List<String>, rawChapterText: String = "") {}

    /** 是否需要对整本书做一次性跨章角色表预热 */
    fun needsBookWarmup(bookId: String): Boolean = false

    /** 一次性预热整书角色性别表（按章去重，不重复计票） */
    fun warmupBook(bookId: String, chapters: List<Pair<String, String>>) {}

    /** 从磁盘加载整书角色性别表缓存，命中且已预热返回 true */
    fun loadBookCharacterCache(bookId: String, file: File, expectedModelPackId: String = ""): Boolean = false

    /** 将整书角色性别表落盘 */
    fun saveBookCharacterCache(bookId: String, file: File) {}

    /** 角色性别表被用户手动修改或后台扫描更新后，失效该书内存中的角色解析缓存（不动磁盘旧音频） */
    fun invalidateBookCache(bookId: String) {}

    fun parseGroup(
        chapterKey: String,
        cleanedSentences: List<String>,
        maxSegChars: Int,
        multiRoleEnabled: Boolean,
        dualGender: Boolean,
        groupStartSentenceIndex: Int = -1,
        splitFn: (String, Int) -> List<String>,
    ): List<ScriptPiece>
}

/**
 * 默认无状态规则策略（同时作为兜底切段器被其他策略复用）。
 */
internal object RuleDialogScriptEngine : DialogScriptEngine {
    override fun parseGroup(
        chapterKey: String,
        cleanedSentences: List<String>,
        maxSegChars: Int,
        multiRoleEnabled: Boolean,
        dualGender: Boolean,
        groupStartSentenceIndex: Int,
        splitFn: (String, Int) -> List<String>,
    ): List<ScriptPiece> = DialogScriptParser.parseGroup(
        cleanedSentences = cleanedSentences,
        maxSegChars = maxSegChars,
        multiRoleEnabled = multiRoleEnabled,
        dualGender = dualGender,
        splitFn = splitFn,
    )
}

/**
 * 接入整书角色性别表的整章有状态规则策略（未下载 ONNX 模型包时使用）：
 * - 在 [prepareChapter] 阶段构建整章 [ChapterQuoteSlicer.ChapterPlan] 并在首次 [parseGroup] 时执行整章有状态规则解析，
 *   完整保留跨组长对话、漏闭引号自愈与章内场景人物记忆；
 * - 通过 [BookCharacterGenderStore.dirtyVersionOf] 自动感知角色表改动，手动更正后 `<1ms` 立即生效。
 */
internal class BookRuleDialogScriptEngine(
    private val bookGenderStore: BookCharacterGenderStore,
    private val logDecisions: Boolean = true,
) : DialogScriptEngine {

    private companion object {
        const val MAX_CACHED_CHAPTERS = 4
        val NON_WORD_REGEX = Regex("[^\\u4e00-\\u9fffA-Za-z0-9]+")

        fun normalizeCompareKey(text: String): String =
            NON_WORD_REGEX.replace(WordPieceTokenizer.normalizeQuotes(WordPieceTokenizer.sanitize(text)), "")

        fun sentenceEquivalent(prepared: String, cleaned: String): Boolean {
            if (prepared == cleaned) return true
            val pTrim = prepared.trim()
            val cTrim = cleaned.trim()
            if (pTrim == cTrim) return true
            val pStripped = TxtParser.stripBrackets(pTrim)
            if (pStripped == cTrim) return true
            val pk = normalizeCompareKey(pStripped)
            val ck = normalizeCompareKey(cTrim)
            return pk.isNotEmpty() && pk == ck
        }

        fun locateGroupStart(
            preparedSentences: List<String>,
            cleanedSentences: List<String>,
            hintStart: Int,
        ): Int {
            val m = cleanedSentences.size
            val n = preparedSentences.size
            if (m == 0 || m > n) return -1
            if (hintStart in 0..(n - m)) {
                var ok = true
                for (k in 0 until m) {
                    if (!sentenceEquivalent(preparedSentences[hintStart + k], cleanedSentences[k])) {
                        ok = false
                        break
                    }
                }
                if (ok) return hintStart
            }
            for (s in 0..(n - m)) {
                var exact = true
                for (k in 0 until m) {
                    if (preparedSentences[s + k] != cleanedSentences[k]) {
                        exact = false
                        break
                    }
                }
                if (exact) return s
            }
            for (s in 0..(n - m)) {
                var equiv = true
                for (k in 0 until m) {
                    if (!sentenceEquivalent(preparedSentences[s + k], cleanedSentences[k])) {
                        equiv = false
                        break
                    }
                }
                if (equiv) return s
            }
            return -1
        }
    }

    private class PreparedRuleChapter(
        val bookId: String,
        val sentences: List<String>,
        val plan: ChapterQuoteSlicer.ChapterPlan,
        var cachedDirtyVersion: Long = Long.MIN_VALUE,
        var cachedDualGender: Boolean = true,
        var cachedResult: DialogScriptParser.ChapterRuleResult? = null,
    )

    private val lock = Any()
    private val chapterCache = object : LinkedHashMap<String, PreparedRuleChapter>(MAX_CACHED_CHAPTERS + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PreparedRuleChapter>?): Boolean =
            size > MAX_CACHED_CHAPTERS
    }

    private fun bookIdFromChapterKey(chapterKey: String): String =
        chapterKey.substringBefore('#').ifEmpty { chapterKey }

    override fun needsBookWarmup(bookId: String): Boolean =
        bookGenderStore.needsWarmup(bookId)

    override fun warmupBook(bookId: String, chapters: List<Pair<String, String>>) {
        if (bookId.isBlank()) return
        for ((chKey, rawText) in chapters) {
            if (rawText.isNotBlank()) {
                bookGenderStore.ingestChapter(bookId, chKey, rawText)
            }
        }
        bookGenderStore.markWarmedUp(bookId)
    }

    override fun loadBookCharacterCache(bookId: String, file: File, expectedModelPackId: String): Boolean =
        bookGenderStore.loadFromFile(bookId, file, expectedModelPackId)

    override fun saveBookCharacterCache(bookId: String, file: File) {
        bookGenderStore.saveToFile(bookId, file)
    }

    override fun invalidateBookCache(bookId: String) {
        if (bookId.isBlank()) return
        synchronized(lock) {
            for (ch in chapterCache.values) {
                if (ch.bookId == bookId) {
                    ch.cachedResult = null
                }
            }
        }
    }

    override fun prepareChapter(chapterKey: String, allSentences: List<String>, rawChapterText: String) {
        val bookId = bookIdFromChapterKey(chapterKey)
        val sourceText = if (rawChapterText.isNotBlank()) rawChapterText else allSentences.joinToString("\n")
        if (bookId.isNotEmpty() && sourceText.isNotBlank()) {
            bookGenderStore.ingestChapter(bookId, chapterKey, sourceText)
        }
        val preparedSents = if (allSentences.isNotEmpty()) {
            allSentences
        } else {
            sourceText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        }
        if (preparedSents.isEmpty()) return
        synchronized(lock) {
            val existing = chapterCache[chapterKey]
            if (existing != null && existing.sentences == preparedSents) return
            chapterCache[chapterKey] = PreparedRuleChapter(
                bookId = bookId,
                sentences = preparedSents,
                plan = ChapterQuoteSlicer.sliceChapter(preparedSents),
            )
        }
    }

    override fun parseGroup(
        chapterKey: String,
        cleanedSentences: List<String>,
        maxSegChars: Int,
        multiRoleEnabled: Boolean,
        dualGender: Boolean,
        groupStartSentenceIndex: Int,
        splitFn: (String, Int) -> List<String>,
    ): List<ScriptPiece> {
        if (cleanedSentences.isEmpty()) return emptyList()
        if (!multiRoleEnabled) {
            val out = ArrayList<ScriptPiece>(cleanedSentences.size)
            for ((si, text) in cleanedSentences.withIndex()) {
                if (text.isBlank()) continue
                for (seg in splitFn(text, maxSegChars)) {
                    if (seg.isNotBlank()) out.add(ScriptPiece(si, seg, DialogRole.NARRATION))
                }
            }
            return out
        }

        val bookId = bookIdFromChapterKey(chapterKey)
        val roles = if (bookId.isNotEmpty()) bookGenderStore.resolvedRolesMap(bookId) else emptyMap()
        val voiceNames = if (bookId.isNotEmpty()) bookGenderStore.resolvedVoiceModelsMap(bookId).keys else emptySet()
        val dirtyVer = if (bookId.isNotEmpty()) bookGenderStore.dirtyVersionOf(bookId) else 0L

        val prepared = synchronized(lock) { chapterCache[chapterKey] }
        val pieces: List<ScriptPiece> = if (prepared != null) {
            val startIdx = locateGroupStart(prepared.sentences, cleanedSentences, groupStartSentenceIndex)
            if (startIdx >= 0) {
                val chapterResult = synchronized(prepared) {
                    val cached = prepared.cachedResult
                    if (cached != null && prepared.cachedDirtyVersion == dirtyVer && prepared.cachedDualGender == dualGender) {
                        cached
                    } else {
                        DialogScriptParser.parseChapterSpansWithDecisions(
                            cleanedSentences = prepared.sentences,
                            multiRoleEnabled = true,
                            dualGender = dualGender,
                            bookCharacterRoles = roles,
                            bookVoiceNames = voiceNames,
                            plan = prepared.plan,
                        ).also { computed ->
                            prepared.cachedResult = computed
                            prepared.cachedDirtyVersion = dirtyVer
                            prepared.cachedDualGender = dualGender
                        }
                    }
                }
                val out = ArrayList<ScriptPiece>(cleanedSentences.size * 2)
                for (si in cleanedSentences.indices) {
                    val globalIdx = startIdx + si
                    val spans = if (cleanedSentences[si] == prepared.sentences[globalIdx]) {
                        chapterResult.spansBySentence.getOrElse(globalIdx) { emptyList() }
                    } else {
                        // 清洗/去括号后按整章引号组状态重切该句，并按 quoteGroupId 精确查整章决策（绝不按过滤后下标硬对齐）
                        val origSlices = prepared.plan.slicesBySentence.getOrElse(globalIdx) { emptyList() }
                        val resliced = ChapterQuoteSlicer.resliceSentencePreservingGroups(
                            sentenceIndex = globalIdx,
                            cleanedText = cleanedSentences[si],
                            originalSlices = origSlices,
                            initialOpenGroupId = prepared.plan.openGroupAtSentenceStart.getOrElse(globalIdx) { -1 },
                            initialOpenQuoteChar = prepared.plan.openQuoteCharAtSentenceStart.getOrElse(globalIdx) { '\u0000' },
                        )
                        val mapped = resliced.map { sl ->
                            if (!sl.isQuoted) {
                                DialogSpan(sl.text, DialogRole.NARRATION)
                            } else {
                                val dec = chapterResult.groupDecisions[sl.quoteGroupId]
                                if (dec != null) DialogSpan(sl.text, dec.first, dec.second)
                                else DialogSpan(sl.text, DialogRole.NARRATION)
                            }
                        }
                        DialogScriptParser.mergeAdjacentSpans(mapped)
                    }
                    for (sp in spans) {
                        for (seg in splitFn(sp.text, maxSegChars)) {
                            if (seg.isNotBlank()) {
                                out.add(ScriptPiece(sentenceIndex = si, text = seg, role = sp.role, speaker = sp.speaker))
                            }
                        }
                    }
                }
                out
            } else {
                DialogScriptParser.parseGroup(
                    cleanedSentences = cleanedSentences,
                    maxSegChars = maxSegChars,
                    multiRoleEnabled = true,
                    dualGender = dualGender,
                    splitFn = splitFn,
                    bookCharacterRoles = roles,
                    bookVoiceNames = voiceNames,
                )
            }
        } else {
            DialogScriptParser.parseGroup(
                cleanedSentences = cleanedSentences,
                maxSegChars = maxSegChars,
                multiRoleEnabled = true,
                dualGender = dualGender,
                splitFn = splitFn,
                bookCharacterRoles = roles,
                bookVoiceNames = voiceNames,
            )
        }
        if (logDecisions) {
            val chTag = if ('#' in chapterKey) "#${chapterKey.substringAfter('#')}" else chapterKey
            for (p in pieces) {
                if (p.role != DialogRole.NARRATION) {
                    val snippet = p.text.trim().take(16)
                    runCatching {
                        HearBookLog.info("对白", "规则 $chTag「$snippet」=> ${p.role}")
                    }
                }
            }
        }
        return pieces
    }
}

/**
 * Speaker v5.4 B-Lite 100M 多句联合 Span + Coref 剧本引擎：
 * - [prepareChapter] 仅做文本清洗、引号抽取与动态 `<=512` 滑窗规划（0 次 ONNX 推理，不阻塞首包）；
 * - [parseGroup] 命中某槽位时，按需懒推理覆盖该槽位的最小前缀窗口（首组仅推第 0 窗），复跑直接命中缓存；
 * - [invalidateBookCache] 仅重置纯 CPU 聚类解码会话并保留已算好的原始模型输出（`WindowOutput`），
 *   用户手动改性别或后台定向扫描落盘后下一组 `<1ms` 即刻生效，杜绝重复 ONNX 推理与说话人计数重复累加；
 * - 聚类解码严格走 [SpeakerV5ClusterDecoder]（默认 `STRICT_93` 听书安全档：Fix-1..5 + `compMargin`），
 *   配合 [SfxQuoteFilter] 拦截纯标点/拟声引语，仅将高置信度显式非代词实名写入 [BookCharacterGenderStore]。
 */
internal class SpeakerV5DialogScriptEngine(
    private val tokenizer: WordPieceTokenizer,
    private val predictor: DialogWindowPredictor,
    private val bookGenderStore: BookCharacterGenderStore = BookCharacterGenderStore(),
    private val fallback: DialogScriptEngine = RuleDialogScriptEngine,
    @Volatile
    private var config: SpeakerV5ClusterDecoder.Config = SpeakerV5ClusterDecoder.Config.STRICT_93,
    private val engineTag: String = "SpeakerV5.4",
) : DialogScriptEngine {

    companion object {
        private const val MAX_CACHED_CHAPTERS = 4
        private const val MAX_FALLBACK_CACHE = 128
        private val NON_WORD_REGEX = Regex("[^\\u4e00-\\u9fffA-Za-z0-9]+")

        private fun normalizeMatchKey(text: String): String =
            NON_WORD_REGEX.replace(text, "")

        private fun sentencesEquivalent(prepared: String, cleaned: String): Boolean {
            if (prepared == cleaned) return true
            val pTrim = prepared.trim()
            val cTrim = cleaned.trim()
            if (pTrim == cTrim) return true
            val pStripped = TxtParser.stripBrackets(pTrim)
            if (pStripped == cTrim) return true
            val pKey = normalizeMatchKey(WordPieceTokenizer.normalizeQuotes(WordPieceTokenizer.sanitize(pStripped)))
            val cKey = normalizeMatchKey(WordPieceTokenizer.normalizeQuotes(WordPieceTokenizer.sanitize(cTrim)))
            return pKey.isNotEmpty() && pKey == cKey
        }

        private fun locateGroupStart(
            preparedSentences: List<String>,
            cleanedSentences: List<String>,
            hintStart: Int,
        ): Int {
            val m = cleanedSentences.size
            val n = preparedSentences.size
            if (m == 0 || m > n) return -1
            if (hintStart in 0..(n - m)) {
                var ok = true
                for (k in 0 until m) {
                    if (!sentencesEquivalent(preparedSentences[hintStart + k], cleanedSentences[k])) {
                        ok = false
                        break
                    }
                }
                if (ok) return hintStart
            }
            for (s in 0..(n - m)) {
                var exact = true
                for (k in 0 until m) {
                    if (preparedSentences[s + k] != cleanedSentences[k]) {
                        exact = false
                        break
                    }
                }
                if (exact) return s
            }
            for (s in 0..(n - m)) {
                var equiv = true
                for (k in 0 until m) {
                    if (!sentencesEquivalent(preparedSentences[s + k], cleanedSentences[k])) {
                        equiv = false
                        break
                    }
                }
                if (equiv) return s
            }
            return -1
        }

        /**
         * 将整章 [ChapterQuoteSlicer.QuoteGroup] 按文档顺次单调精确对齐到 `SpeakerV5` 的 [QuoteSlotEntry]：
         * - 彻底取代“规则引擎先切碎再满世界子串撞槽位”；
         * - 严格防止单字短引号（如“好”）或未入索引碎片借位抢占前面不相关长引号的槽位。
         */
        private fun alignQuoteGroupsToSlots(
            quoteGroups: List<ChapterQuoteSlicer.QuoteGroup>,
            slots: List<QuoteSlotEntry>,
        ): IntArray {
            val mapping = IntArray(quoteGroups.size) { -1 }
            if (quoteGroups.isEmpty() || slots.isEmpty()) return mapping
            var slotCursor = 0

            fun keysExactMatch(qgRaw: String, qgStripped: String, slot: QuoteSlotEntry): Boolean {
                if (qgRaw.isNotEmpty() && (qgRaw == slot.matchKey || (slot.strippedMatchKey.isNotEmpty() && qgRaw == slot.strippedMatchKey))) {
                    return true
                }
                if (qgStripped.isNotEmpty() && (qgStripped == slot.matchKey || (slot.strippedMatchKey.isNotEmpty() && qgStripped == slot.strippedMatchKey))) {
                    return true
                }
                return false
            }

            fun keysHighOverlap(qgKey: String, slotKey: String): Boolean {
                if (qgKey.length < 2 || slotKey.length < 2) return false
                val minLen = minOf(qgKey.length, slotKey.length)
                val maxLen = maxOf(qgKey.length, slotKey.length)
                if (minLen.toFloat() / maxLen.toFloat() < 0.65f) return false
                return if (qgKey.length >= slotKey.length) qgKey.contains(slotKey) else slotKey.contains(qgKey)
            }

            for ((gi, qg) in quoteGroups.withIndex()) {
                val normInner = WordPieceTokenizer.normalizeQuotes(WordPieceTokenizer.sanitize(qg.fullInnerText))
                val rawKey = normalizeMatchKey(normInner)
                val strippedKey = normalizeMatchKey(TxtParser.stripBrackets(normInner))
                if (rawKey.isEmpty() && strippedKey.isEmpty()) continue

                val winEnd = minOf(slots.lastIndex, slotCursor + 12)
                var matched = -1
                for (si in slotCursor..winEnd) {
                    if (keysExactMatch(rawKey, strippedKey, slots[si])) {
                        matched = si
                        break
                    }
                }
                if (matched < 0) {
                    val overlapEnd = minOf(slots.lastIndex, slotCursor + 6)
                    for (si in slotCursor..overlapEnd) {
                        val s = slots[si]
                        if (keysHighOverlap(rawKey, s.matchKey) ||
                            (strippedKey.isNotEmpty() && keysHighOverlap(strippedKey, s.matchKey)) ||
                            (s.strippedMatchKey.isNotEmpty() && keysHighOverlap(rawKey, s.strippedMatchKey))
                        ) {
                            matched = si
                            break
                        }
                    }
                }
                if (matched < 0 && (rawKey.length >= 2 || strippedKey.length >= 2)) {
                    for (si in slots.indices) {
                        if (keysExactMatch(rawKey, strippedKey, slots[si])) {
                            matched = si
                            break
                        }
                    }
                }
                if (matched >= 0) {
                    mapping[gi] = matched
                    if (matched >= slotCursor) {
                        slotCursor = matched + 1
                    }
                }
            }
            return mapping
        }
    }

    private class QuoteSlotEntry(
        val qIdx: Int,
        val ownerWindowIndex: Int,
        val matchKey: String,
        val strippedMatchKey: String,
        val inner: String,
    )

    private class ChapterSession(
        val bookId: String,
        val cleanText: String,
        val preparedSentences: List<String>,
        val chapterPlan: ChapterQuoteSlicer.ChapterPlan,
        val quoteGroupToSlot: IntArray,
        val quotes: List<SpeakerV5WindowEncoder.QuoteSpan>,
        val windows: List<SpeakerV5WindowEncoder.EncodedWindow>,
        val slots: List<QuoteSlotEntry>,
        val quoteTexts: Map<Int, String>,
        val sfxFlagsByWindow: Array<BooleanArray>,
        val cachedOutputs: Array<OnnxDialogClassifier.WindowOutput?> = arrayOfNulls(windows.size),
        val windowAttempted: BooleanArray = BooleanArray(windows.size),
        val recordedQuotes: BooleanArray = BooleanArray(quotes.size),
        var decoder: SpeakerV5ClusterDecoder.IncrementalSession,
        var nextWindowIndex: Int = 0,
        var ruleFallbackDirtyVersion: Long = Long.MIN_VALUE,
        var ruleFallbackDualGender: Boolean = true,
        var ruleFallbackResult: DialogScriptParser.ChapterRuleResult? = null,
    )

    private val lock = Any()
    private val chapterCache = object : LinkedHashMap<String, ChapterSession>(MAX_CACHED_CHAPTERS + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ChapterSession>?): Boolean =
            size > MAX_CACHED_CHAPTERS
    }
    private val fallbackGroupCache = object : LinkedHashMap<String, List<Pair<DialogRole?, String?>>>(MAX_FALLBACK_CACHE + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Pair<DialogRole?, String?>>>?): Boolean =
            size > MAX_FALLBACK_CACHE
    }

    private fun extractSpeakerName(bookId: String, decision: SpeakerV5ClusterDecoder.QuoteDecision): String? {
        val candidate = decision.clusterCanonical?.trim()
            ?.takeIf { it.isNotEmpty() && !SpeakerV5ClusterDecoder.isPronounSpan(it) }
            ?: decision.rawSpan?.trim()?.takeIf { it.isNotEmpty() && !SpeakerV5ClusterDecoder.isPronounSpan(it) }
            ?: return null
        if (decision.predVoice != DialogRole.NARRATION) return candidate
        // 即使角色性别仍处于待确认状态（predVoice == NARRATION），只要用户手动绑定了专属音色且非旁白/拟声引语，仍透传角色名
        if (!decision.sfxPunct && decision.narrationProb < 0.5f && bookId.isNotEmpty() &&
            bookGenderStore.lookupVoiceModel(bookId, candidate) != null
        ) {
            return candidate
        }
        return null
    }

    private fun bookIdFromChapterKey(chapterKey: String): String =
        chapterKey.substringBefore('#').ifEmpty { chapterKey }

    private fun shortChTag(chapterKey: String): String =
        if ('#' in chapterKey) "#${chapterKey.substringAfter('#')}" else chapterKey

    private fun createDecoderSession(
        bookId: String,
        cleanText: String,
        quoteTexts: Map<Int, String>,
        recordedQuotes: BooleanArray?,
        mergeCrossWindowPerWindow: Boolean,
    ): SpeakerV5ClusterDecoder.IncrementalSession = SpeakerV5ClusterDecoder.IncrementalSession(
        quoteTexts = quoteTexts,
        sourceText = cleanText,
        resolver = SpeakerV5ClusterDecoder.BookStoreSpanResolver(bookGenderStore, bookId),
        config = config,
        mergeCrossWindowPerWindow = mergeCrossWindowPerWindow,
        onAcceptedExplicit = { qIdx, resolved, absStart, _ ->
            if (bookId.isNotEmpty() && resolved.isConcrete && !resolved.isPronoun && !resolved.isGeneric) {
                val alreadyRecorded = recordedQuotes != null && qIdx in recordedQuotes.indices && recordedQuotes[qIdx]
                if (!alreadyRecorded) {
                    if (recordedQuotes != null && qIdx in recordedQuotes.indices) {
                        recordedQuotes[qIdx] = true
                    }
                    bookGenderStore.recordOnnxSpeaker(
                        bookId = bookId,
                        rawSpan = resolved.span,
                        contextText = cleanText,
                        spanCharStart = absStart,
                    )
                }
            }
        },
    )

    override fun needsBookWarmup(bookId: String): Boolean =
        bookGenderStore.needsWarmup(bookId)

    override fun warmupBook(bookId: String, chapters: List<Pair<String, String>>) {
        if (bookId.isBlank()) return
        for ((chKey, rawText) in chapters) {
            if (rawText.isNotBlank()) {
                bookGenderStore.ingestChapter(bookId, chKey, rawText)
            }
        }
        bookGenderStore.markWarmedUp(bookId)
    }

    override fun loadBookCharacterCache(bookId: String, file: File, expectedModelPackId: String): Boolean =
        bookGenderStore.loadFromFile(bookId, file, expectedModelPackId)

    override fun saveBookCharacterCache(bookId: String, file: File) {
        bookGenderStore.saveToFile(bookId, file)
    }

    /**
     * 角色性别表更新时，仅重置纯 CPU 聚类解码会话并保留已缓存的原始 `WindowOutput`：
     * - 后续 `parseGroup` 在 `<1ms` 内按最新角色表重算簇与音色，无需重跑 ONNX 推理；
     * - 保留 `recordedQuotes` 去重标记，防止重解时重复抬高 `speakerCount`。
     */
    override fun invalidateBookCache(bookId: String) {
        if (bookId.isBlank()) return
        val affected = synchronized(lock) {
            fallbackGroupCache.clear()
            chapterCache.values.filter { it.bookId == bookId }
        }
        for (session in affected) {
            synchronized(session) {
                session.decoder = createDecoderSession(
                    bookId = session.bookId,
                    cleanText = session.cleanText,
                    quoteTexts = session.quoteTexts,
                    recordedQuotes = session.recordedQuotes,
                    mergeCrossWindowPerWindow = true,
                )
                session.nextWindowIndex = 0
                session.ruleFallbackResult = null
            }
        }
    }

    /**
     * 运行期热切换解码档位：仅重置纯 CPU 聚类解码会话并复用已缓存的原始 `WindowOutput`，
     * 下一组合成在 `<1ms` 内按新档位生效，无需重跑 ONNX 推理。
     */
    internal fun updateConfig(newConfig: SpeakerV5ClusterDecoder.Config): Boolean {
        if (newConfig == config) return false
        config = newConfig
        val allSessions = synchronized(lock) {
            fallbackGroupCache.clear()
            chapterCache.values.toList()
        }
        for (session in allSessions) {
            synchronized(session) {
                session.decoder = createDecoderSession(
                    bookId = session.bookId,
                    cleanText = session.cleanText,
                    quoteTexts = session.quoteTexts,
                    recordedQuotes = session.recordedQuotes,
                    mergeCrossWindowPerWindow = true,
                )
                session.nextWindowIndex = 0
                session.ruleFallbackResult = null
            }
        }
        return true
    }

    internal fun decodedWindowCount(chapterKey: String): Int {
        val session = synchronized(lock) { chapterCache[chapterKey] } ?: return 0
        return synchronized(session) { session.nextWindowIndex }
    }

    internal fun totalWindowCount(chapterKey: String): Int =
        synchronized(lock) { chapterCache[chapterKey]?.windows?.size ?: 0 }

    override fun prepareChapter(chapterKey: String, allSentences: List<String>, rawChapterText: String) {
        val sourceText = if (rawChapterText.isNotBlank()) rawChapterText else allSentences.joinToString("\n")
        val cleanText = WordPieceTokenizer.normalizeQuotes(WordPieceTokenizer.sanitize(sourceText))
        val preparedSentences = if (allSentences.isNotEmpty()) {
            allSentences
        } else {
            cleanText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        }
        synchronized(lock) {
            val existing = chapterCache[chapterKey]
            if (existing != null && existing.cleanText == cleanText && existing.preparedSentences == preparedSentences) return
        }
        val bookId = bookIdFromChapterKey(chapterKey)
        if (bookId.isNotEmpty() && cleanText.isNotBlank()) {
            bookGenderStore.ingestChapter(bookId, chapterKey, cleanText)
        }

        val quotes = SpeakerV5WindowEncoder.extractQuotes(cleanText)
        val windows = SpeakerV5WindowEncoder.packWindows(cleanText, quotes, tokenizer)
        val ownerWindow = IntArray(quotes.size)
        for (w in windows) {
            val firstNew = if (w.windowIndex == 0) 0 else w.actualOverlap
            for (k in firstNew until w.k) {
                val qi = w.quoteQIdx[k]
                if (qi in ownerWindow.indices) ownerWindow[qi] = w.windowIndex
            }
        }

        val quoteTexts = LinkedHashMap<Int, String>(quotes.size)
        val slots = ArrayList<QuoteSlotEntry>(quotes.size)
        for (q in quotes) {
            quoteTexts[q.qIdx] = q.quoteText
            val rawKey = normalizeMatchKey(q.quoteText)
            val strippedKey = normalizeMatchKey(TxtParser.stripBrackets(q.quoteText))
            slots.add(
                QuoteSlotEntry(
                    qIdx = q.qIdx,
                    ownerWindowIndex = ownerWindow[q.qIdx],
                    matchKey = rawKey,
                    strippedMatchKey = if (strippedKey != rawKey) strippedKey else "",
                    inner = q.quoteText,
                )
            )
        }

        val chapterPlan = ChapterQuoteSlicer.sliceChapter(preparedSentences)
        val quoteGroupToSlot = alignQuoteGroupsToSlots(chapterPlan.quoteGroups, slots)

        val sfxFlagsByWindow = Array(windows.size) { wi ->
            computeWindowSfxFlags(cleanText, quotes, windows[wi])
        }
        val recordedQuotes = BooleanArray(quotes.size)
        val decoder = createDecoderSession(
            bookId = bookId,
            cleanText = cleanText,
            quoteTexts = quoteTexts,
            recordedQuotes = recordedQuotes,
            mergeCrossWindowPerWindow = true,
        )

        synchronized(lock) {
            chapterCache[chapterKey] = ChapterSession(
                bookId = bookId,
                cleanText = cleanText,
                preparedSentences = preparedSentences,
                chapterPlan = chapterPlan,
                quoteGroupToSlot = quoteGroupToSlot,
                quotes = quotes,
                windows = windows,
                slots = slots,
                quoteTexts = quoteTexts,
                sfxFlagsByWindow = sfxFlagsByWindow,
                recordedQuotes = recordedQuotes,
                decoder = decoder,
            )
        }
        runCatching {
            HearBookLog.info("对白", "$engineTag 章节索引 $chapterKey：完整引号 ${quotes.size} 句，动态窗 ${windows.size} 个（按需懒推理）")
        }
    }

    private fun computeWindowSfxFlags(
        cleanText: String,
        quotes: List<SpeakerV5WindowEncoder.QuoteSpan>,
        window: SpeakerV5WindowEncoder.EncodedWindow,
    ): BooleanArray = BooleanArray(window.k) { k ->
        val q = quotes[window.quoteQIdx[k]]
        val r = SfxQuoteFilter.CONTEXT_WINDOW_CHARS
        val prevStart = (q.charStart - r).coerceAtLeast(0)
        val prevEnd = (q.charStart + 1).coerceAtMost(cleanText.length)
        val nextStart = (q.charEnd - 1).coerceAtLeast(0)
        val nextEnd = (q.charEnd + r).coerceAtMost(cleanText.length)
        val prevCtx = if (prevStart < prevEnd) cleanText.substring(prevStart, prevEnd) else ""
        val nextCtx = if (nextStart < nextEnd) cleanText.substring(nextStart, nextEnd) else ""
        SfxQuoteFilter.classifySfxOrPunctReason(prevCtx, q.quoteText, nextCtx) != null
    }

    private fun ensureDecodedThrough(chapterKey: String, session: ChapterSession, targetWinIdx: Int) {
        synchronized(session) {
            val cappedTarget = targetWinIdx.coerceAtMost(session.windows.lastIndex)
            while (session.nextWindowIndex <= cappedTarget) {
                val wi = session.nextWindowIndex
                val win = session.windows[wi]
                val out: OnnxDialogClassifier.WindowOutput? = if (session.windowAttempted[wi]) {
                    session.cachedOutputs[wi]
                } else {
                    session.windowAttempted[wi] = true
                    predictor.predictWindow(win).also { computed ->
                        session.cachedOutputs[wi] = computed
                        if (computed == null) {
                            runCatching {
                                HearBookLog.warn("对白", "$engineTag ${shortChTag(chapterKey)} 窗口 #$wi (K=${win.k}, S=${win.seqLen}) 推理返回空，回退规则")
                            }
                        }
                    }
                }
                if (out != null) {
                    session.decoder.consumeEncodedWindow(win, out, session.sfxFlagsByWindow[wi])
                }
                session.nextWindowIndex = wi + 1
            }
        }
    }

    /**
     * 严格分层引号匹配，杜绝短对白（如“好”“嗯”“走吧”）子串误命中长引号：
     * 1. 精确匹配（含跳过括号后的键）绝对优先，先在 `[cursor, size)` 顺序查找，再回绕 `[0, cursor)`；
     * 2. 完整包含匹配（切片含整句引号且 `qKey.length >= 2`）；
     * 3. 片段子串匹配仅允许长引号切段碎片（缺开/闭引号）或长度 `>= 6` 的较长片段。
     */
    private fun findMatchingSlotIndex(
        slots: List<QuoteSlotEntry>,
        cursor: Int,
        fragKey: String,
        isSplitFragment: Boolean,
    ): Pair<Int, Boolean> {
        fun slotMatches(slot: QuoteSlotEntry, predicate: (String) -> Boolean): Boolean {
            if (slot.matchKey.isNotEmpty() && predicate(slot.matchKey)) return true
            if (slot.strippedMatchKey.isNotEmpty() && predicate(slot.strippedMatchKey)) return true
            return false
        }
        fun search(predicate: (String) -> Boolean): Int {
            for (i in cursor until slots.size) {
                if (slotMatches(slots[i], predicate)) return i
            }
            for (i in 0 until cursor) {
                if (slotMatches(slots[i], predicate)) return i
            }
            return -1
        }
        val exact = search { qKey -> qKey == fragKey }
        if (exact >= 0) return exact to true
        val containsFull = search { qKey -> qKey.length >= 2 && fragKey.contains(qKey) }
        if (containsFull >= 0) return containsFull to true
        if (isSplitFragment || fragKey.length >= 6) {
            val minLen = if (isSplitFragment) 2 else 6
            if (fragKey.length >= minLen) {
                val partial = search { qKey -> qKey.length > fragKey.length && qKey.contains(fragKey) }
                if (partial >= 0) return partial to false
            }
        }
        return -1 to false
    }

    override fun parseGroup(
        chapterKey: String,
        cleanedSentences: List<String>,
        maxSegChars: Int,
        multiRoleEnabled: Boolean,
        dualGender: Boolean,
        groupStartSentenceIndex: Int,
        splitFn: (String, Int) -> List<String>,
    ): List<ScriptPiece> {
        if (cleanedSentences.isEmpty()) return emptyList()
        if (!multiRoleEnabled) {
            val out = ArrayList<ScriptPiece>(cleanedSentences.size)
            for ((si, text) in cleanedSentences.withIndex()) {
                if (text.isBlank()) continue
                for (seg in splitFn(text, maxSegChars)) {
                    if (seg.isNotBlank()) out.add(ScriptPiece(si, seg, DialogRole.NARRATION))
                }
            }
            return out
        }

        fun emitPiecesFromSpans(spansBySentence: List<List<DialogSpan>>): List<ScriptPiece> {
            val out = ArrayList<ScriptPiece>(cleanedSentences.size * 2)
            for ((si, spans) in spansBySentence.withIndex()) {
                val merged = DialogScriptParser.mergeAdjacentSpans(spans)
                for (sp in merged) {
                    for (seg in splitFn(sp.text, maxSegChars)) {
                        if (seg.isNotBlank()) {
                            out.add(ScriptPiece(sentenceIndex = si, text = seg, role = sp.role, speaker = sp.speaker))
                        }
                    }
                }
            }
            return out
        }

        val session = synchronized(lock) { chapterCache[chapterKey] }
        if (session != null) {
            val startIdx = locateGroupStart(session.preparedSentences, cleanedSentences, groupStartSentenceIndex)
            if (startIdx >= 0) {
                fun ruleRoleForQuoteGroup(gid: Int): Pair<DialogRole, String?> {
                    val dirtyVer = if (session.bookId.isNotEmpty()) bookGenderStore.dirtyVersionOf(session.bookId) else 0L
                    val ruleResult = synchronized(session) {
                        val cached = session.ruleFallbackResult
                        if (cached != null && session.ruleFallbackDirtyVersion == dirtyVer && session.ruleFallbackDualGender == dualGender) {
                            cached
                        } else {
                            // 复用整章 preparedSentences 与 chapterPlan 执行回退规则解析，
                            // 确保跨段/超长对白或 ONNX 窗口失败时，跨分组续句仍保留完整整章上下文与 quoteGroupId 决策！
                            DialogScriptParser.parseChapterSpansWithDecisions(
                                cleanedSentences = session.preparedSentences,
                                multiRoleEnabled = true,
                                dualGender = dualGender,
                                bookCharacterRoles = if (session.bookId.isNotEmpty()) bookGenderStore.resolvedRolesMap(session.bookId) else emptyMap(),
                                bookVoiceNames = if (session.bookId.isNotEmpty()) bookGenderStore.resolvedVoiceModelsMap(session.bookId).keys else emptySet(),
                                plan = session.chapterPlan,
                            ).also { computed ->
                                session.ruleFallbackResult = computed
                                session.ruleFallbackDirtyVersion = dirtyVer
                                session.ruleFallbackDualGender = dualGender
                            }
                        }
                    }
                    return ruleResult.groupDecisions[gid] ?: (DialogRole.NARRATION to null)
                }

                val loggedQIdx = HashSet<Int>(8)
                val spansBySentence = ArrayList<List<DialogSpan>>(cleanedSentences.size)
                for (si in cleanedSentences.indices) {
                    val text = cleanedSentences[si]
                    if (text.isBlank()) {
                        spansBySentence.add(emptyList())
                        continue
                    }
                    val globalIdx = startIdx + si
                    val origSlices = session.chapterPlan.slicesBySentence.getOrElse(globalIdx) { emptyList() }
                    val slices = if (text == session.preparedSentences[globalIdx]) {
                        origSlices
                    } else {
                        ChapterQuoteSlicer.resliceSentencePreservingGroups(
                            sentenceIndex = globalIdx,
                            cleanedText = text,
                            originalSlices = origSlices,
                            initialOpenGroupId = session.chapterPlan.openGroupAtSentenceStart.getOrElse(globalIdx) { -1 },
                            initialOpenQuoteChar = session.chapterPlan.openQuoteCharAtSentenceStart.getOrElse(globalIdx) { '\u0000' },
                        )
                    }
                    if (slices.isEmpty()) {
                        spansBySentence.add(listOf(DialogSpan(text, DialogRole.NARRATION)))
                        continue
                    }
                    val sentSpans = ArrayList<DialogSpan>(slices.size)
                    for (sl in slices) {
                        if (!sl.isQuoted) {
                            sentSpans.add(DialogSpan(sl.text, DialogRole.NARRATION))
                            continue
                        }
                        val gid = sl.quoteGroupId
                        val slotIdx = if (gid in session.quoteGroupToSlot.indices) session.quoteGroupToSlot[gid] else -1
                        if (slotIdx >= 0) {
                            val slot = session.slots[slotIdx]
                            ensureDecodedThrough(chapterKey, session, slot.ownerWindowIndex)
                            val decision = synchronized(session) {
                                if (session.cachedOutputs[slot.ownerWindowIndex] == null) null
                                else session.decoder.decisionFor(slot.qIdx)
                            }
                            if (decision != null) {
                                if (loggedQIdx.add(slot.qIdx)) {
                                    runCatching {
                                        val mStr = if (decision.margin.isFinite()) String.format(Locale.US, "%.2f", decision.margin) else "-inf"
                                        val nStr = String.format(Locale.US, "%.2f", decision.narrationProb)
                                        HearBookLog.info(
                                            "对白",
                                            "$engineTag ${shortChTag(chapterKey)} Q${slot.qIdx}「${slot.inner.take(16)}」span=${decision.rawSpan ?: "-"} " +
                                                "m=$mStr narr=$nStr cl=${decision.clusterId ?: "-"} canon=${decision.clusterCanonical ?: "-"} => ${decision.predVoice}",
                                        )
                                    }
                                }
                                sentSpans.add(
                                    DialogSpan(
                                        text = sl.text,
                                        role = decision.predVoice,
                                        speaker = extractSpeakerName(session.bookId, decision),
                                    )
                                )
                            } else {
                                // ONNX 窗口推理返回空时平滑回退到整章规则解析
                                val (fbRole, fbSpeaker) = ruleRoleForQuoteGroup(gid)
                                sentSpans.add(DialogSpan(sl.text, fbRole, fbSpeaker))
                            }
                        } else {
                            // 未入 SpeakerV5 索引的引号：
                            // - 仅对超长（>400字）或跨段未收录的真实长对白回退整章规则，
                            // - 单字/短碎片保持 NARRATION，绝不借位匹配其他槽位
                            val qg = session.chapterPlan.quoteGroups.getOrNull(gid)
                            if (qg != null && (qg.fullInnerText.length > 400 || qg.endSentence > qg.startSentence)) {
                                val (fbRole, fbSpeaker) = ruleRoleForQuoteGroup(gid)
                                sentSpans.add(DialogSpan(sl.text, fbRole, fbSpeaker))
                            } else {
                                sentSpans.add(DialogSpan(sl.text, DialogRole.NARRATION))
                            }
                        }
                    }
                    spansBySentence.add(sentSpans)
                }
                return emitPiecesFromSpans(spansBySentence)
            }

            // 兼容调用方仅传入孤立片段（非整章连续子句，如单句引号片段）的场景：仍走结构化引号切分
            if (session.slots.isNotEmpty()) {
                val miniPlan = ChapterQuoteSlicer.sliceChapter(cleanedSentences)
                val groupDecisions = HashMap<Int, Pair<DialogRole, String?>>()
                var qCursor = 0
                for (qg in miniPlan.quoteGroups) {
                    val normInner = WordPieceTokenizer.normalizeQuotes(WordPieceTokenizer.sanitize(qg.fullInnerText))
                    val fragKey = normalizeMatchKey(normInner)
                    if (fragKey.isEmpty()) continue
                    val (matchedIdx, advanceNext) = findMatchingSlotIndex(
                        slots = session.slots,
                        cursor = qCursor,
                        fragKey = fragKey,
                        isSplitFragment = !qg.closed,
                    )
                    if (matchedIdx >= 0) {
                        if (matchedIdx >= qCursor) {
                            qCursor = if (advanceNext) matchedIdx + 1 else matchedIdx
                        }
                        val slot = session.slots[matchedIdx]
                        ensureDecodedThrough(chapterKey, session, slot.ownerWindowIndex)
                        val decision = synchronized(session) {
                            if (session.cachedOutputs[slot.ownerWindowIndex] == null) null
                            else session.decoder.decisionFor(slot.qIdx)
                        }
                        if (decision != null) {
                            groupDecisions[qg.id] = decision.predVoice to extractSpeakerName(session.bookId, decision)
                        }
                    }
                }
                val spansBySentence = miniPlan.slicesBySentence.map { slices ->
                    slices.map { sl ->
                        if (!sl.isQuoted) {
                            DialogSpan(sl.text, DialogRole.NARRATION)
                        } else {
                            val dec = groupDecisions[sl.quoteGroupId]
                            if (dec != null) DialogSpan(sl.text, dec.first, dec.second)
                            else DialogSpan(sl.text, DialogRole.NARRATION)
                        }
                    }
                }
                return emitPiecesFromSpans(spansBySentence)
            }
        }

        // 未调用 prepareChapter 时的单组临时滑窗兜底路径（同样使用结构化引号切分）
        val bookId = bookIdFromChapterKey(chapterKey)
        val cleanText = WordPieceTokenizer.normalizeQuotes(
            WordPieceTokenizer.sanitize(cleanedSentences.joinToString("\n"))
        )
        if (cleanText.isBlank()) return emptyList()
        if (bookId.isNotEmpty()) {
            bookGenderStore.ingestChapter(bookId, chapterKey, cleanText)
        }
        val cacheKey = "$chapterKey\u001F$cleanText"
        val cachedRoles = synchronized(lock) { fallbackGroupCache[cacheKey] }
        val quotes = SpeakerV5WindowEncoder.extractQuotes(cleanText)
        if (quotes.isEmpty()) {
            return fallback.parseGroup(
                chapterKey = chapterKey,
                cleanedSentences = cleanedSentences,
                maxSegChars = maxSegChars,
                multiRoleEnabled = true,
                dualGender = dualGender,
                groupStartSentenceIndex = groupStartSentenceIndex,
                splitFn = splitFn,
            )
        }

        val rolesByQuote: List<Pair<DialogRole?, String?>> = cachedRoles ?: run {
            val windows = SpeakerV5WindowEncoder.packWindows(cleanText, quotes, tokenizer)
            val quoteTexts = LinkedHashMap<Int, String>(quotes.size).apply {
                for (q in quotes) put(q.qIdx, q.quoteText)
            }
            val tempDecoder = createDecoderSession(
                bookId = bookId,
                cleanText = cleanText,
                quoteTexts = quoteTexts,
                recordedQuotes = null,
                mergeCrossWindowPerWindow = false,
            )
            val failed = BooleanArray(windows.size)
            for (win in windows) {
                val out = predictor.predictWindow(win)
                if (out == null) {
                    failed[win.windowIndex] = true
                } else {
                    val sfxFlags = computeWindowSfxFlags(cleanText, quotes, win)
                    tempDecoder.consumeEncodedWindow(win, out, sfxFlags)
                }
            }
            tempDecoder.finalizeCrossWindowMerges()
            val ownerWin = IntArray(quotes.size)
            for (w in windows) {
                val firstNew = if (w.windowIndex == 0) 0 else w.actualOverlap
                for (k in firstNew until w.k) {
                    val qi = w.quoteQIdx[k]
                    if (qi in ownerWin.indices) ownerWin[qi] = w.windowIndex
                }
            }
            List(quotes.size) { qi ->
                if (failed[ownerWin[qi]]) {
                    null to null
                } else {
                    val dec = tempDecoder.decisionFor(qi)
                    dec?.predVoice to (dec?.let { extractSpeakerName(bookId, it) })
                }
            }.also { computed ->
                synchronized(lock) { fallbackGroupCache[cacheKey] = computed }
            }
        }

        val tempSlots = quotes.map { q ->
            val rawKey = normalizeMatchKey(q.quoteText)
            val strippedKey = normalizeMatchKey(TxtParser.stripBrackets(q.quoteText))
            QuoteSlotEntry(
                qIdx = q.qIdx,
                ownerWindowIndex = 0,
                matchKey = rawKey,
                strippedMatchKey = if (strippedKey != rawKey) strippedKey else "",
                inner = q.quoteText,
            )
        }
        val miniPlan = ChapterQuoteSlicer.sliceChapter(cleanedSentences)
        val groupToSlot = alignQuoteGroupsToSlots(miniPlan.quoteGroups, tempSlots)
        val spansBySentence = miniPlan.slicesBySentence.map { slices ->
            slices.map { sl ->
                if (!sl.isQuoted) {
                    DialogSpan(sl.text, DialogRole.NARRATION)
                } else {
                    val slotIdx = if (sl.quoteGroupId in groupToSlot.indices) groupToSlot[sl.quoteGroupId] else -1
                    val resolved = if (slotIdx >= 0) rolesByQuote.getOrNull(slotIdx) else null
                    val resolvedRole = resolved?.first
                    if (resolvedRole != null) {
                        DialogSpan(sl.text, resolvedRole, resolved.second)
                    } else {
                        DialogSpan(sl.text, DialogRole.NARRATION)
                    }
                }
            }
        }
        return emitPiecesFromSpans(spansBySentence)
    }
}
