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
 * - [OnnxDialogScriptEngine]：下载 Stage 1 Span 模型后自动切换，采用「Stage 1 说话人 Span 抽取 +
 *   Stage 2 通用整书角色性别表 + 严格边界对话状态机」解耦架构，未确认说话人统一保守回退旁白（`NARRATION`）。
 */
internal interface DialogScriptEngine {
    /** 整章加载时的可选预处理钩子（规则引擎为空操作，ONNX 引擎优先用原始章节文本保持完整引号与真实段落换行） */
    fun prepareChapter(chapterKey: String, allSentences: List<String>, rawChapterText: String = "") {}

    /** 是否需要对整本书做一次性跨章角色表预热 */
    fun needsBookWarmup(bookId: String): Boolean = false

    /** 一次性预热整书角色性别表（按章去重，不重复计票） */
    fun warmupBook(bookId: String, chapters: List<Pair<String, String>>) {}

    /** 从磁盘加载整书角色性别表缓存，命中且已预热返回 true */
    fun loadBookCharacterCache(bookId: String, file: File, expectedModelPackId: String = ""): Boolean = false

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

    override fun loadBookCharacterCache(bookId: String, file: File, expectedModelPackId: String): Boolean =
        bookGenderStore.loadFromFile(bookId, file, expectedModelPackId)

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
 * 两阶段解耦 + 严格边界对话状态机策略：
 * - Stage 1（ONNX SQuAD 2.0 统一指针）：先判拟声/旁白（`narrationProb >= narrationThreshold`），
 *   再在合法叙述区（物理屏蔽引号内与 `nextCtx` 首个 `\n` 后）框出说话人 Span 与 `margin = spanLogit - clsLogit`；
 * - Stage 2（诚实三态整书角色表）：`margin >= marginThreshold`（默认 `4.0f`）时用安全查表（精确匹配/前补 1 字/称谓剥离，
 *   严禁危险子串）映射为 `FEMALE` / `MALE` / `UNKNOWN`；`margin < 4.0f` 的低分 span 严禁作为显式或称谓来源；
 * - 严格边界对话状态机：对紧邻无说话动词的隐式纯引号（`gap <= MAX_TURN_GAP_CHARS`、无多段叙述隔断、紧邻槽位），
 *   优先解析上句开头显式呼语应答（`turn_vocative`），其次在明确双人搭档间交替（`turn_alt`）；
 *   跨场/不确定/未知说话人统一诚实回退 `DialogRole.NARRATION`，绝不盲猜男声或女声。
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
        /** speaker-100M-NarrBal 沿用 0.30f（3 章真实交替对话实测 narration=0.30, margin=4.0 跳戏 18.27% / 19/104） */
        const val DEFAULT_NARRATION_THRESHOLD = 0.30f
        /** speaker-100M-NarrBal dev（1,450 条）标定阈值（fresh_test 1,828 条显式精确 P=0.9360；3 章真实跳戏率 18.27% vs margin=0.0 的 21.15%），同时作为高置信收录门槛 */
        const val DEFAULT_MARGIN_THRESHOLD = 4.0f
        const val MAX_SPAN_TOKENS = 6
        const val MAX_SPAN_CHARS = 6
        private const val MAX_RUNTIME_SPAN_CHARS = 8
        private const val MAX_CACHED_CHAPTERS = 4
        /** 严格对话状态机允许的最大相邻引号非空白旁白字数（超过视为切场/长描写，直接熔断重置） */
        internal const val MAX_TURN_GAP_CHARS = 28
        /** 连续隐式交替最大步数（防止长段无锚点对话滚雪球漂移） */
        private const val MAX_IMPLICIT_TURN_CHAIN = 4
        private val COMPLETE_QUOTE_REGEX = Regex("“([^“”\\n]{2,400})”")
        private val NON_WORD_REGEX = Regex("[^\\u4e00-\\u9fffA-Za-z0-9]+")
        private val SPEECH_VERB_TAIL_REGEX = Regex(
            "(?:说道|笑道|问道|答道|喊道|叫道|喝道|叹道|哼道|怒道|骂道|轻声|低声|沉声|冷声|开口|回应|反问|追问|嘀咕|喃喃|抱怨道|解释道|提醒道|催促道|[道说笑问喊叫喝答叹哼嚷])[：:]?\\s*“?$"
        )
        private val DIRTY_SPAN_CHAR_REGEX = Regex("[\\n\\r\\t，,。！？!?；;：:“”\"'（）()【】\\[\\]]")
        /** 纯标点/纯拟声引语（绝不含“嗯/哦/好/是/不/啊”等真实短对白），直判旁白避免强抓说话人（不影响朗读） */
        private val PURE_PUNCT_REGEX = Regex("^[\\s…—─━·・\\-.,!?！？。，、~～]+$")
        /** 最小线性兜底词表（补 jieba `o` 核心表未收的 `呼/呼呼/呸/呜呜` 等拟声；绝不含“嗯/哦/好/是/不/啊”等短对白） */
        private val SFX_FALLBACK_MULTI = arrayOf(
            "噼里啪啦", "咔嚓", "咔嗒", "啪嗒", "噗嗤", "扑通", "嘎吱", "咕噜", "哗啦",
            "轰隆", "哐当", "叮当", "咯咯", "沙沙", "哒哒", "嗒嗒",
        )
        private const val SFX_FALLBACK_SINGLE_CHARS = "呸呜吱呼嘶砰嘭咚刷唰嗡轰咔啪哗嗖咻滴嘀叮铃"
        private const val SFX_TRAILING_PUNCT_CHARS = "…—─━-!！?？。~～"
        private const val SFX_WORDS_ASSET = "sfx_words.txt"
        /** 仅剥离引语外围/中间的标点与拖长音符号，不删汉字本身 */
        private val SFX_WORD_DECORATION_REGEX = Regex("[\\s…—─━·・\\-_,.!?;:！？。，、；：~～“”\"'‘’「」『』]+")
        @Volatile
        private var sfxWordsOverride: Set<String>? = null
        /** 懒加载的 jieba `o` 类 173 核心拟声词表；缺失时打 warn 日志并返回空集，退回句式框架与正则兜底 */
        private val bundledSfxWords: Set<String> by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
            BundledLexiconLoader.loadWords(SFX_WORDS_ASSET)
        }
        private val sfxWords: Set<String> get() = sfxWordsOverride ?: bundledSfxWords
        /** 强拟声后缀框架（如 `“砰”的一声` / `“咔嚓”一响`，极少包正常对白） */
        private val SFX_STRONG_FRAME_SUFFIX_REGEX = Regex("^”?\\s*(?:的一声|了一声|一响)")
        /** 弱句式框架（如 `传来“…”` / `响起“…”` / `发出“…”` / `“…”的声音`，常夹带短呼喊对白，须校验严格拟声特征） */
        private val SFX_WEAK_FRAME_PREFIX_REGEX = Regex("(?:发出|传来|响起)\\s*“?$")
        private val SFX_WEAK_FRAME_SUFFIX_REGEX = Regex("^”?\\s*(?:的声音|的响声|的响)")
        /** 弱框架内允许视作拟声的严格字符集（不含易混口语/动词字，避免吞掉正常短对白） */
        private const val SFX_STRICT_ONOMATOPOEIA_CHARS =
            "呸呜吱呼嘶砰嘭咚咔嚓嗒啪噗嗤嘎咕噜哗轰隆哐叮咯哒刷唰嗡嗖咻滴嘀铃滋啦哩唧叽噼嘟哔铛锵哧啐嘤呱哌咧淅沥潺窸窣"
        /** 引号开头的显式呼语（用于拦截“自己喊自己”，如“崔秘书，…”≠崔子嫣、“禹哥，…”≠鳌禹） */
        private val LEADING_VOCATIVE_REGEX = Regex("^\\s*([\\u4e00-\\u9fffA-Za-z]{2,5})[，,！!？?、…—]")
        /** 单字亲属显式呼语（仅严格亲属称呼，绝不含“好/对/是/嗯/走”等普通口语词） */
        private val SINGLE_CHAR_KINSHIP_VOCATIVE_REGEX = Regex("^\\s*([姐妹妈娘姨婶姑哥弟爸爹叔伯爷舅])[，,！!？?、…—]")
        private const val SINGLE_CHAR_FEMALE_KINSHIP = "姐妹妈娘姨婶姑"
        private val VOCATIVE_FEMALE_KINSHIP_REGEX = Regex("^(?:[老大小表亲干阿]?[姐妹妈娘姨婶姑婆奶]|妈妈|奶奶|姑姑|嫂子|大嫂|表嫂|师娘|师母)$")
        private val VOCATIVE_MALE_KINSHIP_REGEX = Regex("^(?:[老大小表亲干阿]?[哥弟爸爹叔伯爷舅]|爸爸|弟弟|哥哥|爷爷|叔叔|舅舅|姑父|姨夫|姐夫|妹夫|老兄|兄弟)$")
        private val VOCATIVE_ROLE_SUFFIX_REGEX = Regex("(?:秘书|警官|医生|护士|教授|老师|老板|队长|经理|总监|主任|院长|局长|校长|师兄|师姐|师弟|师妹|师父|师叔|夫人|小姐|公子|少爷|王爷|公主|郡主|大人|前辈|道友|哥|姐|叔|伯|爷|姨|婶|弟|妹)$")

        /**
         * O(n) 无回溯拟声兜底匹配（替代原嵌套量词 `PURE_SFX_REGEX`，杜绝长串拖长音触发指数级 ReDoS）。
         */
        private fun matchesPureSfxFallback(text: String): Boolean {
            var end = text.length
            while (end > 0 && text[end - 1] in SFX_TRAILING_PUNCT_CHARS) {
                end--
            }
            if (end <= 0) return false
            var i = 0
            while (i < end) {
                var matchedMulti = false
                if (end - i >= 2) {
                    for (token in SFX_FALLBACK_MULTI) {
                        if (end - i >= token.length && text.regionMatches(i, token, 0, token.length)) {
                            i += token.length
                            matchedMulti = true
                            break
                        }
                    }
                }
                if (matchedMulti) continue
                if (text[i] in SFX_FALLBACK_SINGLE_CHARS) {
                    i++
                } else {
                    return false
                }
            }
            return true
        }

        /**
         * 拟声/纯标点三层拦截原因（仅判旁白不删字，保证连贯朗读）：
         * - `sfx_punct`：空串或纯标点
         * - `sfx_dict`：`sfx_words.txt`（jieba `o` 类 173 核心词）
         * - `sfx_frame`：区分强框架（`的一声/了一声/一响`）与弱框架（`传来/响起/发出/的声音` + 严格拟声特征）
         * - `sfx_fallback`：最小线性兜底（`呼/呼呼/呸/呜呜` 等）
         */
        internal fun classifySfxOrPunctReason(prevCtx: String, inner: String, nextCtx: String): String? {
            val t = inner.trim()
            if (t.isEmpty() || PURE_PUNCT_REGEX.matches(t)) return "sfx_punct"
            val coreWord = SFX_WORD_DECORATION_REGEX.replace(t, "")
            if (coreWord.isNotEmpty() && coreWord in sfxWords) return "sfx_dict"
            if (isFramedSfxQuote(prevCtx, t, nextCtx)) return "sfx_frame"
            if (matchesPureSfxFallback(t)) return "sfx_fallback"
            return null
        }

        internal fun isPurePunctOrSfxQuote(inner: String): Boolean {
            val t = inner.trim()
            if (t.isEmpty() || PURE_PUNCT_REGEX.matches(t)) return true
            val coreWord = SFX_WORD_DECORATION_REGEX.replace(t, "")
            if (coreWord.isNotEmpty() && coreWord in sfxWords) return true
            return matchesPureSfxFallback(t)
        }

        /** 只读访问已加载的拟声词集合，供测试与诊断核验，不暴露可变集合 */
        internal fun loadedSfxWords(): Set<String> = sfxWords

        /** 仅用于纯 JVM 单测显式注入词表；传 null 恢复生产默认加载 */
        internal fun setSfxWordsForTest(words: Set<String>?) {
            sfxWordsOverride = words
        }

        internal fun isFramedSfxQuote(prevCtx: String, inner: String, nextCtx: String): Boolean {
            val core = NON_WORD_REGEX.replace(inner, "")
            if (core.isEmpty() || core.length > 4) return false
            if (SFX_STRONG_FRAME_SUFFIX_REGEX.containsMatchIn(nextCtx)) {
                return matchesPureSfxFallback(core) || core.all { it in SFX_STRICT_ONOMATOPOEIA_CHARS }
            }
            if (SFX_WEAK_FRAME_SUFFIX_REGEX.containsMatchIn(nextCtx) || SFX_WEAK_FRAME_PREFIX_REGEX.containsMatchIn(prevCtx)) {
                return matchesPureSfxFallback(core) || core.all { it in SFX_STRICT_ONOMATOPOEIA_CHARS }
            }
            return false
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

    private data class AddresseeInfo(
        val key: String,
        val role: DialogRole?,
        val isGenericTitle: Boolean,
    )

    private class ChapterQuoteSlot(
        val index: Int,
        val matchKey: String,
        val strippedMatchKey: String,
        val prevCtx: String,
        val inner: String,
        val nextCtx: String,
        val quoteStart: Int,
        val quoteEnd: Int,
        val gapFromPrevChars: Int,
        val gapHasStandaloneNarrationLine: Boolean,
        @Volatile var evaluated: Boolean = false,
        @Volatile var role: DialogRole? = null,
    )

    private class ConversationTurnState {
        var lastSlotIndex: Int = -10
        var lastSpeakerKey: String = ""
        var lastRole: DialogRole? = null
        var prevSpeakerKey: String = ""
        var prevRole: DialogRole? = null
        var lastAddressee: AddresseeInfo? = null
        var implicitChainCount: Int = 0

        fun reset() {
            lastSlotIndex = -10
            lastSpeakerKey = ""
            lastRole = null
            prevSpeakerKey = ""
            prevRole = null
            lastAddressee = null
            implicitChainCount = 0
        }

        private fun isContinuous(
            slotIndex: Int,
            gapFromPrevChars: Int,
            gapHasStandaloneNarrationLine: Boolean,
        ): Boolean =
            slotIndex == lastSlotIndex + 1 &&
                gapFromPrevChars <= MAX_TURN_GAP_CHARS &&
                !gapHasStandaloneNarrationLine

        fun recordExplicit(
            slotIndex: Int,
            speakerKey: String,
            role: DialogRole?,
            isPronoun: Boolean,
            gapFromPrevChars: Int,
            gapHasStandaloneNarrationLine: Boolean,
            addressee: AddresseeInfo?,
        ) {
            val continuous = isContinuous(slotIndex, gapFromPrevChars, gapHasStandaloneNarrationLine)
            if (!continuous) {
                prevSpeakerKey = ""
                prevRole = null
            }

            // 同性别代词（他/她）承接当前说话人，绝不把搭档 prevSpeaker 顶掉
            if (isPronoun && role != null && lastRole == role && lastSpeakerKey.isNotEmpty() && continuous) {
                lastSlotIndex = slotIndex
                lastAddressee = addressee
                implicitChainCount = 0
                return
            }

            val effectiveKey = when {
                speakerKey.isNotBlank() -> speakerKey
                role == DialogRole.FEMALE -> "__pronoun_F"
                role == DialogRole.MALE -> "__pronoun_M"
                else -> {
                    recordUnresolvedWithAddressee(slotIndex, addressee)
                    return
                }
            }

            if (continuous && lastSpeakerKey.isNotEmpty() && effectiveKey != lastSpeakerKey) {
                prevSpeakerKey = lastSpeakerKey
                prevRole = lastRole
            }
            lastSlotIndex = slotIndex
            lastSpeakerKey = effectiveKey
            lastRole = role
            lastAddressee = addressee
            implicitChainCount = 0
        }

        fun tryResolveImplicit(
            slotIndex: Int,
            gapFromPrevChars: Int,
            gapHasStandaloneNarrationLine: Boolean,
            currentAddressee: AddresseeInfo?,
        ): Pair<DialogRole, String>? {
            val continuous = isContinuous(slotIndex, gapFromPrevChars, gapHasStandaloneNarrationLine)
            if (!continuous || implicitChainCount >= MAX_IMPLICIT_TURN_CHAIN) {
                recordUnresolvedWithAddressee(slotIndex, currentAddressee)
                return null
            }

            // 1. 优先响应上句开头显式呼语（解决三人场景如 褚澈 -> 周晓晓(“姐，…”) -> 姐姐）
            val addr = lastAddressee
            if (addr != null) {
                val matchesPrev = prevSpeakerKey.isNotEmpty() &&
                    (addr.key == prevSpeakerKey || (addr.isGenericTitle && addr.role != null && addr.role == prevRole))
                val resolvedRole = addr.role ?: if (matchesPrev) prevRole else null
                if (resolvedRole != null && resolvedRole != DialogRole.NARRATION) {
                    val nextKey = if (matchesPrev && prevSpeakerKey.isNotEmpty()) prevSpeakerKey else addr.key
                    prevSpeakerKey = lastSpeakerKey
                    prevRole = lastRole
                    lastSlotIndex = slotIndex
                    lastSpeakerKey = nextKey
                    lastRole = resolvedRole
                    lastAddressee = currentAddressee
                    implicitChainCount++
                    return resolvedRole to "turn_vocative"
                }
                // 上句明确喊了未知性别的第三人：阻断机械弹回 prevSpeaker，保守退旁白
                recordUnresolvedWithAddressee(slotIndex, currentAddressee)
                return null
            }

            // 2. 紧邻双人交替（必须有明确不同搭档且搭档性别已知）
            val altRole = prevRole
            if (
                prevSpeakerKey.isNotEmpty() &&
                lastSpeakerKey.isNotEmpty() &&
                prevSpeakerKey != lastSpeakerKey &&
                altRole != null &&
                altRole != DialogRole.NARRATION
            ) {
                val altKey = prevSpeakerKey
                prevSpeakerKey = lastSpeakerKey
                prevRole = lastRole
                lastSlotIndex = slotIndex
                lastSpeakerKey = altKey
                lastRole = altRole
                lastAddressee = currentAddressee
                implicitChainCount++
                return altRole to "turn_alt"
            }

            recordUnresolvedWithAddressee(slotIndex, currentAddressee)
            return null
        }

        fun recordUnresolvedWithAddressee(slotIndex: Int, addressee: AddresseeInfo?) {
            reset()
            if (addressee != null) {
                lastSlotIndex = slotIndex
                lastAddressee = addressee
            }
        }
    }

    private class ChapterQuoteIndex(
        val bookId: String,
        val slots: List<ChapterQuoteSlot>,
        val turnState: ConversationTurnState = ConversationTurnState(),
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

    override fun loadBookCharacterCache(bookId: String, file: File, expectedModelPackId: String): Boolean =
        bookGenderStore.loadFromFile(bookId, file, expectedModelPackId)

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
        var prevQuoteEnd = -1
        for (m in COMPLETE_QUOTE_REGEX.findAll(cleanText)) {
            val inner = m.groupValues[1]
            if (inner.length < 2) continue
            val qStart = m.range.first
            val qEnd = m.range.last
            val gapChars: Int
            val hasStandaloneNarrLine: Boolean
            if (prevQuoteEnd < 0) {
                gapChars = Int.MAX_VALUE
                hasStandaloneNarrLine = true
            } else {
                val between = if (qStart > prevQuoteEnd + 1) cleanText.substring(prevQuoteEnd + 1, qStart) else ""
                gapChars = between.count { !it.isWhitespace() }
                val lines = between.split('\n')
                var middleNonBlankLines = 0
                for (li in 1 until lines.lastIndex) {
                    if (lines[li].isNotBlank()) middleNonBlankLines++
                }
                hasStandaloneNarrLine = middleNonBlankLines >= 2
            }
            prevQuoteEnd = qEnd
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
                    quoteStart = qStart,
                    quoteEnd = qEnd,
                    gapFromPrevChars = gapChars,
                    gapHasStandaloneNarrationLine = hasStandaloneNarrLine,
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

    /**
     * 高精度提取引号开头的显式呼语对象（零误伤“好了，/其实，/等等，”等普通话语连接词）：
     * 1. 单字严格亲属呼语（姐/哥/妈/爸/爹/娘/叔/姨等）；
     * 2. 2~5 字显式性别称谓/亲属称呼、含角色后缀呼语（如 崔秘书/王老师），或整书角色表已知角色名。
     */
    private fun resolveLeadingAddressee(
        bookId: String,
        inner: String,
        currentSpeakerKey: String = "",
    ): AddresseeInfo? {
        SINGLE_CHAR_KINSHIP_VOCATIVE_REGEX.find(inner)?.let { m ->
            val ch = m.groupValues[1]
            val role = if (ch[0] in SINGLE_CHAR_FEMALE_KINSHIP) DialogRole.FEMALE else DialogRole.MALE
            return AddresseeInfo(key = ch, role = role, isGenericTitle = true)
        }
        val m = LEADING_VOCATIVE_REGEX.find(inner) ?: return null
        val voc = m.groupValues[1].trim()
        if (voc.length !in 2..5) return null

        val res = bookGenderStore.resolveSpeakerWithTrace(bookId, voc)
        val canonKey = res.canonicalKey.ifEmpty { voc }
        if (currentSpeakerKey.isNotEmpty() && canonKey == currentSpeakerKey) return null

        if (res.role != null && res.role != DialogRole.NARRATION) {
            val isGeneric = res.source == "title" &&
                (BookCharacterGenderStore.isPureGenericTitle(voc) ||
                    VOCATIVE_FEMALE_KINSHIP_REGEX.matches(voc) ||
                    VOCATIVE_MALE_KINSHIP_REGEX.matches(voc))
            return AddresseeInfo(key = canonKey, role = res.role, isGenericTitle = isGeneric)
        }
        if (VOCATIVE_FEMALE_KINSHIP_REGEX.matches(voc)) {
            return AddresseeInfo(key = voc, role = DialogRole.FEMALE, isGenericTitle = true)
        }
        if (VOCATIVE_MALE_KINSHIP_REGEX.matches(voc)) {
            return AddresseeInfo(key = voc, role = DialogRole.MALE, isGenericTitle = true)
        }
        // 已知角色（性别暂 UNKNOWN）或明确职业/身份呼语（如 崔秘书）：返回 role=null 以阻断错误弹回 prevSpeaker
        if (bookGenderStore.hasKnownCharacter(bookId, voc) || VOCATIVE_ROLE_SUFFIX_REGEX.containsMatchIn(voc)) {
            return AddresseeInfo(key = canonKey, role = null, isGenericTitle = false)
        }
        return null
    }

    private fun evaluateSlot(
        chapterKey: String,
        bookId: String,
        slot: ChapterQuoteSlot,
        turnState: ConversationTurnState,
    ): DialogRole? {
        if (slot.evaluated) return slot.role
        val pred = predictor.predict(slot.prevCtx, slot.inner, slot.nextCtx)
        val snippet = slot.inner.take(16)
        val chTag = shortChTag(chapterKey)
        if (pred == null) {
            synchronized(turnState) {
                if (slot.evaluated) return slot.role
                turnState.reset()
                slot.role = null
                slot.evaluated = true
            }
            runCatching {
                HearBookLog.warn("对白", "ONNX $chTag Q${slot.index}「$snippet」推理返回空，回退规则")
            }
            return null
        }
        val cleanSpan = sanitizeRuntimeSpan(pred.speakerSpan)
        val sfxReason = classifySfxOrPunctReason(slot.prevCtx, slot.inner, slot.nextCtx)
        val isSelfVoc = cleanSpan != null && isSelfVocativeMismatch(slot.inner, cleanSpan)
        val hasSpeechVerb = SPEECH_VERB_TAIL_REGEX.containsMatchIn(slot.prevCtx)

        val (role, via) = synchronized(turnState) {
            if (slot.evaluated) return slot.role
            val computed: Pair<DialogRole, String> = when {
                sfxReason != null -> {
                    turnState.reset()
                    DialogRole.NARRATION to sfxReason
                }
                pred.narrationProb >= narrationThreshold -> {
                    turnState.reset()
                    DialogRole.NARRATION to "onnx_narr"
                }
                cleanSpan != null && !isSelfVoc && pred.spanMargin >= marginThreshold -> {
                    // 非旁白且 margin 达高置信门槛（默认 4.0f）时收录候选说话人（不注入性别票）
                    bookGenderStore.recordOnnxSpeaker(
                        bookId = bookId,
                        rawSpan = cleanSpan,
                        contextText = pred.spanContextText,
                        spanCharStart = pred.spanCharStart,
                    )
                    val res = bookGenderStore.resolveSpeakerWithTrace(
                        bookId = bookId,
                        rawSpan = cleanSpan,
                        contextText = pred.spanContextText,
                        spanCharStart = pred.spanCharStart,
                    )
                    val isPronoun = res.source == "pronoun"
                    val speakerKey = res.canonicalKey.ifEmpty { if (isPronoun) "" else cleanSpan }
                    val addressee = resolveLeadingAddressee(bookId, slot.inner, currentSpeakerKey = speakerKey)
                    turnState.recordExplicit(
                        slotIndex = slot.index,
                        speakerKey = speakerKey,
                        role = res.role,
                        isPronoun = isPronoun,
                        gapFromPrevChars = slot.gapFromPrevChars,
                        gapHasStandaloneNarrationLine = slot.gapHasStandaloneNarrationLine,
                        addressee = addressee,
                    )
                    if (res.role != null && res.role != DialogRole.NARRATION) {
                        res.role to res.source
                    } else {
                        DialogRole.NARRATION to "unknown_narr"
                    }
                }
                isSelfVoc -> {
                    val addressee = resolveLeadingAddressee(bookId, slot.inner)
                    turnState.recordUnresolvedWithAddressee(slot.index, addressee)
                    DialogRole.NARRATION to "voc_excluded"
                }
                !hasSpeechVerb -> {
                    // 仅对紧邻、无说话动词的隐式纯引号尝试严格对话状态机（呼语应答 / 双人交替）；
                    // 严禁采信 margin < marginThreshold 的垃圾 raw_span
                    val addressee = resolveLeadingAddressee(bookId, slot.inner)
                    turnState.tryResolveImplicit(
                        slotIndex = slot.index,
                        gapFromPrevChars = slot.gapFromPrevChars,
                        gapHasStandaloneNarrationLine = slot.gapHasStandaloneNarrationLine,
                        currentAddressee = addressee,
                    ) ?: (DialogRole.NARRATION to "low_margin")
                }
                else -> {
                    val addressee = resolveLeadingAddressee(bookId, slot.inner)
                    turnState.recordUnresolvedWithAddressee(slot.index, addressee)
                    DialogRole.NARRATION to "low_margin"
                }
            }
            slot.role = computed.first
            slot.evaluated = true
            computed
        }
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
                    val resolved = evaluateSlot(chapterKey, chapterIndex.bookId, slots[matchedIdx], chapterIndex.turnState)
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
            val isSfxOrPunct = classifySfxOrPunctReason(prevCtx, innerQuote, nextCtx) != null
            val isSelfVoc = cleanSpan != null && isSelfVocativeMismatch(innerQuote, cleanSpan)
            val resolved = when {
                isSfxOrPunct -> DialogRole.NARRATION
                pred == null -> piece.role
                pred.narrationProb >= narrationThreshold -> DialogRole.NARRATION
                cleanSpan != null && !isSelfVoc && pred.spanMargin >= marginThreshold -> {
                    bookGenderStore.recordOnnxSpeaker(
                        bookId = bookId,
                        rawSpan = cleanSpan,
                        contextText = pred.spanContextText,
                        spanCharStart = pred.spanCharStart,
                    )
                    bookGenderStore.resolveSpeakerRole(
                        bookId = bookId,
                        rawSpan = cleanSpan,
                        contextText = pred.spanContextText,
                        spanCharStart = pred.spanCharStart,
                    ) ?: DialogRole.NARRATION
                }
                else -> DialogRole.NARRATION
            }
            synchronized(lock) {
                if (quoteCache.size > 512) quoteCache.clear()
                quoteCache[cacheKey] = resolved
            }
            piece.copy(role = resolved)
        }
    }
}
