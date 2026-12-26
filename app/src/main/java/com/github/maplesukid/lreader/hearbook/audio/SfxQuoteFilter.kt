package com.github.maplesukid.lreader.hearbook.audio

/**
 * 纯标点与拟声引语三层拦截器（仅判旁白不删字，保证连贯朗读）：
 * 1. `sfx_punct`：空串或纯标点（如 `……`、`——`）；
 * 2. `sfx_dict`：`assets/sfx_words.txt`（jieba `o` 类 173 核心拟声词）；
 * 3. `sfx_frame`：拟声框架（强后缀 `的一声/了一声/一响`，弱框架 `传来/响起/发出/的声音` 辅以严格拟声字符校验）；
 * 4. `sfx_fallback`：O(n) 无回溯最小线性兜底（`呼/呼呼/呸/呜呜` 等；绝不含 `嗯/哦/好/是/不/啊` 等真实短对白）。
 */
internal object SfxQuoteFilter {

    /** 拟声前后文框架探测半径（足够覆盖 `发出/传来/响起` 与 `的一声/的声音`） */
    const val CONTEXT_WINDOW_CHARS = 32

    private const val SFX_WORDS_ASSET = "sfx_words.txt"
    private const val SFX_FALLBACK_SINGLE_CHARS = "呸呜吱呼嘶砰嘭咚刷唰嗡轰咔啪哗嗖咻滴嘀叮铃"
    private const val SFX_TRAILING_PUNCT_CHARS = "…—─━-!！?？。~～"
    private const val SFX_STRICT_ONOMATOPOEIA_CHARS =
        "呸呜吱呼嘶砰嘭咚咔嚓嗒啪噗嗤嘎咕噜哗轰隆哐叮咯哒刷唰嗡嗖咻滴嘀铃滋啦哩唧叽噼嘟哔铛锵哧啐嘤呱哌咧淅沥潺窸窣"

    private val SFX_FALLBACK_MULTI = arrayOf(
        "噼里啪啦", "咔嚓", "咔嗒", "啪嗒", "噗嗤", "扑通", "嘎吱", "咕噜", "哗啦",
        "轰隆", "哐当", "叮当", "咯咯", "沙沙", "哒哒", "嗒嗒",
    )

    private val NON_WORD_REGEX = Regex("[^\\u4e00-\\u9fffA-Za-z0-9]+")
    private val PURE_PUNCT_REGEX = Regex("^[\\s…—─━·・\\-.,!?！？。，、~～]+$")
    private val SFX_WORD_DECORATION_REGEX = Regex("[\\s…—─━·・\\-_,.!?;:！？。，、；：~～“”\"'‘’「」『』]+")
    private val SFX_STRONG_FRAME_SUFFIX_REGEX = Regex("^”?\\s*(?:的一声|了一声|一响)")
    private val SFX_WEAK_FRAME_PREFIX_REGEX = Regex("(?:发出|传来|响起)\\s*“?$")
    private val SFX_WEAK_FRAME_SUFFIX_REGEX = Regex("^”?\\s*(?:的声音|的响声|的响)")

    @Volatile
    private var sfxWordsOverride: Set<String>? = null

    private val bundledSfxWords: Set<String> by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        BundledLexiconLoader.loadWords(SFX_WORDS_ASSET)
    }

    private val sfxWords: Set<String> get() = sfxWordsOverride ?: bundledSfxWords

    /** O(n) 无回溯拟声兜底匹配，杜绝长串拖长音触发正则回溯。 */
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

    fun classifySfxOrPunctReason(prevCtx: String, inner: String, nextCtx: String): String? {
        val t = inner.trim()
        if (t.isEmpty() || PURE_PUNCT_REGEX.matches(t)) return "sfx_punct"
        val coreWord = SFX_WORD_DECORATION_REGEX.replace(t, "")
        if (coreWord.isNotEmpty() && coreWord in sfxWords) return "sfx_dict"
        if (isFramedSfxQuote(prevCtx, t, nextCtx)) return "sfx_frame"
        if (matchesPureSfxFallback(t)) return "sfx_fallback"
        return null
    }

    fun isPurePunctOrSfxQuote(inner: String): Boolean {
        val t = inner.trim()
        if (t.isEmpty() || PURE_PUNCT_REGEX.matches(t)) return true
        val coreWord = SFX_WORD_DECORATION_REGEX.replace(t, "")
        if (coreWord.isNotEmpty() && coreWord in sfxWords) return true
        return matchesPureSfxFallback(t)
    }

    fun isFramedSfxQuote(prevCtx: String, inner: String, nextCtx: String): Boolean {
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

    /** 只读访问已加载的拟声词集合，供测试与诊断核验 */
    fun loadedSfxWords(): Set<String> = sfxWords

    /** 仅用于纯 JVM 单测显式注入词表；传 null 恢复生产默认加载 */
    fun setSfxWordsForTest(words: Set<String>?) {
        sfxWordsOverride = words
    }
}
