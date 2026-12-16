package com.github.maplesukid.lreader.hearbook.audio

import kotlin.math.abs

/**
 * 整组/整章级别的有状态对白剧本解析器：
 * - 先在完整句子流上做引号配对（支持跨句未闭合长对话）与角色分配，最后再按 ONNX 长度上限切段，
 *   彻底避免先切段导致半边引号失效、长对话退回旁白的问题；
 * - 内置假对话过滤（专有名词/强调词、非说话动词前缀、高频碎切降级）；
 * - 支持本句强线索、前句上下文线索、以及连续纯引号一问一答的自然角色交替。
 */
internal object DialogScriptParser {

    enum class DialogRole { NARRATION, MALE, FEMALE }

    data class DialogSpan(val text: String, val role: DialogRole)

    data class ScriptPiece(
        val sentenceIndex: Int,
        val text: String,
        val role: DialogRole,
    )

    private val DIALOG_QUOTE_REGEX = Regex("""“[^”]+”|「[^」]+」|『[^』]+』|"[^"]+"""")
    private val NON_SPEECH_PREFIX_REGEX =
        Regex("""(?:叫做|称为|名为|所谓|写着|刻着|显示|弹出|标着|印着|提示|命名为|号称|叫|称)[：:\s]*$""")
    private val FEMALE_CUE_REGEX =
        Regex("""她[说道笑问喊叫冷轻叹点头摇微低哭怒骂哼回]|[少老]?女子|少女|女人|姑娘|师姐|师妹|姐姐|妹妹|小姐|夫人|母亲|女孩|女生|美人|仙子|魔女|圣女|皇后|公主|太后|丫鬟|女修""")
    private val MALE_CUE_REGEX =
        Regex("""他[说道笑问喊叫冷轻叹点头摇微低怒骂哼回]|[少老]?男子|少年|男人|大汉|老者|老头|师兄|师弟|兄长|公子|少爷|父亲|男孩|男生|青年|汉子|壮汉|皇帝|皇子|王爷|将军|老爷|长老|男修""")

    private const val OPEN_QUOTES = "“「『\""
    private const val CLOSE_QUOTES = "”」』\""

    private fun isFakeDialog(fullText: String, start: Int, endInclusive: Int): Boolean {
        val raw = fullText.substring(start, endInclusive + 1)
        val inner = if (raw.length >= 2) raw.substring(1, raw.length - 1).trim() else raw.trim()
        if (inner.isEmpty()) return true
        // 短词（<=5字）且不含任何句末或停顿标点，大概率是专有名词/强调词（如“筑基期”“系统”）
        if (inner.length <= 5 && inner.none { it in "。！？…!?，," }) return true
        // 引号前紧跟非说话动词（如 所谓“...” / 刻着“...”）
        val prefixStart = (start - 8).coerceAtLeast(0)
        val prefix = fullText.substring(prefixStart, start)
        if (NON_SPEECH_PREFIX_REGEX.containsMatchIn(prefix)) return true
        return false
    }

    private fun inferRoleFromText(
        fullText: String,
        quoteStart: Int,
        quoteEndInclusive: Int,
        prevContext: String,
        lastDialogRole: DialogRole?,
        isPureLeadingQuote: Boolean,
        dualGender: Boolean,
    ): DialogRole {
        val localBefore = fullText.substring((quoteStart - 24).coerceAtLeast(0), quoteStart)
        val localAfter = fullText.substring(
            (quoteEndInclusive + 1).coerceAtMost(fullText.length),
            (quoteEndInclusive + 1 + 16).coerceAtMost(fullText.length),
        )
        val localCtx = "$localBefore $localAfter"
        val fLocal = FEMALE_CUE_REGEX.findAll(localCtx).lastOrNull()
        val mLocal = MALE_CUE_REGEX.findAll(localCtx).lastOrNull()
        if (fLocal != null && mLocal == null) return DialogRole.FEMALE
        if (mLocal != null && fLocal == null) return DialogRole.MALE
        if (fLocal != null && mLocal != null) {
            val quotePos = localBefore.length
            val fDist = abs(fLocal.range.first - quotePos)
            val mDist = abs(mLocal.range.first - quotePos)
            return if (fDist < mDist) DialogRole.FEMALE else DialogRole.MALE
        }

        // 连续纯引号对话（一问一答）：本句以引号开头且无本句主语线索，上一句刚以对话结束 -> 自然交替
        if (dualGender && isPureLeadingQuote && lastDialogRole != null) {
            return if (lastDialogRole == DialogRole.FEMALE) DialogRole.MALE else DialogRole.FEMALE
        }

        if (prevContext.isNotEmpty()) {
            val prevTail = prevContext.takeLast(32)
            val fPrev = FEMALE_CUE_REGEX.findAll(prevTail).lastOrNull()
            val mPrev = MALE_CUE_REGEX.findAll(prevTail).lastOrNull()
            if (fPrev != null && mPrev == null) return DialogRole.FEMALE
            if (mPrev != null && fPrev == null) return DialogRole.MALE
            if (fPrev != null && mPrev != null) {
                return if (fPrev.range.last > mPrev.range.last) DialogRole.FEMALE else DialogRole.MALE
            }
        }
        return DialogRole.MALE
    }

    /** 单句便捷入口（兼容已有单测与单句调用） */
    fun splitSingleSentence(
        text: String,
        prevContext: String = "",
        lastDialogRole: DialogRole? = null,
        dualGender: Boolean = true,
    ): List<DialogSpan> {
        val state = ParseState(prevSentence = prevContext, lastDialogRole = lastDialogRole)
        return parseSentenceStateful(text, state, dualGender)
    }

    private data class ParseState(
        var inQuote: Boolean = false,
        var openQuoteRole: DialogRole = DialogRole.MALE,
        var lastDialogRole: DialogRole? = null,
        var prevSentence: String = "",
    )

    private fun mergeAdjacent(raw: List<DialogSpan>): List<DialogSpan> {
        if (raw.size <= 1) return raw
        val merged = ArrayList<DialogSpan>(raw.size)
        for (sp in raw) {
            val last = merged.lastOrNull()
            if (last != null && last.role == sp.role) {
                merged[merged.lastIndex] = DialogSpan(last.text + sp.text, last.role)
            } else {
                merged.add(sp)
            }
        }
        return merged
    }

    private fun parseSentenceStateful(
        text: String,
        state: ParseState,
        dualGender: Boolean,
    ): List<DialogSpan> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()

        val rawSpans = ArrayList<DialogSpan>(4)
        var workText = trimmed
        var sentenceEndedWithDialog = false
        var sentenceLastDialogRole: DialogRole? = null

        // 1. 若上一句引号尚未闭合，先在本句寻找闭合右引号
        if (state.inQuote) {
            val closeIdx = workText.indexOfFirst { it in CLOSE_QUOTES }
            if (closeIdx < 0) {
                // 整句仍在同一个跨句对话内
                state.prevSentence = trimmed
                state.lastDialogRole = state.openQuoteRole
                return listOf(DialogSpan(trimmed, state.openQuoteRole))
            } else {
                val part = workText.substring(0, closeIdx + 1).trim()
                if (part.isNotEmpty()) {
                    rawSpans.add(DialogSpan(part, state.openQuoteRole))
                    sentenceLastDialogRole = state.openQuoteRole
                }
                state.inQuote = false
                workText = workText.substring(closeIdx + 1).trim()
                if (workText.isEmpty()) {
                    state.prevSentence = trimmed
                    state.lastDialogRole = sentenceLastDialogRole
                    return mergeAdjacent(rawSpans)
                }
            }
        }

        // 2. 在剩余文本中匹配完整引号对
        val matches = DIALOG_QUOTE_REGEX.findAll(workText).toList()
        val realDialogs = matches.filterNot { isFakeDialog(workText, it.range.first, it.range.last) }

        // 检查末尾是否存在未闭合左引号（跨句长对话起点）
        val lastCoveredEnd = matches.lastOrNull()?.range?.last ?: -1
        val tailAfterMatches = if (lastCoveredEnd + 1 < workText.length) {
            workText.substring(lastCoveredEnd + 1)
        } else {
            ""
        }
        val unclosedRel = tailAfterMatches.indexOfFirst { it in OPEN_QUOTES }
        val unclosedAbs = if (unclosedRel >= 0) lastCoveredEnd + 1 + unclosedRel else -1

        // 若单句内有 >=3 段极短对话碎片且无未闭合长对话，整句降级旁白防鬼畜
        if (realDialogs.size >= 3 && unclosedAbs < 0) {
            val avgLen = realDialogs.sumOf { (it.value.length - 2).coerceAtLeast(0) } / realDialogs.size
            if (avgLen <= 8) {
                rawSpans.add(DialogSpan(workText, DialogRole.NARRATION))
                state.prevSentence = trimmed
                state.lastDialogRole = null
                return mergeAdjacent(rawSpans)
            }
        }

        var cursor = 0
        for ((idx, m) in realDialogs.withIndex()) {
            if (m.range.first > cursor) {
                val narr = workText.substring(cursor, m.range.first).trim()
                if (narr.isNotEmpty()) rawSpans.add(DialogSpan(narr, DialogRole.NARRATION))
            }
            val dlg = m.value.trim()
            if (dlg.isNotEmpty()) {
                val isPureLeading = idx == 0 && m.range.first == 0 && workText.substring(m.range.last + 1).isBlank()
                val role = inferRoleFromText(
                    fullText = workText,
                    quoteStart = m.range.first,
                    quoteEndInclusive = m.range.last,
                    prevContext = state.prevSentence,
                    lastDialogRole = sentenceLastDialogRole ?: state.lastDialogRole,
                    isPureLeadingQuote = isPureLeading,
                    dualGender = dualGender,
                )
                rawSpans.add(DialogSpan(dlg, role))
                sentenceLastDialogRole = role
                if (m.range.last == workText.lastIndex) sentenceEndedWithDialog = true
            }
            cursor = m.range.last + 1
        }

        // 3. 处理末尾未闭合左引号（开启跨句对话状态）
        if (unclosedAbs >= cursor) {
            if (unclosedAbs > cursor) {
                val narr = workText.substring(cursor, unclosedAbs).trim()
                if (narr.isNotEmpty()) rawSpans.add(DialogSpan(narr, DialogRole.NARRATION))
            }
            val openPart = workText.substring(unclosedAbs).trim()
            if (openPart.isNotEmpty()) {
                val isPureLeading = unclosedAbs == 0 && realDialogs.isEmpty()
                val role = inferRoleFromText(
                    fullText = workText,
                    quoteStart = unclosedAbs,
                    quoteEndInclusive = workText.lastIndex,
                    prevContext = state.prevSentence,
                    lastDialogRole = sentenceLastDialogRole ?: state.lastDialogRole,
                    isPureLeadingQuote = isPureLeading,
                    dualGender = dualGender,
                )
                rawSpans.add(DialogSpan(openPart, role))
                state.inQuote = true
                state.openQuoteRole = role
                sentenceLastDialogRole = role
                sentenceEndedWithDialog = true
            }
        } else if (cursor < workText.length) {
            val tail = workText.substring(cursor).trim()
            if (tail.isNotEmpty()) rawSpans.add(DialogSpan(tail, DialogRole.NARRATION))
        }

        state.prevSentence = trimmed
        state.lastDialogRole = if (sentenceEndedWithDialog || sentenceLastDialogRole != null) {
            sentenceLastDialogRole
        } else {
            null
        }
        return if (rawSpans.isEmpty()) listOf(DialogSpan(trimmed, DialogRole.NARRATION)) else mergeAdjacent(rawSpans)
    }

    /**
     * 对整组句子先做跨句有状态角色切分，再按 [maxSegChars] 切分为可直接送入 ONNX 合成的片段序列。
     */
    fun parseGroup(
        cleanedSentences: List<String>,
        maxSegChars: Int,
        multiRoleEnabled: Boolean,
        dualGender: Boolean,
        splitFn: (String, Int) -> List<String>,
    ): List<ScriptPiece> {
        val out = ArrayList<ScriptPiece>(cleanedSentences.size * 2)
        val state = ParseState()
        for ((si, text) in cleanedSentences.withIndex()) {
            if (text.isBlank()) continue
            val spans = if (multiRoleEnabled) {
                parseSentenceStateful(text, state, dualGender)
            } else {
                listOf(DialogSpan(text, DialogRole.NARRATION))
            }
            for (sp in spans) {
                val segs = splitFn(sp.text, maxSegChars)
                for (seg in segs) {
                    if (seg.isNotBlank()) {
                        out.add(ScriptPiece(sentenceIndex = si, text = seg, role = sp.role))
                    }
                }
            }
        }
        return out
    }
}
