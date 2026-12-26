package com.github.maplesukid.lreader.hearbook.audio

/**
 * Speaker v5.4 B-Lite 100M 动态多句窗口编码器（`<= 512` token，`MAX_K = 16`，`OVERLAP = 2`）。
 *
 * 与训练/评测脚本 `speaker_v5_4_encoder.py` 保持严格 bit-exact 对齐：
 * 1. `[NL]`（`[unused5]`, id=5）：任意连续 `\n` 及紧随空白折叠为单个 `[NL]`（`absCharStart = -1`）；
 * 2. 长引号压缩：`inner.length > 36` → 前 24 字 + `[unused8]`(id=8) + 后 12 字；
 * 3. 长叙述间隔压缩：`gap.length > 100` → 前 36 字 + `[unused9]`(id=9) + 后 64 字；
 * 4. `CUT-1` 前文合法区遮罩：自 `u1 - 1` 向左扫描 `<= 100` 字；遇 `[unused9]` 截断；遇前引号 `[unused2]` 时，
 *    若已跨 `[NL]` 或前引号内容以句末标点 `。？！?!…` 结尾则截断，否则跳过同行强调短引号继续向前扫描；
 * 5. `CUT-2` 后文合法区遮罩：自 `u2 + 1` 跳过前导 `[NL]` 仅开放首个非空叙述段（`<= 100` 字），
 *    若跨首换行且该段紧贴下句 `[unused1]`、段内不含 `。？！?!` 且以冒号 `：:` 结尾，则整段物理封零防抢后句前置主语。
 */
internal object SpeakerV5WindowEncoder {

    const val MAX_SEQ_LEN = 512
    const val MAX_K = 16
    const val MAX_LEAD_CHARS = 96
    const val MAX_TAIL_CHARS = 80
    const val MAX_QUOTE_CHARS = 36
    const val Q_HEAD_CHARS = 24
    const val Q_TAIL_CHARS = 12
    const val MAX_GAP_CHARS = 100
    const val GAP_HEAD_CHARS = 36
    const val GAP_TAIL_CHARS = 64
    const val MAX_PREV_MASK_CHARS = 100
    const val MAX_NEXT_MASK_CHARS = 100
    const val OVERLAP = 2
    const val MAX_SPAN_TOKENS = 6
    const val MAX_SPAN_CHARS = 6

    private const val DEFAULT_CLS_ID = 101
    private const val DEFAULT_SEP_ID = 102
    private const val DEFAULT_U1_ID = 1
    private const val DEFAULT_U2_ID = 2
    private const val DEFAULT_NL_ID = 5
    private const val DEFAULT_Q_ELL_ID = 8
    private const val DEFAULT_GAP_ELL_ID = 9

    private const val SENTENCE_END_PUNCT = "。？！?!…"

    /** 与现役 `DialogScriptEngine.kt` / `align_and_validate.py` 完全一致的完整引号正则 */
    internal val COMPLETE_QUOTE_REGEX = Regex("“([^“”\\n]{2,400})”")

    /**
     * 半开区间 `[charStart, charEnd)`（`charEnd` 为开区间右端，与 Python 切片一致），
     * 指向已 `sanitize` + `normalizeQuotes` 后的整章/整场景文本。
     */
    data class QuoteSpan(
        val qIdx: Int,
        val charStart: Int,
        val charEnd: Int,
        val quoteText: String,
    )

    data class EncodedWindow(
        val windowIndex: Int,
        val start: Int,
        val end: Int,
        val actualOverlap: Int,
        val quoteQIdx: IntArray,
        val sourceText: String,
        val inputIds: LongArray,
        val attentionMask: LongArray,
        val tokenTypeIds: LongArray,
        val quoteStartPos: LongArray,
        val quoteEndPos: LongArray,
        val quoteMask: LongArray,
        val spanMask: Array<LongArray>,
        val absCharStarts: IntArray,
        val absCharEnds: IntArray,
    ) {
        val k: Int get() = quoteQIdx.size
        val seqLen: Int get() = inputIds.size
    }

    data class DecodedSpan(
        val text: String?,
        val absStart: Int,
        val absEnd: Int,
        val margin: Float,
    )

    private data class SpecialIds(
        val cls: Int,
        val sep: Int,
        val u1: Int,
        val u2: Int,
        val nl: Int,
        val qEll: Int,
        val gapEll: Int,
    )

    private data class AbsToken(
        val id: Int,
        val absStart: Int,
        val absEnd: Int,
    )

    private fun resolveSpecialIds(tokenizer: WordPieceTokenizer): SpecialIds = SpecialIds(
        cls = tokenizer.specialTokenId("[CLS]", DEFAULT_CLS_ID),
        sep = tokenizer.specialTokenId("[SEP]", DEFAULT_SEP_ID),
        u1 = tokenizer.specialTokenId("[unused1]", DEFAULT_U1_ID),
        u2 = tokenizer.specialTokenId("[unused2]", DEFAULT_U2_ID),
        nl = tokenizer.specialTokenId("[unused5]", DEFAULT_NL_ID),
        qEll = tokenizer.specialTokenId("[unused8]", DEFAULT_Q_ELL_ID),
        gapEll = tokenizer.specialTokenId("[unused9]", DEFAULT_GAP_ELL_ID),
    )

    /** 对已清洗/归一化引号后的整章正文抽取完整引号槽位（`charEnd` 为 exclusive）。 */
    fun extractQuotes(cleanText: String): List<QuoteSpan> {
        if (cleanText.isEmpty()) return emptyList()
        val out = ArrayList<QuoteSpan>()
        for (m in COMPLETE_QUOTE_REGEX.findAll(cleanText)) {
            val inner = m.groupValues[1]
            if (inner.length < 2) continue
            out.add(
                QuoteSpan(
                    qIdx = out.size,
                    charStart = m.range.first,
                    charEnd = m.range.last + 1,
                    quoteText = inner,
                )
            )
        }
        return out
    }

    private fun isNewlineCollapseSpace(ch: Char): Boolean =
        ch == ' ' || ch == '\t' || ch == '\r' || ch == '\n' || ch == '\u3000'

    /**
     * 将任意叙述/引语片段按 `\n[\s\n]*` 折叠为单个 `[NL]`（`absStart = -1, absEnd = -1`），
     * 其余子串委托 [WordPieceTokenizer.tokenizeWithOffsets] 并平移到整章绝对偏移。
     */
    private fun tokenizeWithNl(
        tokenizer: WordPieceTokenizer,
        text: String,
        absOffset: Int,
        nlId: Int,
    ): List<AbsToken> {
        if (text.isEmpty()) return emptyList()
        val out = ArrayList<AbsToken>(text.length)
        val n = text.length
        var segStart = 0
        var i = 0
        while (i < n) {
            if (text[i] == '\n') {
                if (i > segStart) {
                    val seg = text.substring(segStart, i)
                    for (tp in tokenizer.tokenizeWithOffsets(seg)) {
                        out.add(AbsToken(tp.id, absOffset + segStart + tp.charStart, absOffset + segStart + tp.charEnd))
                    }
                }
                var j = i + 1
                while (j < n && isNewlineCollapseSpace(text[j])) {
                    j++
                }
                out.add(AbsToken(nlId, -1, -1))
                segStart = j
                i = j
            } else {
                i++
            }
        }
        if (segStart < n) {
            val seg = text.substring(segStart, n)
            for (tp in tokenizer.tokenizeWithOffsets(seg)) {
                out.add(AbsToken(tp.id, absOffset + segStart + tp.charStart, absOffset + segStart + tp.charEnd))
            }
        }
        return out
    }

    private fun tokenizeQuoteInner(
        tokenizer: WordPieceTokenizer,
        inner: String,
        absOffset: Int,
        sp: SpecialIds,
    ): List<AbsToken> {
        if (inner.length <= MAX_QUOTE_CHARS) {
            return tokenizeWithNl(tokenizer, inner, absOffset, sp.nl)
        }
        val head = inner.substring(0, Q_HEAD_CHARS)
        val tailStartRel = inner.length - Q_TAIL_CHARS
        val tail = inner.substring(tailStartRel)
        val headToks = tokenizeWithNl(tokenizer, head, absOffset, sp.nl)
        val tailToks = tokenizeWithNl(tokenizer, tail, absOffset + tailStartRel, sp.nl)
        val merged = ArrayList<AbsToken>(headToks.size + 1 + tailToks.size)
        merged.addAll(headToks)
        merged.add(AbsToken(sp.qEll, -1, -1))
        merged.addAll(tailToks)
        return merged
    }

    private fun tokenizeGap(
        tokenizer: WordPieceTokenizer,
        gap: String,
        absOffset: Int,
        sp: SpecialIds,
    ): List<AbsToken> {
        if (gap.length <= MAX_GAP_CHARS) {
            return tokenizeWithNl(tokenizer, gap, absOffset, sp.nl)
        }
        val head = gap.substring(0, GAP_HEAD_CHARS)
        val tailStartRel = gap.length - GAP_TAIL_CHARS
        val tail = gap.substring(tailStartRel)
        val headToks = tokenizeWithNl(tokenizer, head, absOffset, sp.nl)
        val tailToks = tokenizeWithNl(tokenizer, tail, absOffset + tailStartRel, sp.nl)
        val merged = ArrayList<AbsToken>(headToks.size + 1 + tailToks.size)
        merged.addAll(headToks)
        merged.add(AbsToken(sp.gapEll, -1, -1))
        merged.addAll(tailToks)
        return merged
    }

    /**
     * 仅估算 `[start, end)` 窗口的精确 token 总数（与 [encodeWindow] 完全同源，不分配 `spanMask`），
     * 用于 [packWindows] 贪心打包时高速判定 `seqLen <= MAX_SEQ_LEN`。
     */
    private fun measureWindowSeqLen(
        text: String,
        quotes: List<QuoteSpan>,
        start: Int,
        end: Int,
        tokenizer: WordPieceTokenizer,
        sp: SpecialIds,
    ): Int {
        val q0 = quotes[start]
        val prevBound = if (start > 0) quotes[start - 1].charEnd else 0
        val leadStart = maxOf(prevBound, q0.charStart - MAX_LEAD_CHARS).coerceIn(0, q0.charStart)
        var count = 1 + tokenizeWithNl(tokenizer, text.substring(leadStart, q0.charStart), leadStart, sp.nl).size
        for (k in start until end) {
            val q = quotes[k]
            if (k > start) {
                val gapStart = quotes[k - 1].charEnd.coerceIn(0, q.charStart)
                count += tokenizeGap(tokenizer, text.substring(gapStart, q.charStart), gapStart, sp).size
            }
            val innerStart = if (q.charStart < text.length && text[q.charStart] == '“') q.charStart + 1 else q.charStart
            val innerEnd = if (q.charEnd > innerStart && q.charEnd <= text.length && text[q.charEnd - 1] == '”') {
                q.charEnd - 1
            } else {
                q.charEnd.coerceAtLeast(innerStart)
            }
            count += 2 + tokenizeQuoteInner(tokenizer, text.substring(innerStart, innerEnd), innerStart, sp).size
        }
        val qLast = quotes[end - 1]
        val nextBound = if (end < quotes.size) quotes[end].charStart else text.length
        val tailEnd = minOf(nextBound, qLast.charEnd + MAX_TAIL_CHARS).coerceIn(qLast.charEnd, text.length)
        count += tokenizeWithNl(tokenizer, text.substring(qLast.charEnd, tailEnd), qLast.charEnd, sp.nl).size
        count += 1 // [SEP]
        return count
    }

    /**
     * 编码单个半开区间 `[start, end)` 引号窗口，构造完整的 7 路 ONNX 输入张量及绝对字符映射。
     */
    fun encodeWindow(
        text: String,
        quotes: List<QuoteSpan>,
        start: Int,
        end: Int,
        tokenizer: WordPieceTokenizer,
        windowIndex: Int = 0,
        actualOverlap: Int = 0,
    ): EncodedWindow {
        require(start in 0 until end && end <= quotes.size) {
            "invalid window range [$start, $end) for quotes.size=${quotes.size}"
        }
        val sp = resolveSpecialIds(tokenizer)
        val kCount = end - start

        val ids = ArrayList<Int>(MAX_SEQ_LEN)
        val types = ArrayList<Int>(MAX_SEQ_LEN)
        val absStarts = ArrayList<Int>(MAX_SEQ_LEN)
        val absEnds = ArrayList<Int>(MAX_SEQ_LEN)

        fun append(id: Int, type: Int, cs: Int, ce: Int) {
            ids.add(id)
            types.add(type)
            absStarts.add(cs)
            absEnds.add(ce)
        }

        val q0 = quotes[start]
        val prevBound = if (start > 0) quotes[start - 1].charEnd else 0
        val leadStart = maxOf(prevBound, q0.charStart - MAX_LEAD_CHARS).coerceIn(0, q0.charStart)
        val leadStr = text.substring(leadStart, q0.charStart)

        append(sp.cls, 0, -1, -1)
        for (t in tokenizeWithNl(tokenizer, leadStr, leadStart, sp.nl)) {
            append(t.id, 0, t.absStart, t.absEnd)
        }

        val qStartPos = LongArray(kCount)
        val qEndPos = LongArray(kCount)
        val qIdxArr = IntArray(kCount)
        for (k in 0 until kCount) {
            val gi = start + k
            val q = quotes[gi]
            qIdxArr[k] = q.qIdx
            if (k > 0) {
                val gapStart = quotes[gi - 1].charEnd.coerceIn(0, q.charStart)
                val gapStr = text.substring(gapStart, q.charStart)
                for (t in tokenizeGap(tokenizer, gapStr, gapStart, sp)) {
                    append(t.id, 0, t.absStart, t.absEnd)
                }
            }
            val u1Pos = ids.size
            append(sp.u1, 1, -1, -1)

            val innerStart = if (q.charStart < text.length && text[q.charStart] == '“') q.charStart + 1 else q.charStart
            val innerEnd = if (q.charEnd > innerStart && q.charEnd <= text.length && text[q.charEnd - 1] == '”') {
                q.charEnd - 1
            } else {
                q.charEnd.coerceAtLeast(innerStart)
            }
            val innerStr = text.substring(innerStart, innerEnd)
            for (t in tokenizeQuoteInner(tokenizer, innerStr, innerStart, sp)) {
                append(t.id, 1, t.absStart, t.absEnd)
            }

            val u2Pos = ids.size
            append(sp.u2, 1, -1, -1)
            qStartPos[k] = u1Pos.toLong()
            qEndPos[k] = u2Pos.toLong()
        }

        val qLast = quotes[end - 1]
        val nextBound = if (end < quotes.size) quotes[end].charStart else text.length
        val tailEnd = minOf(nextBound, qLast.charEnd + MAX_TAIL_CHARS).coerceIn(qLast.charEnd, text.length)
        val tailStr = text.substring(qLast.charEnd, tailEnd)
        for (t in tokenizeWithNl(tokenizer, tailStr, qLast.charEnd, sp.nl)) {
            append(t.id, 0, t.absStart, t.absEnd)
        }
        append(sp.sep, 0, -1, -1)

        val seqLen = ids.size
        val absStartsArr = IntArray(seqLen) { absStarts[it] }
        val absEndsArr = IntArray(seqLen) { absEnds[it] }
        val spanMask = buildSpanMask(
            text = text,
            quotes = quotes,
            start = start,
            end = end,
            ids = ids,
            types = types,
            absStarts = absStartsArr,
            absEnds = absEndsArr,
            qStartPos = qStartPos,
            qEndPos = qEndPos,
            sp = sp,
        )

        return EncodedWindow(
            windowIndex = windowIndex,
            start = start,
            end = end,
            actualOverlap = actualOverlap,
            quoteQIdx = qIdxArr,
            sourceText = text,
            inputIds = LongArray(seqLen) { ids[it].toLong() },
            attentionMask = LongArray(seqLen) { 1L },
            tokenTypeIds = LongArray(seqLen) { types[it].toLong() },
            quoteStartPos = qStartPos,
            quoteEndPos = qEndPos,
            quoteMask = LongArray(kCount) { 1L },
            spanMask = spanMask,
            absCharStarts = absStartsArr,
            absCharEnds = absEndsArr,
        )
    }

    private fun buildSpanMask(
        text: String,
        quotes: List<QuoteSpan>,
        start: Int,
        end: Int,
        ids: List<Int>,
        types: List<Int>,
        absStarts: IntArray,
        absEnds: IntArray,
        qStartPos: LongArray,
        qEndPos: LongArray,
        sp: SpecialIds,
    ): Array<LongArray> {
        val kCount = end - start
        val seqLen = ids.size
        val spanMask = Array(kCount) { LongArray(seqLen) }

        for (k in 0 until kCount) {
            val u1 = qStartPos[k].toInt()
            val u2 = qEndPos[k].toInt()
            val qAbsStart = quotes[start + k].charStart
            val qAbsEnd = quotes[start + k].charEnd

            // 1) 自身 [unused1] 位代表 NO_EXPLICIT_SPAN
            spanMask[k][u1] = 1L

            // 2) PREV 局部合法区（CUT-1）
            var crossedNl = false
            var p = u1 - 1
            var prevQIdx = k - 1
            while (p > 0) {
                val tid = ids[p]
                if (tid == sp.gapEll) break
                if (tid == sp.nl) {
                    crossedNl = true
                    p--
                    continue
                }
                if (tid == sp.u2) {
                    while (prevQIdx >= 0 && qEndPos[prevQIdx].toInt() > p) {
                        prevQIdx--
                    }
                    if (prevQIdx >= 0 && qEndPos[prevQIdx].toInt() == p) {
                        val pq = quotes[start + prevQIdx]
                        val pInner = text.substring(pq.charStart, pq.charEnd)
                            .trim('“', '”', '"', '\'', '‘', '’', ' ')
                        val endsSent = pInner.isNotEmpty() && pInner.last() in SENTENCE_END_PUNCT
                        if (crossedNl || endsSent) break
                        // 同行无句末标点的强调短引号：跳过该引号继续向左找主语
                        p = qStartPos[prevQIdx].toInt() - 1
                        prevQIdx--
                        continue
                    }
                    break
                }
                if (types[p] == 1 || tid == sp.u1 || tid == sp.qEll || tid == sp.cls || tid == sp.sep) {
                    p--
                    continue
                }
                val cs = absStarts[p]
                val ce = absEnds[p]
                if (cs >= 0 && (qAbsStart - cs) > MAX_PREV_MASK_CHARS) break
                if (cs >= 0 && ce > cs) {
                    val seg = text.substring(cs, ce)
                    if ('“' !in seg && '”' !in seg) {
                        spanMask[k][p] = 1L
                    }
                }
                p--
            }

            // 3) NEXT 局部合法区（CUT-2：仅开放首个非空叙述段，且拦截换行后直贴下句的冒号前置主语段）
            p = u2 + 1
            var sawInitialNl = false
            while (p < seqLen - 1 && ids[p] == sp.nl) {
                sawInitialNl = true
                p++
            }
            val nextToks = ArrayList<Int>(32)
            var abutsNextU1 = false
            while (p < seqLen - 1) {
                val tid = ids[p]
                if (tid == sp.u1) {
                    abutsNextU1 = true
                    break
                }
                if (tid == sp.nl || tid == sp.gapEll || tid == sp.sep) break
                if (types[p] == 1 || tid == sp.u2 || tid == sp.qEll) break
                val ce = absEnds[p]
                if (ce >= 0 && (ce - qAbsEnd) > MAX_NEXT_MASK_CHARS) break
                nextToks.add(p)
                p++
            }
            var cut2Block = false
            if (sawInitialNl && abutsNextU1 && nextToks.isNotEmpty()) {
                val paraS = absStarts[nextToks.first()]
                val paraE = absEnds[nextToks.last()]
                val paraTxt = if (paraS >= 0 && paraE > paraS) text.substring(paraS, paraE).trim() else ""
                if (paraTxt.isNotEmpty() &&
                    paraTxt.none { it == '。' || it == '？' || it == '！' || it == '?' || it == '!' } &&
                    (paraTxt.last() == '：' || paraTxt.last() == ':')
                ) {
                    cut2Block = true
                }
            }
            if (!cut2Block) {
                for (npIdx in nextToks) {
                    val cs = absStarts[npIdx]
                    val ce = absEnds[npIdx]
                    if (cs >= 0 && ce > cs) {
                        val seg = text.substring(cs, ce)
                        if ('“' !in seg && '”' !in seg) {
                            spanMask[k][npIdx] = 1L
                        }
                    }
                }
            }
        }
        return spanMask
    }

    /**
     * 贪心前向动态打包整章引号序列：`<= MAX_SEQ_LEN (512)`，`K <= MAX_K (16)`，相邻窗口 `OVERLAP = 2`。
     */
    fun packWindows(
        text: String,
        quotes: List<QuoteSpan>,
        tokenizer: WordPieceTokenizer,
    ): List<EncodedWindow> {
        val n = quotes.size
        if (n == 0) return emptyList()
        val sp = resolveSpecialIds(tokenizer)
        val windows = ArrayList<EncodedWindow>()
        var start = 0
        var prevEnd = 0
        while (start < n) {
            var bestEnd = start + 1
            val maxEnd = minOf(n, start + MAX_K)
            for (end in (start + 1)..maxEnd) {
                val seqLen = measureWindowSeqLen(text, quotes, start, end, tokenizer, sp)
                if (seqLen <= MAX_SEQ_LEN) {
                    bestEnd = end
                } else {
                    break
                }
            }
            val actualOverlap = if (windows.isEmpty()) 0 else (prevEnd - start).coerceAtLeast(0)
            windows.add(
                encodeWindow(
                    text = text,
                    quotes = quotes,
                    start = start,
                    end = bestEnd,
                    tokenizer = tokenizer,
                    windowIndex = windows.size,
                    actualOverlap = actualOverlap,
                )
            )
            if (bestEnd >= n) break
            prevEnd = bestEnd
            start = maxOf(start + 1, bestEnd - OVERLAP)
        }
        return windows
    }

    /**
     * 从第 `k` 句的 `startLogits` / `endLogits` 解码最优局部合法说话人 Span 与 `margin = bestScore - nullScore`
     * （`nullScore = startLogits[u1] + endLogits[u1]`）。
     */
    fun decodeBestSpan(
        window: EncodedWindow,
        k: Int,
        startLogits: FloatArray,
        endLogits: FloatArray,
        maxSpanTokens: Int = MAX_SPAN_TOKENS,
    ): DecodedSpan {
        val seqLen = window.seqLen
        if (k !in 0 until window.k || startLogits.size != seqLen || endLogits.size != seqLen) {
            return DecodedSpan(null, -1, -1, Float.NEGATIVE_INFINITY)
        }
        val u1 = window.quoteStartPos[k].toInt()
        if (u1 !in 0 until seqLen) {
            return DecodedSpan(null, -1, -1, Float.NEGATIVE_INFINITY)
        }
        val maskRow = window.spanMask[k]
        val text = window.sourceText
        val nullScore = startLogits[u1] + endLogits[u1]
        var bestScore = Float.NEGATIVE_INFINITY
        var bestSpan: String? = null
        var bestStart = -1
        var bestEnd = -1

        for (s in 1 until seqLen - 1) {
            if (s == u1 || maskRow[s] != 1L) continue
            val cs = window.absCharStarts[s]
            if (cs < 0) continue
            val maxE = minOf(seqLen - 2, s + maxSpanTokens - 1)
            val sIsPrev = s < u1
            for (e in s..maxE) {
                if (e == u1 || maskRow[e] != 1L) break
                // 严禁跨过当前引号拼接前文和后文
                if ((e < u1) != sIsPrev) break
                val ce = window.absCharEnds[e]
                if (ce <= cs || ce > text.length) break
                // 2 字及以上前缀一旦紧邻颜色/服饰/物品后缀，立刻阻断继续向右拼接（如 魏青衣）
                if (e > s && BookCharacterGenderStore.hasBlockedSuffix(text, ce)) break
                val score = startLogits[s] + endLogits[e]
                if (score <= bestScore) continue
                val sp = text.substring(cs, ce).trim()
                if (sp.isEmpty() || sp.length > MAX_SPAN_CHARS) continue
                if (sp.first() == '·' || sp.first() == '・' || sp.last() == '·' || sp.last() == '・') continue
                if (!sp.all { BookCharacterGenderStore.isCjk(it) || it == '·' || it == '・' }) continue
                if (BookCharacterGenderStore.hasBlockedSuffix(text, ce)) continue
                bestScore = score
                bestSpan = sp
                bestStart = cs
                bestEnd = ce
            }
        }
        return if (bestSpan != null) {
            DecodedSpan(bestSpan, bestStart, bestEnd, bestScore - nullScore)
        } else {
            DecodedSpan(null, -1, -1, Float.NEGATIVE_INFINITY)
        }
    }
}
