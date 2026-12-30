package com.github.maplesukid.lreader.hearbook.audio

/**
 * 整章级 Span-First 结构化引号切分器：
 * - 在整章完整句子流上做一次线性扫描，统一识别 `“”`、`「」`、`『』` 与半角 `"` 引号对，
 *   为跨句、跨段、跨 TTS 分组的长对白分配同一个 [QuoteGroup.id]，彻底消除分组腰斩长对白的问题；
 * - 内置**漏闭引号自愈**（Unclosed-Quote Self-Healing）：网文校对版偶尔漏打右引号 `”` 时，
 *   一旦遇到同类型新左引号或连续跨句超出上限 [MAX_CROSS_SENTENCE_QUOTE]，自动回滚误吞的后续叙述句为旁白，
 *   杜绝“漏一个右引号导致后半章旁白与对白全部颠倒”的灾难；
 * - 供 [SpeakerV5DialogScriptEngine] 与 [BookRuleDialogScriptEngine] 共享，替代脆弱的“规则先切碎再字符串模糊撞槽位”。
 */
internal object ChapterQuoteSlicer {

    /** 单段跨句对话最多允许跨越的句子数；超过仍未见右引号视为漏闭引号触发自愈 */
    const val MAX_CROSS_SENTENCE_QUOTE = 10

    /** 章末未闭合引号触发自愈的最小跨句数（保留短片段单测/截断组的跨句容错） */
    const val MAX_EOF_UNCLOSED_SPAN = 6

    data class QuoteSlice(
        val sentenceIndex: Int,
        val text: String,
        val isQuoted: Boolean,
        val quoteGroupId: Int = -1,
    )

    data class QuoteGroup(
        val id: Int,
        val startSentence: Int,
        val endSentence: Int,
        val fullInnerText: String,
        val closed: Boolean,
    )

    data class ChapterPlan(
        val sentences: List<String>,
        val slicesBySentence: List<List<QuoteSlice>>,
        val quoteGroups: List<QuoteGroup>,
        /** 每句开始前是否处于跨句未闭合引号内（>=0 为 quoteGroupId，-1 为旁白态） */
        val openGroupAtSentenceStart: IntArray,
        /** 每句开始前未闭合引号使用的开引号字符（'\u0000' 表示无） */
        val openQuoteCharAtSentenceStart: CharArray,
    )

    private class MutableGroup(
        val id: Int,
        val startSentence: Int,
        var endSentence: Int,
        val parts: ArrayList<String>,
        var closed: Boolean,
    )

    private fun isDirectionalOpen(ch: Char): Boolean =
        ch == '“' || ch == '「' || ch == '『'

    private fun isOpenQuote(ch: Char): Boolean =
        isDirectionalOpen(ch) || ch == '"'

    private fun matchingClose(openCh: Char): Char = when (openCh) {
        '“' -> '”'
        '「' -> '」'
        '『' -> '』'
        '"' -> '"'
        else -> '\u0000'
    }

    private fun stripOuterQuotes(raw: String): String {
        var s = raw.trim()
        if (s.isNotEmpty() && isOpenQuote(s.first())) {
            s = s.substring(1)
        }
        if (s.isNotEmpty()) {
            val last = s.last()
            if (last == '”' || last == '」' || last == '』' || last == '"') {
                s = s.substring(0, s.length - 1)
            }
        }
        return s.trim()
    }

    private fun mergeAdjacentNarration(slices: MutableList<QuoteSlice>) {
        if (slices.size <= 1) return
        var i = 0
        while (i < slices.size - 1) {
            val a = slices[i]
            val b = slices[i + 1]
            if (!a.isQuoted && !b.isQuoted) {
                slices[i] = a.copy(text = a.text + b.text)
                slices.removeAt(i + 1)
            } else {
                i++
            }
        }
    }

    /**
     * 对整章句子流做一次 Span-First 引号切分，返回逐句切片与整章引号组列表。
     */
    fun sliceChapter(sentences: List<String>): ChapterPlan {
        val n = sentences.size
        if (n == 0) {
            return ChapterPlan(
                sentences = emptyList(),
                slicesBySentence = emptyList(),
                quoteGroups = emptyList(),
                openGroupAtSentenceStart = IntArray(0),
                openQuoteCharAtSentenceStart = CharArray(0),
            )
        }

        val slicesBySentence = ArrayList<MutableList<QuoteSlice>>(n).apply {
            repeat(n) { add(ArrayList(3)) }
        }
        val openGroupAtStart = IntArray(n) { -1 }
        val openCharAtStart = CharArray(n) { '\u0000' }

        val groups = ArrayList<MutableGroup>()
        var activeGroup: MutableGroup? = null
        var openChar = '\u0000'
        // 记录跨越到后续句子的“待确认续段”：(sentenceIndex, sliceRef)；一旦触发漏闭引号自愈即回滚为旁白
        val pendingContinuations = ArrayList<Pair<Int, QuoteSlice>>()

        fun emitSlice(sIdx: Int, rawText: String, isQuoted: Boolean, gid: Int): QuoteSlice? {
            val t = rawText.trim()
            if (t.isEmpty()) return null
            val slice = QuoteSlice(
                sentenceIndex = sIdx,
                text = t,
                isQuoted = isQuoted,
                quoteGroupId = if (isQuoted) gid else -1,
            )
            slicesBySentence[sIdx].add(slice)
            return slice
        }

        fun finalizeActiveGroup(closed: Boolean) {
            val g = activeGroup ?: return
            g.closed = closed
            activeGroup = null
            openChar = '\u0000'
            pendingContinuations.clear()
        }

        fun healUnclosedQuote(currentSentenceIdx: Int) {
            val g = activeGroup ?: return
            val touchedSentences = HashSet<Int>()
            for ((sIdx, targetSlice) in pendingContinuations) {
                val list = slicesBySentence[sIdx]
                val pos = list.indexOfFirst { it === targetSlice }
                if (pos >= 0) {
                    list[pos] = targetSlice.copy(isQuoted = false, quoteGroupId = -1)
                    touchedSentences.add(sIdx)
                }
            }
            for (sIdx in touchedSentences) {
                mergeAdjacentNarration(slicesBySentence[sIdx])
            }
            // 回滚后续句的句首引号态，避免下游重切分误判
            val healEnd = minOf(currentSentenceIdx, n - 1)
            for (sIdx in (g.startSentence + 1)..healEnd) {
                if (openGroupAtStart[sIdx] == g.id) {
                    openGroupAtStart[sIdx] = -1
                    openCharAtStart[sIdx] = '\u0000'
                }
            }
            // 重新用 startSentence 里保留的切片重建该组文本
            g.parts.clear()
            for (sl in slicesBySentence[g.startSentence]) {
                if (sl.isQuoted && sl.quoteGroupId == g.id) {
                    g.parts.add(sl.text)
                }
            }
            g.endSentence = g.startSentence
            finalizeActiveGroup(closed = false)
        }

        for (sIdx in 0 until n) {
            // 跨句超限自愈：超过 MAX_CROSS_SENTENCE_QUOTE 句仍未闭合，回滚续段
            val curOpen = activeGroup
            if (curOpen != null && (sIdx - curOpen.startSentence) >= MAX_CROSS_SENTENCE_QUOTE) {
                healUnclosedQuote(sIdx - 1)
            }

            openGroupAtStart[sIdx] = activeGroup?.id ?: -1
            openCharAtStart[sIdx] = openChar

            val text = sentences[sIdx]
            if (text.isBlank()) continue

            var cursor = 0
            val len = text.length
            while (cursor < len) {
                val g = activeGroup
                if (g == null) {
                    // 寻找下一个开引号
                    var openPos = -1
                    for (i in cursor until len) {
                        if (isOpenQuote(text[i])) {
                            openPos = i
                            break
                        }
                    }
                    if (openPos < 0) {
                        emitSlice(sIdx, text.substring(cursor), isQuoted = false, gid = -1)
                        break
                    }
                    if (openPos > cursor) {
                        emitSlice(sIdx, text.substring(cursor, openPos), isQuoted = false, gid = -1)
                    }
                    val newGroup = MutableGroup(
                        id = groups.size,
                        startSentence = sIdx,
                        endSentence = sIdx,
                        parts = ArrayList(2),
                        closed = false,
                    )
                    groups.add(newGroup)
                    activeGroup = newGroup
                    openChar = text[openPos]
                    pendingContinuations.clear()

                    // 在当前句中继续向后寻找匹配闭引号或同类型重复开引号（自愈）
                    val closeCh = matchingClose(openChar)
                    var closePos = -1
                    var repeatOpenPos = -1
                    for (i in (openPos + 1) until len) {
                        val ch = text[i]
                        if (ch == closeCh) {
                            closePos = i
                            break
                        }
                        if ((openChar != '"' && ch == openChar) || (openChar == '"' && isDirectionalOpen(ch))) {
                            repeatOpenPos = i
                            break
                        }
                    }
                    if (closePos >= 0) {
                        val qSliceText = text.substring(openPos, closePos + 1)
                        emitSlice(sIdx, qSliceText, isQuoted = true, gid = newGroup.id)?.let {
                            newGroup.parts.add(it.text)
                        }
                        newGroup.endSentence = sIdx
                        finalizeActiveGroup(closed = true)
                        cursor = closePos + 1
                    } else if (repeatOpenPos >= 0) {
                        // 同句漏闭引号：在重复开引号前闭合旧组，并从 repeatOpenPos 重新进入外层循环
                        val qSliceText = text.substring(openPos, repeatOpenPos)
                        emitSlice(sIdx, qSliceText, isQuoted = true, gid = newGroup.id)?.let {
                            newGroup.parts.add(it.text)
                        }
                        newGroup.endSentence = sIdx
                        finalizeActiveGroup(closed = false)
                        cursor = repeatOpenPos
                    } else {
                        // 延续到下一句
                        val qSliceText = text.substring(openPos)
                        emitSlice(sIdx, qSliceText, isQuoted = true, gid = newGroup.id)?.let {
                            newGroup.parts.add(it.text)
                        }
                        newGroup.endSentence = sIdx
                        break
                    }
                } else {
                    // 处于跨句未闭合引号中：扫描本句找匹配闭引号或冲突的新开引号
                    val closeCh = matchingClose(openChar)
                    var closePos = -1
                    var conflictOpenPos = -1
                    for (i in cursor until len) {
                        val ch = text[i]
                        if (ch == closeCh) {
                            closePos = i
                            break
                        }
                        if ((openChar != '"' && ch == openChar) || (openChar == '"' && isDirectionalOpen(ch))) {
                            conflictOpenPos = i
                            break
                        }
                    }
                    if (closePos >= 0) {
                        val qSliceText = text.substring(cursor, closePos + 1)
                        emitSlice(sIdx, qSliceText, isQuoted = true, gid = g.id)?.let {
                            g.parts.add(it.text)
                        }
                        g.endSentence = sIdx
                        finalizeActiveGroup(closed = true)
                        cursor = closePos + 1
                    } else if (conflictOpenPos >= 0) {
                        // 漏闭引号自愈：前面的跨句续段全部回滚为旁白，本句 conflictOpenPos 之前也是旁白！
                        healUnclosedQuote(sIdx)
                        if (conflictOpenPos > cursor) {
                            emitSlice(sIdx, text.substring(cursor, conflictOpenPos), isQuoted = false, gid = -1)
                        }
                        cursor = conflictOpenPos
                    } else {
                        // 整句继续留在跨句未闭合引号内（记为待确认续段）
                        val qSliceText = text.substring(cursor)
                        emitSlice(sIdx, qSliceText, isQuoted = true, gid = g.id)?.let { slice ->
                            g.parts.add(slice.text)
                            if (sIdx > g.startSentence) {
                                pendingContinuations.add(sIdx to slice)
                            }
                        }
                        g.endSentence = sIdx
                        break
                    }
                }
            }
            mergeAdjacentNarration(slicesBySentence[sIdx])
        }

        // 章末若仍有超长未闭合引号，触发自愈防止尾部大段旁白被吞
        activeGroup?.let { g ->
            if ((n - 1 - g.startSentence) >= MAX_EOF_UNCLOSED_SPAN) {
                healUnclosedQuote(n - 1)
            }
        }

        val finalGroups = groups.map { g ->
            val joined = g.parts.joinToString("")
            QuoteGroup(
                id = g.id,
                startSentence = g.startSentence,
                endSentence = g.endSentence,
                fullInnerText = stripOuterQuotes(joined),
                closed = g.closed,
            )
        }
        return ChapterPlan(
            sentences = sentences,
            slicesBySentence = slicesBySentence,
            quoteGroups = finalGroups,
            openGroupAtSentenceStart = openGroupAtStart,
            openQuoteCharAtSentenceStart = openCharAtStart,
        )
    }

    /**
     * 当某一句在外部经过括号剥离/清洗后文本与 [ChapterPlan.sentences] 略有差异时，
     * 继承该句在整章中的起始引号状态重新切分该句，并按顺次绑定回原句的 [QuoteSlice.quoteGroupId]，
     * 保证输出文本 100% 忠实于清洗后句子、且完全保留整章引号组对齐。
     */
    fun resliceSentencePreservingGroups(
        sentenceIndex: Int,
        cleanedText: String,
        originalSlices: List<QuoteSlice>,
        initialOpenGroupId: Int,
        initialOpenQuoteChar: Char,
    ): List<QuoteSlice> {
        if (cleanedText.isBlank()) return emptyList()
        val origQuoteIds = originalSlices.filter { it.isQuoted }.map { it.quoteGroupId }
        val out = ArrayList<QuoteSlice>(origQuoteIds.size + 2)
        var inQuote = initialOpenGroupId >= 0 && initialOpenQuoteChar != '\u0000'
        var openCh = if (inQuote) initialOpenQuoteChar else '\u0000'
        var qOrdinal = 0

        fun nextQuoteGroupId(): Int {
            val id = origQuoteIds.getOrElse(qOrdinal) {
                if (qOrdinal == 0 && initialOpenGroupId >= 0) initialOpenGroupId else -1
            }
            qOrdinal++
            return id
        }

        var cursor = 0
        val len = cleanedText.length
        while (cursor < len) {
            if (!inQuote) {
                var openPos = -1
                for (i in cursor until len) {
                    if (isOpenQuote(cleanedText[i])) {
                        openPos = i
                        break
                    }
                }
                if (openPos < 0) {
                    val t = cleanedText.substring(cursor).trim()
                    if (t.isNotEmpty()) out.add(QuoteSlice(sentenceIndex, t, isQuoted = false, quoteGroupId = -1))
                    break
                }
                if (openPos > cursor) {
                    val t = cleanedText.substring(cursor, openPos).trim()
                    if (t.isNotEmpty()) out.add(QuoteSlice(sentenceIndex, t, isQuoted = false, quoteGroupId = -1))
                }
                openCh = cleanedText[openPos]
                val closeCh = matchingClose(openCh)
                var closePos = -1
                var repeatOpenPos = -1
                for (i in (openPos + 1) until len) {
                    val ch = cleanedText[i]
                    if (ch == closeCh) {
                        closePos = i
                        break
                    }
                    if ((openCh != '"' && ch == openCh) || (openCh == '"' && isDirectionalOpen(ch))) {
                        repeatOpenPos = i
                        break
                    }
                }
                val gid = nextQuoteGroupId()
                if (closePos >= 0) {
                    val t = cleanedText.substring(openPos, closePos + 1).trim()
                    if (t.isNotEmpty()) out.add(QuoteSlice(sentenceIndex, t, isQuoted = true, quoteGroupId = gid))
                    inQuote = false
                    openCh = '\u0000'
                    cursor = closePos + 1
                } else if (repeatOpenPos >= 0) {
                    val t = cleanedText.substring(openPos, repeatOpenPos).trim()
                    if (t.isNotEmpty()) out.add(QuoteSlice(sentenceIndex, t, isQuoted = true, quoteGroupId = gid))
                    inQuote = false
                    openCh = '\u0000'
                    cursor = repeatOpenPos
                } else {
                    val t = cleanedText.substring(openPos).trim()
                    if (t.isNotEmpty()) out.add(QuoteSlice(sentenceIndex, t, isQuoted = true, quoteGroupId = gid))
                    inQuote = true
                    break
                }
            } else {
                val closeCh = matchingClose(openCh)
                var closePos = -1
                var conflictOpenPos = -1
                for (i in cursor until len) {
                    val ch = cleanedText[i]
                    if (ch == closeCh) {
                        closePos = i
                        break
                    }
                    if ((openCh != '"' && ch == openCh) || (openCh == '"' && isDirectionalOpen(ch))) {
                        conflictOpenPos = i
                        break
                    }
                }
                if (closePos >= 0) {
                    val gid = nextQuoteGroupId()
                    val t = cleanedText.substring(cursor, closePos + 1).trim()
                    if (t.isNotEmpty()) out.add(QuoteSlice(sentenceIndex, t, isQuoted = true, quoteGroupId = gid))
                    inQuote = false
                    openCh = '\u0000'
                    cursor = closePos + 1
                } else if (conflictOpenPos >= 0) {
                    if (conflictOpenPos > cursor) {
                        val t = cleanedText.substring(cursor, conflictOpenPos).trim()
                        if (t.isNotEmpty()) out.add(QuoteSlice(sentenceIndex, t, isQuoted = false, quoteGroupId = -1))
                    }
                    inQuote = false
                    openCh = '\u0000'
                    cursor = conflictOpenPos
                } else {
                    val gid = nextQuoteGroupId()
                    val t = cleanedText.substring(cursor).trim()
                    if (t.isNotEmpty()) out.add(QuoteSlice(sentenceIndex, t, isQuoted = true, quoteGroupId = gid))
                    break
                }
            }
        }
        mergeAdjacentNarration(out)
        return out
    }
}
