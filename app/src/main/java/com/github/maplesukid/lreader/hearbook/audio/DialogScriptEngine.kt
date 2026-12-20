package com.github.maplesukid.lreader.hearbook.audio

import com.github.maplesukid.lreader.core.data.HearBookLog
import com.github.maplesukid.lreader.core.data.TxtParser
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.DialogRole
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.ScriptPiece
import com.github.maplesukid.tts.local.OnnxDialogClassifier
import java.io.File
import java.util.Locale

/**
 * 端侧 Stage 1 说话人 Span 预测器接口（供 ONNX 推理或单测 Mock 实现）。
 */
internal interface DialogSpeakerPredictor {
    data class Prediction(
        val narrationProb: Float,
        val speakerSpan: String?,
        val spanMargin: Float,
        val spanContextText: String = "",
        val spanCharStart: Int = -1,
    )

    fun predict(prevCtx: String, quote: String, nextCtx: String): Prediction?
}

/**
 * 剧本角色解析策略接口：
 * - [RuleDialogScriptEngine]：未下载模型时默认使用，保留原有方案 B 规则与组级解析粒度；
 * - [OnnxDialogScriptEngine]：下载 Stage 1 Span 小模型后自动切换，采用「Stage 1 说话人 Span 抽取 +
 *   Stage 2 通用无监督整书角色性别表」两阶段解耦架构，实现高精确率女声判定与保守男声回退。
 */
internal interface DialogScriptEngine {
    /** 整章加载时的可选预处理钩子（规则引擎为空操作，ONNX 引擎优先用原始章节文本保持完整引号与真实段落换行） */
    fun prepareChapter(chapterKey: String, allSentences: List<String>, rawChapterText: String = "") {}

    /** 是否需要对整本书做一次性跨章角色表预热 */
    fun needsBookWarmup(bookId: String): Boolean = false

    /** 一次性预热整书角色性别表（按章去重，不重复计票） */
    fun warmupBook(bookId: String, chapters: List<Pair<String, String>>) {}

    /** 从磁盘加载整书角色性别表缓存，命中且已预热返回 true */
    fun loadBookCharacterCache(bookId: String, file: File): Boolean = false

    /** 将整书角色性别表落盘 */
    fun saveBookCharacterCache(bookId: String, file: File) {}

    /** 角色性别表被用户手动修改或补扫后，清空该书内存里的已评判槽位缓存（不动磁盘旧音频） */
    fun invalidateBookCache(bookId: String) {}

    fun parseGroup(
        chapterKey: String,
        cleanedSentences: List<String>,
        maxSegChars: Int,
        multiRoleEnabled: Boolean,
        dualGender: Boolean,
        splitFn: (String, Int) -> List<String>,
    ): List<ScriptPiece>
}

/**
 * 默认策略：原封不动保留现有规则引擎（方案 B）。
 */
internal object RuleDialogScriptEngine : DialogScriptEngine {
    override fun parseGroup(
        chapterKey: String,
        cleanedSentences: List<String>,
        maxSegChars: Int,
        multiRoleEnabled: Boolean,
        dualGender: Boolean,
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
 * 接入整书角色性别表的规则策略（未下载 ONNX 小模型时使用）：
 * 复用同一份 [BookCharacterGenderStore]，让自动提取与用户手动更正的角色性别在纯规则模式下同样生效。
 */
internal class BookRuleDialogScriptEngine(
    private val bookGenderStore: BookCharacterGenderStore,
    private val logDecisions: Boolean = true,
) : DialogScriptEngine {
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

    override fun loadBookCharacterCache(bookId: String, file: File): Boolean =
        bookGenderStore.loadFromFile(bookId, file)

    override fun saveBookCharacterCache(bookId: String, file: File) {
        bookGenderStore.saveToFile(bookId, file)
    }

    override fun prepareChapter(chapterKey: String, allSentences: List<String>, rawChapterText: String) {
        val bookId = bookIdFromChapterKey(chapterKey)
        val sourceText = if (rawChapterText.isNotBlank()) rawChapterText else allSentences.joinToString("")
        if (bookId.isNotEmpty() && sourceText.isNotBlank()) {
            bookGenderStore.ingestChapter(bookId, chapterKey, sourceText)
        }
    }

    override fun parseGroup(
        chapterKey: String,
        cleanedSentences: List<String>,
        maxSegChars: Int,
        multiRoleEnabled: Boolean,
        dualGender: Boolean,
        splitFn: (String, Int) -> List<String>,
    ): List<ScriptPiece> {
        val bookId = bookIdFromChapterKey(chapterKey)
        val roles = if (multiRoleEnabled && bookId.isNotEmpty()) {
            bookGenderStore.resolvedRolesMap(bookId)
        } else {
            emptyMap()
        }
        val pieces = DialogScriptParser.parseGroup(
            cleanedSentences = cleanedSentences,
            maxSegChars = maxSegChars,
            multiRoleEnabled = multiRoleEnabled,
            dualGender = dualGender,
            splitFn = splitFn,
            bookCharacterRoles = roles,
        )
        if (multiRoleEnabled && logDecisions) {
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
 * 两阶段解耦增强策略：
 * - Stage 1（ONNX SQuAD 2.0 统一指针）：先判是否旁白（`narrationProb >= narrationThreshold`），
 *   再在合法叙述区（物理屏蔽引号内与 `nextCtx` 首个 `\n` 后）框出说话人 Span 与 `margin = spanLogit - clsLogit`；
 * - Stage 2（通用无监督整书角色表）：`margin >= marginThreshold` 时用安全查表（精确匹配/前补 1 字，严禁危险子串）
 *   将说话人映射为 `FEMALE` / `MALE`；低 margin / 隐式说话人安全回退 `MALE`（关闭低胜率纯引号交替），
 *   严防男角色误切女声。
 */
internal class OnnxDialogScriptEngine(
    private val predictor: DialogSpeakerPredictor,
    private val bookGenderStore: BookCharacterGenderStore = BookCharacterGenderStore(),
    private val fallback: DialogScriptEngine = RuleDialogScriptEngine,
    private val marginThreshold: Float = DEFAULT_MARGIN_THRESHOLD,
    private val narrationThreshold: Float = DEFAULT_NARRATION_THRESHOLD,
    private val engineTag: String = "RoleModel",
) : DialogScriptEngine {

    companion object {
        /** Round 2 dev/fresh_test 标定的查表默认阈值（softmax(type_logits)[1] >= 0.30f 判旁白） */
        const val DEFAULT_NARRATION_THRESHOLD = 0.30f
        /** Round 2 查表模式 sweet spot（fresh P=0.801 / R=0.608 / F1=0.691，legacy P=0.920 / R=0.716） */
        const val DEFAULT_MARGIN_THRESHOLD = -1.0f
        /** Round 2 收录模式高置信门槛（fresh P=0.801 / legacy P=0.801，拦截低分误框） */
        const val ONNX_RECORD_MARGIN_THRESHOLD = 0.0f
        const val MAX_SPAN_TOKENS = 6
        const val MAX_SPAN_CHARS = 6
        private const val MAX_RUNTIME_SPAN_CHARS = 8
        private const val MAX_CACHED_CHAPTERS = 4
        private val COMPLETE_QUOTE_REGEX = Regex("“([^“”\\n]{2,400})”")
        private val NON_WORD_REGEX = Regex("[^\\u4e00-\\u9fffA-Za-z0-9]+")
        private val SPEECH_VERB_TAIL_REGEX = Regex(
            "(?:说道|笑道|问道|答道|喊道|叫道|喝道|叹道|哼道|怒道|骂道|轻声|低声|沉声|冷声|开口|回应|反问|追问|嘀咕|喃喃|抱怨道|解释道|提醒道|催促道|[道说笑问喊叫喝答叹哼嚷])[：:]?\\s*“?$"
        )
        private val DIRTY_SPAN_CHAR_REGEX = Regex("[\\n\\r\\t，,。！？!?；;：:“”\"'（）()【】\\[\\]]")
        /** 纯标点/纯拟声引语（绝不含“嗯/哦/好/是/不/啊”等真实短对白），直判旁白避免强抓说话人 */
        private val PURE_PUNCT_REGEX = Regex("^[\\s…—─━·・\\-.,!?！？。，、~～]+$")
        private val PURE_SFX_REGEX = Regex("^(?:呸|呜+|吱+|呼+|嘶+|砰+|咚+|咔嚓|咯咯|刷+|唰+|嗡+|轰+|咔+|啪+|滴+|嘀+|叮+|铃+)[…—─━\\-!！?？。~～]*$")
        /** 引号开头的显式呼语（用于拦截“自己喊自己”，如“崔秘书，…”≠崔子嫣、“禹哥，…”≠鳌禹） */
        private val LEADING_VOCATIVE_REGEX = Regex("^\\s*([\\u4e00-\\u9fffA-Za-z]{2,5})[，,！!？?、…—]")
        private val VOCATIVE_ROLE_SUFFIX_REGEX = Regex("(?:秘书|警官|医生|护士|教授|老师|老板|队长|经理|总监|主任|院长|局长|校长|师兄|师姐|师弟|师妹|师父|师叔|夫人|小姐|公子|少爷|王爷|公主|郡主|大人|前辈|道友|哥|姐|叔|伯|爷|姨|婶|弟|妹)$")

        internal fun isPurePunctOrSfxQuote(inner: String): Boolean {
            val t = inner.trim()
            if (t.isEmpty()) return true
            return PURE_PUNCT_REGEX.matches(t) || PURE_SFX_REGEX.matches(t)
        }

        internal fun isSelfVocativeMismatch(inner: String, candidateSpan: String): Boolean {
            val m = LEADING_VOCATIVE_REGEX.find(inner) ?: return false
            val voc = m.groupValues[1].trim()
            val span = candidateSpan.trim()
            if (voc.length < 2 || span.length < 2) return false
            if (voc.equals(span, ignoreCase = true)) return true
            val vocCore = VOCATIVE_ROLE_SUFFIX_REGEX.replace(voc, "")
            val spanCore = VOCATIVE_ROLE_SUFFIX_REGEX.replace(span, "")
            if (vocCore.isEmpty() || spanCore.isEmpty()) return false
            // 仅当呼语去称谓后缀后 >= 1 字且匹配姓氏/名尾字时拦截（如 崔秘书↔崔子嫣、禹哥↔鳌禹）
            if (vocCore.length >= 2 && (vocCore == spanCore || span.contains(vocCore))) return true
            if (vocCore.length == 1 && voc != vocCore) {
                val ch = vocCore[0]
                if (span.startsWith(ch) || span.endsWith(ch)) return true
            }
            return false
        }

        private fun normalizeMatchKey(text: String): String =
            NON_WORD_REGEX.replace(text, "")

        /**
         * 从 Stage 1 SQuAD 2.0 原始 logits 解码最优合法说话人 Span 与 `margin = bestSpanLogit - clsLogit`。
         * 物理尊重 [WordPieceTokenizer.EncodedInput.validSpanMask]（屏蔽引号区、历史引号与 `nextCtx` `\n` 后），
         * 并跳过带颜色/物品后缀的无效候选（如 `月白色` 中的 `月白`）。
         */
        fun decodeBestSpan(
            encoded: WordPieceTokenizer.EncodedInput,
            output: OnnxDialogClassifier.SpanOutput,
            maxSpanTokens: Int = MAX_SPAN_TOKENS,
        ): DialogSpeakerPredictor.Prediction {
            val n = encoded.inputIds.size
            if (n == 0 || output.startLogits.size != n || output.endLogits.size != n) {
                return DialogSpeakerPredictor.Prediction(
                    narrationProb = output.narrationProb,
                    speakerSpan = null,
                    spanMargin = Float.NEGATIVE_INFINITY,
                )
            }
            val clsLogit = output.startLogits[0] + output.endLogits[0]
            var bestScore = Float.NEGATIVE_INFINITY
            var bestSpan: WordPieceTokenizer.ExtractedSpan? = null

            for (s in 1 until n) {
                if (!encoded.validSpanMask[s]) continue
                val src = encoded.tokenSources[s]
                if (src == WordPieceTokenizer.SOURCE_SPECIAL) continue
                val maxE = minOf(n - 1, s + maxSpanTokens - 1)
                val ctxText = if (src == WordPieceTokenizer.SOURCE_PREV) encoded.prevText else encoded.nextText
                for (e in s..maxE) {
                    if (!encoded.validSpanMask[e] || encoded.tokenSources[e] != src) break
                    // 2 字以上的前缀一旦紧邻颜色/物品后缀，就不能再把该后缀及后文拼进候选名
                    if (e > s && BookCharacterGenderStore.hasBlockedSuffix(ctxText, encoded.tokenCharEnds[e])) break
                    val score = output.startLogits[s] + output.endLogits[e]
                    if (score <= bestScore) continue
                    val extracted = WordPieceTokenizer.extractSpan(encoded, s, e) ?: continue
                    val spanText = extracted.text
                    val charsOk = spanText.all { BookCharacterGenderStore.isCjk(it) || it == '·' || it == '・' } &&
                        spanText.first() != '·' && spanText.first() != '・' &&
                        spanText.last() != '·' && spanText.last() != '・'
                    if (spanText.length > MAX_SPAN_CHARS || !charsOk) {
                        continue
                    }
                    if (BookCharacterGenderStore.hasBlockedSuffix(extracted.contextText, extracted.charEnd)) {
                        continue
                    }
                    bestScore = score
                    bestSpan = extracted
                }
            }

            return if (bestSpan != null) {
                DialogSpeakerPredictor.Prediction(
                    narrationProb = output.narrationProb,
                    speakerSpan = bestSpan.text,
                    spanMargin = bestScore - clsLogit,
                    spanContextText = bestSpan.contextText,
                    spanCharStart = bestSpan.charStart,
                )
            } else {
                DialogSpeakerPredictor.Prediction(
                    narrationProb = output.narrationProb,
                    speakerSpan = null,
                    spanMargin = Float.NEGATIVE_INFINITY,
                )
            }
        }
    }

    private class ChapterQuoteSlot(
        val index: Int,
        val matchKey: String,
        val strippedMatchKey: String,
        val prevCtx: String,
        val inner: String,
        val nextCtx: String,
        @Volatile var evaluated: Boolean = false,
        @Volatile var role: DialogRole? = null,
    )

    private class TurnTracker {
        var lastSlotIndex: Int = -10
        var lastSpeakerKey: String = ""
        var lastRole: DialogRole = DialogRole.MALE
        var prevSpeakerKey: String = ""
        var prevRole: DialogRole = DialogRole.MALE

        fun recordExplicit(slotIndex: Int, speakerKey: String, role: DialogRole) {
            if (speakerKey.isBlank() || role == DialogRole.NARRATION) return
            if (speakerKey != lastSpeakerKey) {
                prevSpeakerKey = lastSpeakerKey
                prevRole = lastRole
            }
            lastSlotIndex = slotIndex
            lastSpeakerKey = speakerKey
            lastRole = role
        }

        fun tryAlternate(slotIndex: Int): Pair<String, DialogRole>? {
            if (prevSpeakerKey.isBlank() || lastSpeakerKey.isBlank() || prevSpeakerKey == lastSpeakerKey) return null
            if (slotIndex - lastSlotIndex > 2) return null
            val altKey = prevSpeakerKey
            val altRole = prevRole
            prevSpeakerKey = lastSpeakerKey
            prevRole = lastRole
            lastSlotIndex = slotIndex
            lastSpeakerKey = altKey
            lastRole = altRole
            return altKey to altRole
        }
    }

    private class ChapterQuoteIndex(
        val bookId: String,
        val slots: List<ChapterQuoteSlot>,
        val turnTracker: TurnTracker = TurnTracker(),
    )

    private val lock = Any()
    private val chapterCache = object : LinkedHashMap<String, ChapterQuoteIndex>(MAX_CACHED_CHAPTERS + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ChapterQuoteIndex>?): Boolean =
            size > MAX_CACHED_CHAPTERS
    }
    private val quoteCache = HashMap<String, DialogRole>()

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

    override fun loadBookCharacterCache(bookId: String, file: File): Boolean =
        bookGenderStore.loadFromFile(bookId, file)

    override fun saveBookCharacterCache(bookId: String, file: File) {
        bookGenderStore.saveToFile(bookId, file)
    }

    override fun invalidateBookCache(bookId: String) {
        if (bookId.isBlank()) return
        synchronized(lock) {
            val it = chapterCache.entries.iterator()
            while (it.hasNext()) {
                val e = it.next()
                if (e.value.bookId == bookId) it.remove()
            }
            quoteCache.clear()
        }
    }

    /**
     * 轻量整章建索引（<2ms，不阻塞第 0 组首包）：
     * 保留原始章节文本的完整跨句引号与真实段落 `\n`，仅抽取引号上下文槽位；
     * 真正的 ONNX 推理延迟到 [parseGroup] 命中该槽位时按需执行并就地缓存。
     */
    override fun prepareChapter(chapterKey: String, allSentences: List<String>, rawChapterText: String) {
        synchronized(lock) {
            if (chapterCache.containsKey(chapterKey)) return
        }
        val sourceText = if (rawChapterText.isNotBlank()) rawChapterText else allSentences.joinToString("")
        val cleanText = WordPieceTokenizer.normalizeQuotes(WordPieceTokenizer.sanitize(sourceText))
        val bookId = bookIdFromChapterKey(chapterKey)
        if (bookId.isNotEmpty() && cleanText.isNotBlank()) {
            bookGenderStore.ingestChapter(bookId, chapterKey, cleanText)
        }

        val slots = ArrayList<ChapterQuoteSlot>()
        for (m in COMPLETE_QUOTE_REGEX.findAll(cleanText)) {
            val inner = m.groupValues[1]
            if (inner.length < 2) continue
            val qStart = m.range.first
            val qEnd = m.range.last
            // prevCtx 含开引号，quote 不含外层引号，nextCtx 含闭引号
            val prevCtx = cleanText.substring((qStart - WordPieceTokenizer.MAX_PREV_CHARS).coerceAtLeast(0), qStart + 1)
            val nextCtx = cleanText.substring(qEnd, (qEnd + 1 + WordPieceTokenizer.MAX_NEXT_CHARS).coerceAtMost(cleanText.length))
            val rawKey = normalizeMatchKey(inner)
            val strippedKey = normalizeMatchKey(TxtParser.stripBrackets(inner))
            slots.add(
                ChapterQuoteSlot(
                    index = slots.size,
                    matchKey = rawKey,
                    strippedMatchKey = if (strippedKey != rawKey) strippedKey else "",
                    prevCtx = prevCtx,
                    inner = inner,
                    nextCtx = nextCtx,
                )
            )
        }

        synchronized(lock) {
            chapterCache[chapterKey] = ChapterQuoteIndex(bookId = bookId, slots = slots)
        }
        runCatching {
            HearBookLog.info("对白", "ONNX 章节索引 $chapterKey：完整引号 ${slots.size} 句（按需推理）")
        }
    }

    private fun shortChTag(chapterKey: String): String =
        if ('#' in chapterKey) "#${chapterKey.substringAfter('#')}" else chapterKey

    private fun sanitizeRuntimeSpan(rawSpan: String?): String? {
        val trimmed = rawSpan?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.length > MAX_RUNTIME_SPAN_CHARS) return null
        if (DIRTY_SPAN_CHAR_REGEX.containsMatchIn(trimmed)) return null
        return trimmed
    }

    private fun evaluateSlot(
        chapterKey: String,
        bookId: String,
        slot: ChapterQuoteSlot,
        turnTracker: TurnTracker? = null,
    ): DialogRole? {
        if (slot.evaluated) return slot.role
        val pred = predictor.predict(slot.prevCtx, slot.inner, slot.nextCtx)
        val snippet = slot.inner.take(16)
        val chTag = shortChTag(chapterKey)
        if (pred == null) {
            slot.role = null
            slot.evaluated = true
            runCatching {
                HearBookLog.warn("对白", "ONNX $chTag Q${slot.index}「$snippet」推理返回空，回退规则")
            }
            return null
        }
        val cleanSpan = sanitizeRuntimeSpan(pred.speakerSpan)
        val isSfxOrPunct = isPurePunctOrSfxQuote(slot.inner)
        val isSelfVoc = cleanSpan != null && isSelfVocativeMismatch(slot.inner, cleanSpan)
        val hasSpeechVerb = SPEECH_VERB_TAIL_REGEX.containsMatchIn(slot.prevCtx)
        val (role, via) = when {
            isSfxOrPunct -> DialogRole.NARRATION to "sfx_narr"
            pred.narrationProb >= narrationThreshold -> DialogRole.NARRATION to "onnx_narr"
            cleanSpan != null && !isSelfVoc && pred.spanMargin >= marginThreshold -> {
                // 仅当非旁白且 margin 达高置信门槛时收录候选说话人（不注入任何性别票）
                if (pred.spanMargin >= ONNX_RECORD_MARGIN_THRESHOLD) {
                    bookGenderStore.recordOnnxSpeaker(
                        bookId = bookId,
                        rawSpan = cleanSpan,
                        contextText = pred.spanContextText,
                        spanCharStart = pred.spanCharStart,
                    )
                }
                val res = bookGenderStore.resolveSpeakerWithTrace(
                    bookId = bookId,
                    rawSpan = cleanSpan,
                    contextText = pred.spanContextText,
                    spanCharStart = pred.spanCharStart,
                )
                turnTracker?.recordExplicit(slot.index, cleanSpan, res.role)
                res.role to res.source
            }
            !hasSpeechVerb && turnTracker != null -> {
                val alt = turnTracker.tryAlternate(slot.index)
                if (alt != null) {
                    alt.second to if (isSelfVoc) "voc_alt" else "turn_alt"
                } else {
                    DialogRole.MALE to if (isSelfVoc) "voc_excluded" else "low_margin"
                }
            }
            else -> DialogRole.MALE to if (isSelfVoc) "voc_excluded" else "low_margin"
        }
        slot.role = role
        slot.evaluated = true
        runCatching {
            val mStr = if (pred.spanMargin.isFinite()) String.format(Locale.US, "%.2f", pred.spanMargin) else "-inf"
            val nStr = String.format(Locale.US, "%.2f", pred.narrationProb)
            val thStr = String.format(Locale.US, "%.2f", narrationThreshold)
            HearBookLog.info(
                "对白",
                "$engineTag(th=$thStr) $chTag Q${slot.index}「$snippet」span=${cleanSpan ?: "-"} m=$mStr narr=$nStr via=$via => $role",
            )
        }
        return role
    }

    /**
     * 严格分层引号匹配，杜绝短对白（如“好”“嗯”“走吧”）子串误命中长引号：
     * 1. 精确匹配（`qKey == fragKey`，含跳过括号后的键）绝对优先，先在 `[cursor, size)` 顺序查找，再回绕 `[0, cursor)`；
     * 2. 完整包含匹配（切片含整句引号 `fragKey.contains(qKey)` 且 `qKey.length >= 2`）；
     * 3. 片段子串匹配（`qKey.contains(fragKey)`）仅允许长引号被 TTS 切段后的不完整片段（缺开/闭引号），
     *    或长度 >= 6 的较长片段，完整短对白绝不借位匹配长引号。
     */
    private fun findMatchingSlotIndex(
        slots: List<ChapterQuoteSlot>,
        cursor: Int,
        fragKey: String,
        isSplitFragment: Boolean,
    ): Pair<Int, Boolean> {
        fun slotMatches(slot: ChapterQuoteSlot, predicate: (String) -> Boolean): Boolean {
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

        // 1. 精确匹配（命中完整引号，后续推进游标）
        val exact = search { qKey -> qKey == fragKey }
        if (exact >= 0) return exact to true

        // 2. 切片包含整条引号（例如带残余引导字符）
        val containsFull = search { qKey -> qKey.length >= 2 && fragKey.contains(qKey) }
        if (containsFull >= 0) return containsFull to true

        // 3. 长引号切段碎片匹配：完整短对白禁止进入此分支，防止“好”“嗯”串号到长对白
        if (isSplitFragment || fragKey.length >= 6) {
            val minLen = if (isSplitFragment) 2 else 6
            if (fragKey.length >= minLen) {
                val partial = search { qKey -> qKey.length > fragKey.length && qKey.contains(fragKey) }
                if (partial >= 0) return partial to false
            }
        }
        return -1 to false
    }

    /** 保留结构化切段职责（引号/标点/maxSegChars 与 sentenceIndex），供 ONNX 槽位命中路径复用 */
    private fun splitQuotePieces(
        chapterKey: String,
        cleanedSentences: List<String>,
        maxSegChars: Int,
        multiRoleEnabled: Boolean,
        dualGender: Boolean,
        splitFn: (String, Int) -> List<String>,
    ): List<ScriptPiece> = fallback.parseGroup(
        chapterKey = chapterKey,
        cleanedSentences = cleanedSentences,
        maxSegChars = maxSegChars,
        multiRoleEnabled = multiRoleEnabled,
        dualGender = dualGender,
        splitFn = splitFn,
    )

    override fun parseGroup(
        chapterKey: String,
        cleanedSentences: List<String>,
        maxSegChars: Int,
        multiRoleEnabled: Boolean,
        dualGender: Boolean,
        splitFn: (String, Int) -> List<String>,
    ): List<ScriptPiece> {
        val basePieces = splitQuotePieces(
            chapterKey = chapterKey,
            cleanedSentences = cleanedSentences,
            maxSegChars = maxSegChars,
            multiRoleEnabled = multiRoleEnabled,
            dualGender = dualGender,
            splitFn = splitFn,
        )
        if (!multiRoleEnabled || basePieces.isEmpty()) return basePieces

        val chapterIndex = synchronized(lock) { chapterCache[chapterKey] }

        // 已通过 prepareChapter 建立整章完整引号索引：按本组实际命中的槽位懒推理（首包仅推 0~2 句，不阻塞起播）
        if (chapterIndex != null && chapterIndex.slots.isNotEmpty()) {
            val slots = chapterIndex.slots
            var qCursor = 0
            return basePieces.map { piece ->
                val norm = WordPieceTokenizer.normalizeQuotes(WordPieceTokenizer.sanitize(piece.text)).trim()
                val hasOpen = norm.startsWith('“')
                val hasClose = norm.endsWith('”')
                val looksQuoted = piece.role != DialogRole.NARRATION || hasOpen || hasClose
                if (!looksQuoted) return@map piece

                val fragKey = normalizeMatchKey(norm)
                if (fragKey.isEmpty()) return@map piece

                val isSplitFragment = !(hasOpen && hasClose)
                val (matchedIdx, advanceNext) = findMatchingSlotIndex(
                    slots = slots,
                    cursor = qCursor,
                    fragKey = fragKey,
                    isSplitFragment = isSplitFragment,
                )
                if (matchedIdx >= 0) {
                    if (matchedIdx >= qCursor) {
                        qCursor = if (advanceNext) matchedIdx + 1 else matchedIdx
                    }
                    val resolved = evaluateSlot(chapterKey, chapterIndex.bookId, slots[matchedIdx], chapterIndex.turnTracker)
                    if (resolved != null) return@map piece.copy(role = resolved)
                } else if (piece.role != DialogRole.NARRATION) {
                    val snippet = norm.trim('“', '”').take(16)
                    runCatching {
                        HearBookLog.warn("对白", "ONNX ${shortChTag(chapterKey)} 槽位未命中「$snippet」回退规则=${piece.role}")
                    }
                }
                piece
            }
        }

        // 兜底路径（未调用 prepareChapter 的单组直调场景）
        val bookId = bookIdFromChapterKey(chapterKey)
        val fullText = WordPieceTokenizer.normalizeQuotes(
            WordPieceTokenizer.sanitize(cleanedSentences.joinToString(""))
        )
        if (bookId.isNotEmpty() && fullText.isNotBlank()) {
            bookGenderStore.ingestChapter(bookId, chapterKey, fullText)
        }

        var searchCursor = 0
        return basePieces.map { piece ->
            if (piece.role == DialogRole.NARRATION) return@map piece
            val sanitizedPiece = WordPieceTokenizer.normalizeQuotes(WordPieceTokenizer.sanitize(piece.text))
            val pos = fullText.indexOf(sanitizedPiece, searchCursor).let { found ->
                if (found >= 0) found else fullText.indexOf(sanitizedPiece)
            }
            if (pos >= 0) {
                searchCursor = (pos + sanitizedPiece.length).coerceAtMost(fullText.length)
            }

            val hasOpenQuote = sanitizedPiece.length >= 2 && sanitizedPiece.first() in "“「『\""
            val hasCloseQuote = sanitizedPiece.length >= 2 && sanitizedPiece.last() in "”」』\""
            val innerStartOffset = if (hasOpenQuote) 1 else 0
            val innerEndOffset = if (hasCloseQuote) sanitizedPiece.length - 1 else sanitizedPiece.length
            val innerQuote = if (innerEndOffset > innerStartOffset) {
                sanitizedPiece.substring(innerStartOffset, innerEndOffset)
            } else {
                sanitizedPiece
            }

            val prevCtx = if (pos >= 0) {
                val contentStart = (pos + innerStartOffset).coerceAtMost(fullText.length)
                fullText.substring((contentStart - WordPieceTokenizer.MAX_PREV_CHARS).coerceAtLeast(0), contentStart)
            } else {
                ""
            }
            val nextCtx = if (pos >= 0) {
                val contentEnd = (pos + innerEndOffset).coerceAtMost(fullText.length)
                fullText.substring(contentEnd, (contentEnd + WordPieceTokenizer.MAX_NEXT_CHARS).coerceAtMost(fullText.length))
            } else {
                ""
            }

            val cacheKey = "$chapterKey\u001F$prevCtx\u001F$innerQuote\u001F$nextCtx"
            val cached = synchronized(lock) { quoteCache[cacheKey] }
            if (cached != null) {
                return@map piece.copy(role = cached)
            }

            val pred = predictor.predict(prevCtx, innerQuote, nextCtx)
            val cleanSpan = sanitizeRuntimeSpan(pred?.speakerSpan)
            val resolved = when {
                pred == null -> piece.role
                pred.narrationProb >= narrationThreshold -> DialogRole.NARRATION
                cleanSpan != null && pred.spanMargin >= marginThreshold -> {
                    bookGenderStore.resolveSpeakerRole(
                        bookId = bookId,
                        rawSpan = cleanSpan,
                        contextText = pred.spanContextText,
                        spanCharStart = pred.spanCharStart,
                    )
                }
                else -> DialogRole.MALE
            }
            synchronized(lock) {
                if (quoteCache.size > 512) quoteCache.clear()
                quoteCache[cacheKey] = resolved
            }
            piece.copy(role = resolved)
        }
    }
}
