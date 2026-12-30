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

    data class DialogSpan(
        val text: String,
        val role: DialogRole,
        val speaker: String? = null,
    )

    data class ScriptPiece(
        val sentenceIndex: Int,
        val text: String,
        val role: DialogRole,
        val speaker: String? = null,
    )

    internal data class ChapterRuleResult(
        val spansBySentence: List<List<DialogSpan>>,
        val groupDecisions: Map<Int, Pair<DialogRole, String?>>,
    )

    private val DIALOG_QUOTE_REGEX = Regex("""“[^”]+”|「[^」]+」|『[^』]+』|"[^"]+"""")
    private val NON_SPEECH_PREFIX_REGEX =
        Regex("""(?:叫做|称为|名为|所谓|写着|刻着|显示|弹出|标着|印着|提示|命名为|号称|叫|称)[：:\s]*$""")
    private val SPEECH_INTRO_PREFIX_REGEX = Regex(
        """(?:说道|笑道|问道|答道|喊道|叫道|喝道|叹道|哼道|怒道|骂道|轻声道|低声道|沉声道|冷声道|大声道|高声道|开口|回应|反问|追问|低喝|冷喝|怒喝|轻喝|嘟囔|嘀咕|喃喃|[道说笑问喊叫喝答叹哼嚷骂唤])[：:]\s*$"""
    )
    private val FEMALE_CUE_REGEX =
        Regex("""(?<![对向朝冲给和与跟替帮找问拉扶抱看望盯听见把被让离着了到住开过])她[说道笑问喊叫冷轻叹点头摇微低哭怒骂哼回]|[少老]?女子|少女|女人|姑娘|师姐|师妹|姐姐|妹妹|小姐|夫人|母亲|女孩|女生|美人|仙子|魔女|圣女|皇后|公主|太后|丫鬟|女修""")
    private val MALE_CUE_REGEX =
        Regex("""(?<![其对向朝冲给和与跟替帮找问拉扶抱看望盯听见把被让离着了到住开过])他[说道笑问喊叫冷轻叹点头摇微低怒骂哼回]|[少老]?男子|少年|男人|大汉|老者|老头|师兄|师弟|兄长|公子|少爷|父亲|男孩|男生|青年|汉子|壮汉|皇帝|皇子|王爷|将军|老爷|长老|男修""")

    /** 句首/分句边界字符：位于其后的代词或人名属于新分句主语位，而非前一个动词的宾语 */
    private const val CLAUSE_BOUNDARY_CHARS = "，,。！？!?；;：:\n\r\t “”「」『』\"—…"

    /** 可出现在分句主语前、不改变主语身份的常见时间/承接副词（不含任何及物动词或介词） */
    private val SUBJECT_LEAD_ADVERB_REGEX = Regex(
        """(?:这时|此时|此刻|随后|随即|然后|接着|于是|突然|忽然|顿时|旋即|旋而|当下|当即|闻言|见状|说完|说着)$"""
    )

    private data class NameMatch(
        val name: String,
        val role: DialogRole,
        val isSubject: Boolean,
        val dist: Int,
    )

    private data class PronounMatch(
        val role: DialogRole,
        val dist: Int,
    )

    private const val OPEN_QUOTES = "“「『\""
    private const val CLOSE_QUOTES = "”」』\""

    private val FEMALE_TITLE_NAME_REGEX =
        Regex("""(?:少女|姑娘|师姐|师妹|姐姐|妹妹|小姐|夫人|仙子|魔女|圣女|公主|女修)([\u4e00-\u9fff]{2,3})""")
    private val MALE_TITLE_NAME_REGEX =
        Regex("""(?:少年|大汉|老者|师兄|师弟|公子|少爷|青年|汉子|长老|男修)([\u4e00-\u9fff]{2,3})""")
    private val NAME_WITH_PRONOUN_REGEX =
        Regex("""^([\u4e00-\u9fff]{2,3})[^。！？，,；“”「」]{1,14}(她|他)""")
    private val MALE_PRONOUN_REGEX = Regex("""(?<!其)他""")
    private val NAME_STOP_WORDS = setOf(
        "说道", "笑道", "轻笑", "冷笑", "沉声", "低声", "开口", "问道", "答道", "微皱",
        "转身", "点头", "摇头", "看向", "望向", "此时", "这时", "突然", "忽然", "已经",
        "不由", "不禁", "还是", "只是", "可是", "没有", "不是", "什么", "怎么", "这样",
        "那样", "众人", "大家", "两人", "二人", "三人", "几人", "自己", "心中", "眼里",
        "脸上", "声音", "语气", "眉头", "眼神", "嘴角", "双手", "身体", "一时",
    )

    private fun isPlausibleName(candidate: String): Boolean {
        if (candidate.length !in 2..3) return false
        if (candidate in NAME_STOP_WORDS) return false
        if (candidate.any { it in "的了是在有和与也都就不很太又再把被让给向从到对为以" }) return false
        return true
    }

    private fun learnSceneAndNames(text: String, state: ParseState) {
        for (m in FEMALE_TITLE_NAME_REGEX.findAll(text)) {
            val name = m.groupValues[1]
            if (isPlausibleName(name)) state.nameGender[name] = DialogRole.FEMALE
        }
        for (m in MALE_TITLE_NAME_REGEX.findAll(text)) {
            val name = m.groupValues[1]
            if (isPlausibleName(name)) state.nameGender[name] = DialogRole.MALE
        }
        NAME_WITH_PRONOUN_REGEX.find(text)?.let { m ->
            val name = m.groupValues[1]
            val pron = m.groupValues[2]
            if (isPlausibleName(name)) {
                state.nameGender[name] = if (pron == "她") DialogRole.FEMALE else DialogRole.MALE
            }
        }
        if (FEMALE_CUE_REGEX.containsMatchIn(text)) state.activeSceneRoles.add(DialogRole.FEMALE)
        if (MALE_CUE_REGEX.containsMatchIn(text)) state.activeSceneRoles.add(DialogRole.MALE)
        // 同场判定不只依赖“她笑道/他沉声”这类动作线索：普通“她/他”或整书角色表命中也说明该性别在场
        if ('她' in text) state.activeSceneRoles.add(DialogRole.FEMALE)
        if (MALE_PRONOUN_REGEX.containsMatchIn(text)) state.activeSceneRoles.add(DialogRole.MALE)
        if (state.externalNameGender.isNotEmpty()) {
            for ((name, role) in state.externalNameGender) {
                if (name.isNotEmpty() && name in text) {
                    state.activeSceneRoles.add(role)
                }
            }
        }
    }

    /** 判定 [text] 中偏移 [pos] 是否处于分句主语起始位置（句首、标点边界后，或承接副词后）。 */
    private fun isClauseSubjectPos(text: String, pos: Int, regionStart: Int = 0): Boolean {
        if (pos <= regionStart) return true
        val prev = text[pos - 1]
        if (prev in CLAUSE_BOUNDARY_CHARS) return true
        val lookStart = (pos - 4).coerceAtLeast(regionStart)
        val prefix = text.substring(lookStart, pos)
        val advMatch = SUBJECT_LEAD_ADVERB_REGEX.find(prefix) ?: return false
        val advStart = lookStart + advMatch.range.first
        return advStart <= regionStart || text[advStart - 1] in CLAUSE_BOUNDARY_CHARS
    }

    /** 标记 `[start, endExclusive)` 中位于配对引号之外的字符，避免前/后对话引号内部人称或人名泄漏到叙述归属判定。 */
    private fun outsideQuoteMask(text: String, start: Int, endExclusive: Int): BooleanArray {
        val len = (endExclusive - start).coerceAtLeast(0)
        val outside = BooleanArray(len) { true }
        var inPair = false
        var pairStartRel = -1
        for (rel in 0 until len) {
            val ch = text[start + rel]
            when {
                ch in "“「『" -> {
                    inPair = true
                    pairStartRel = rel
                    outside[rel] = false
                }
                ch in "”」』" -> {
                    if (inPair) {
                        for (k in pairStartRel..rel) outside[k] = false
                        inPair = false
                        pairStartRel = -1
                    } else {
                        for (k in 0..rel) outside[k] = false
                    }
                }
                inPair -> outside[rel] = false
            }
        }
        return outside
    }

    /** 在 `[start, endExclusive)` 叙述区间内查找最靠近引号的分句主语位代词（`她` / `他`，排除复数 `他们`/`他俩` 与宾语/从句代词）。 */
    private fun findSubjectPronounInRange(
        text: String,
        start: Int,
        endExclusive: Int,
        regionStart: Int,
        preferLast: Boolean,
        anchorPos: Int,
    ): PronounMatch? {
        if (endExclusive <= start) return null
        val outside = outsideQuoteMask(text, start, endExclusive)
        val range = if (preferLast) (endExclusive - 1 downTo start) else (start until endExclusive)
        for (pos in range) {
            if (!outside[pos - start]) continue
            val ch = text[pos]
            val role = when (ch) {
                '她' -> DialogRole.FEMALE
                '他' -> DialogRole.MALE
                else -> continue
            }
            if (ch == '他' && pos + 1 < text.length && text[pos + 1] in "们俩") continue
            if (!isClauseSubjectPos(text, pos, regionStart)) continue
            val dist = abs(anchorPos - pos)
            return PronounMatch(role = role, dist = dist)
        }
        return null
    }

    /** 在 `[start, endExclusive)` 叙述区间内查找最佳已知角色名：主语位优先于宾语位，同位优先更靠近引号。 */
    private fun lookupNameWithRoleInRange(
        text: String,
        start: Int,
        endExclusive: Int,
        regionStart: Int,
        preferLast: Boolean,
        anchorPos: Int,
        localGender: Map<String, DialogRole>,
        externalGender: Map<String, DialogRole> = emptyMap(),
    ): NameMatch? {
        if ((localGender.isEmpty() && externalGender.isEmpty()) || endExclusive <= start) return null
        val outside = outsideQuoteMask(text, start, endExclusive)
        val slice = text.substring(start, endExclusive)
        var best: NameMatch? = null
        var bestExternal = false

        fun consider(name: String, role: DialogRole, isExternal: Boolean) {
            if (name.isEmpty()) return
            var rel = slice.indexOf(name)
            while (rel >= 0) {
                if (outside[rel]) {
                    val absPos = start + rel
                    val isSubj = isClauseSubjectPos(text, absPos, regionStart)
                    val dist = if (preferLast) {
                        (anchorPos - (absPos + name.length)).coerceAtLeast(0)
                    } else {
                        (absPos - anchorPos).coerceAtLeast(0)
                    }
                    val cur = best
                    val better = when {
                        cur == null -> true
                        isSubj != cur.isSubject -> isSubj
                        dist != cur.dist -> dist < cur.dist
                        name.length != cur.name.length -> name.length > cur.name.length
                        else -> isExternal && !bestExternal
                    }
                    if (better) {
                        best = NameMatch(name, role, isSubj, dist)
                        bestExternal = isExternal
                    }
                }
                rel = slice.indexOf(name, rel + 1)
            }
        }

        for ((name, role) in localGender) {
            if (name in externalGender) continue // 整书角色表（含手动更正）优先生效
            consider(name, role, isExternal = false)
        }
        for ((name, role) in externalGender) {
            consider(name, role, isExternal = true)
        }
        return best
    }

    /**
     * 查找上下文中最近出现的专属音色角色名，并严格过滤掉与当前 [targetRole] 性别冲突的已知角色：
     * - 当 [targetRole] != null 时：仅接受未登记性别或登记性别与 [targetRole] 一致的角色，
     *   杜绝“她看着许七安，轻声道：……”把男主专属音色错配给女角色；
     * - 当 [targetRole] == null 时（无显式性别线索的兜底）：仅接受尚未确定性别的专属音色角色。
     */
    private fun lookupCompatibleVoiceName(
        ctx: String,
        targetRole: DialogRole?,
        state: ParseState,
    ): String? {
        if (state.externalVoiceNames.isEmpty() || ctx.isEmpty()) return null
        var bestPos = -1
        var bestLen = 0
        var bestName: String? = null
        for (name in state.externalVoiceNames) {
            if (name.isEmpty()) continue
            val knownRole = state.externalNameGender[name] ?: state.nameGender[name]
            if (targetRole != null) {
                if (knownRole != null && knownRole != targetRole) continue
            } else {
                if (knownRole != null) continue
            }
            val idx = ctx.lastIndexOf(name)
            if (idx < 0) continue
            if (idx > bestPos || (idx == bestPos && name.length >= bestLen)) {
                bestPos = idx
                bestLen = name.length
                bestName = name
            }
        }
        return bestName
    }

    private fun lookupCompatibleVoiceNameInRange(
        text: String,
        start: Int,
        endExclusive: Int,
        regionStart: Int,
        preferLast: Boolean,
        targetRole: DialogRole?,
        state: ParseState,
        requireSubject: Boolean = false,
    ): String? {
        if (state.externalVoiceNames.isEmpty() || endExclusive <= start) return null
        val outside = outsideQuoteMask(text, start, endExclusive)
        val slice = text.substring(start, endExclusive)
        var bestDist = Int.MAX_VALUE
        var bestLen = 0
        var bestName: String? = null
        for (name in state.externalVoiceNames) {
            if (name.isEmpty()) continue
            val knownRole = state.externalNameGender[name] ?: state.nameGender[name]
            if (targetRole != null) {
                if (knownRole != null && knownRole != targetRole) continue
            } else {
                if (knownRole != null) continue
            }
            var rel = slice.indexOf(name)
            while (rel >= 0) {
                if (outside[rel]) {
                    val absPos = start + rel
                    if (!requireSubject || isClauseSubjectPos(text, absPos, regionStart)) {
                        val dist = if (preferLast) {
                            (endExclusive - (absPos + name.length)).coerceAtLeast(0)
                        } else {
                            (absPos - start).coerceAtLeast(0)
                        }
                        if (dist < bestDist || (dist == bestDist && name.length >= bestLen)) {
                            bestDist = dist
                            bestLen = name.length
                            bestName = name
                        }
                    }
                }
                rel = slice.indexOf(name, rel + 1)
            }
        }
        return bestName
    }

    internal fun isFakeDialog(fullText: String, start: Int, endInclusive: Int): Boolean {
        val raw = fullText.substring(start, endInclusive + 1)
        val inner = if (raw.length >= 2) raw.substring(1, raw.length - 1).trim() else raw.trim()
        if (inner.isEmpty()) return true
        // 引号前紧跟非说话动词（如 所谓“...” / 刻着“...”）
        val prefixStart = (start - 10).coerceAtLeast(0)
        val prefix = fullText.substring(prefixStart, start)
        if (NON_SPEECH_PREFIX_REGEX.containsMatchIn(prefix)) return true
        // 纯标点或拟声引语（如 “……” / “砰”的一声 / 传来“滋啦”的响声）
        val suffixEnd = (endInclusive + 1 + 10).coerceAtMost(fullText.length)
        val suffix = fullText.substring((endInclusive + 1).coerceAtMost(fullText.length), suffixEnd)
        val normPrev = WordPieceTokenizer.normalizeQuotes(prefix + raw.first())
        val normNext = WordPieceTokenizer.normalizeQuotes(raw.last() + suffix)
        if (SfxQuoteFilter.classifySfxOrPunctReason(normPrev, inner, normNext) != null) return true
        // 短词（<=5字）且不含任何句末或停顿标点：
        // 仅当紧跟显式说话动词+冒号（如 她冷声道：“滚”），或独占整句的 >=2 字短对白（如 “别过来”），才视为真对话；
        // 其余夹杂在叙述中的短词（如 突破到了“筑基期”、激活了“系统”面板）视为专有名词/强调词。
        if (inner.length <= 5 && inner.none { it in "。！？…!?，," }) {
            val hasSpeechIntro = SPEECH_INTRO_PREFIX_REGEX.containsMatchIn(prefix)
            val isStandalone = start == 0 && endInclusive == fullText.lastIndex && inner.length >= 2
            if (!hasSpeechIntro && !isStandalone) return true
        }
        return false
    }

    private fun inferRoleAndSpeakerFromText(
        fullText: String,
        quoteStart: Int,
        quoteEndInclusive: Int,
        state: ParseState,
        lastDialogRole: DialogRole?,
        isPureLeadingQuote: Boolean,
        dualGender: Boolean,
    ): Pair<DialogRole, String?> {
        val beforeStart = (quoteStart - 24).coerceAtLeast(0)
        val afterStart = (quoteEndInclusive + 1).coerceAtMost(fullText.length)
        val afterEnd = (afterStart + 16).coerceAtMost(fullText.length)
        val localBefore = fullText.substring(beforeStart, quoteStart)
        val hasBeforeSpeechIntro = SPEECH_INTRO_PREFIX_REGEX.containsMatchIn(localBefore)
        val effectiveAfterEnd = if (hasBeforeSpeechIntro) afterStart else afterEnd
        val localAfter = if (effectiveAfterEnd > afterStart) fullText.substring(afterStart, effectiveAfterEnd) else ""
        val localCtx = if (localAfter.isEmpty()) localBefore else "$localBefore $localAfter"

        val beforeNameHit = lookupNameWithRoleInRange(
            text = fullText,
            start = beforeStart,
            endExclusive = quoteStart,
            regionStart = 0,
            preferLast = true,
            anchorPos = quoteStart,
            localGender = state.nameGender,
            externalGender = state.externalNameGender,
        )
        val afterNameHit = if (effectiveAfterEnd > afterStart) {
            lookupNameWithRoleInRange(
                text = fullText,
                start = afterStart,
                endExclusive = effectiveAfterEnd,
                regionStart = afterStart,
                preferLast = false,
                anchorPos = afterStart,
                localGender = state.nameGender,
                externalGender = state.externalNameGender,
            )
        } else {
            null
        }
        val localNameHit = when {
            beforeNameHit == null -> afterNameHit
            afterNameHit == null -> beforeNameHit
            beforeNameHit.isSubject != afterNameHit.isSubject ->
                if (beforeNameHit.isSubject) beforeNameHit else afterNameHit
            beforeNameHit.dist <= afterNameHit.dist -> beforeNameHit
            else -> afterNameHit
        }

        val fLocal = FEMALE_CUE_REGEX.findAll(localCtx).lastOrNull()
        val mLocal = MALE_CUE_REGEX.findAll(localCtx).lastOrNull()
        if (fLocal != null && mLocal == null) {
            val spk = localNameHit?.takeIf { it.role == DialogRole.FEMALE }?.name
                ?: lookupCompatibleVoiceName(localCtx, DialogRole.FEMALE, state)
            return DialogRole.FEMALE to spk
        }
        if (mLocal != null && fLocal == null) {
            val spk = localNameHit?.takeIf { it.role == DialogRole.MALE }?.name
                ?: lookupCompatibleVoiceName(localCtx, DialogRole.MALE, state)
            return DialogRole.MALE to spk
        }
        if (fLocal != null && mLocal != null) {
            val quotePos = localBefore.length
            val fDist = abs(fLocal.range.first - quotePos)
            val mDist = abs(mLocal.range.first - quotePos)
            val role = if (fDist < mDist) DialogRole.FEMALE else DialogRole.MALE
            val spk = localNameHit?.takeIf { it.role == role }?.name
                ?: lookupCompatibleVoiceName(localCtx, role, state)
            return role to spk
        }

        // 分句主语位代词（如“她看着/望着/对许七安，轻声道：……”）与已知人名公平比对：
        // 句首/分句首主语代词严格压过宾语位人名，且绝不误伤“许七安见她看着窗外”中的从句代词；
        // 两者同处主语位时以更靠近引号者为准。
        val beforePronoun = findSubjectPronounInRange(
            text = fullText,
            start = beforeStart,
            endExclusive = quoteStart,
            regionStart = 0,
            preferLast = true,
            anchorPos = quoteStart,
        )
        val afterPronoun = if (beforePronoun == null && effectiveAfterEnd > afterStart) {
            findSubjectPronounInRange(
                text = fullText,
                start = afterStart,
                endExclusive = effectiveAfterEnd,
                regionStart = afterStart,
                preferLast = false,
                anchorPos = afterStart,
            )
        } else {
            null
        }
        val subjectPronoun = beforePronoun ?: afterPronoun
        if (subjectPronoun != null) {
            val pronounBeatsName = localNameHit == null ||
                !localNameHit.isSubject ||
                subjectPronoun.dist < localNameHit.dist
            if (pronounBeatsName) {
                val spk = localNameHit?.takeIf { it.role == subjectPronoun.role && it.isSubject }?.name
                    ?: lookupCompatibleVoiceNameInRange(
                        text = fullText,
                        start = if (beforePronoun != null) beforeStart else afterStart,
                        endExclusive = if (beforePronoun != null) quoteStart else effectiveAfterEnd,
                        regionStart = if (beforePronoun != null) 0 else afterStart,
                        preferLast = beforePronoun != null,
                        targetRole = subjectPronoun.role,
                        state = state,
                        requireSubject = true,
                    )
                return subjectPronoun.role to spk
            }
        }

        // 章内/整书人名性别记忆：无代词/称谓时，命中已知角色名（含手动更正）直接切对应性别并携带角色名；
        // 仅绑定专属音色但性别仍待确认的角色，与 SpeakerV5 对齐保持 NARRATION 并透传 speaker（绝不强判 MALE 污染场景性别）
        if (localNameHit != null) return localNameHit.role to localNameHit.name
        lookupCompatibleVoiceName(localCtx, targetRole = null, state = state)?.let {
            return DialogRole.NARRATION to it
        }

        // 连续纯引号对话：仅当当前场景明确同时存在男女角色时才允许自然交替，双男场景绝不误切女声
        if (
            dualGender &&
            isPureLeadingQuote &&
            lastDialogRole != null &&
            DialogRole.MALE in state.activeSceneRoles &&
            DialogRole.FEMALE in state.activeSceneRoles
        ) {
            val alt = if (lastDialogRole == DialogRole.FEMALE) DialogRole.MALE else DialogRole.FEMALE
            return alt to null
        }

        val prevContext = state.prevSentence
        if (prevContext.isNotEmpty()) {
            val prevStart = (prevContext.length - 32).coerceAtLeast(0)
            val prevTail = prevContext.substring(prevStart)
            val prevNameHit = lookupNameWithRoleInRange(
                text = prevContext,
                start = prevStart,
                endExclusive = prevContext.length,
                regionStart = 0,
                preferLast = true,
                anchorPos = prevContext.length,
                localGender = state.nameGender,
                externalGender = state.externalNameGender,
            )
            val fPrev = FEMALE_CUE_REGEX.findAll(prevTail).lastOrNull()
            val mPrev = MALE_CUE_REGEX.findAll(prevTail).lastOrNull()
            if (fPrev != null && mPrev == null) {
                val spk = prevNameHit?.takeIf { it.role == DialogRole.FEMALE }?.name
                    ?: lookupCompatibleVoiceName(prevTail, DialogRole.FEMALE, state)
                return DialogRole.FEMALE to spk
            }
            if (mPrev != null && fPrev == null) {
                val spk = prevNameHit?.takeIf { it.role == DialogRole.MALE }?.name
                    ?: lookupCompatibleVoiceName(prevTail, DialogRole.MALE, state)
                return DialogRole.MALE to spk
            }
            if (fPrev != null && mPrev != null) {
                val role = if (fPrev.range.last > mPrev.range.last) DialogRole.FEMALE else DialogRole.MALE
                val spk = prevNameHit?.takeIf { it.role == role }?.name
                    ?: lookupCompatibleVoiceName(prevTail, role, state)
                return role to spk
            }
            val prevSubjectPronoun = findSubjectPronounInRange(
                text = prevContext,
                start = prevStart,
                endExclusive = prevContext.length,
                regionStart = 0,
                preferLast = true,
                anchorPos = prevContext.length,
            )
            if (prevSubjectPronoun != null) {
                val pronounBeatsName = prevNameHit == null ||
                    !prevNameHit.isSubject ||
                    prevSubjectPronoun.dist < prevNameHit.dist
                if (pronounBeatsName) {
                    val spk = prevNameHit?.takeIf { it.role == prevSubjectPronoun.role && it.isSubject }?.name
                        ?: lookupCompatibleVoiceNameInRange(
                            text = prevContext,
                            start = prevStart,
                            endExclusive = prevContext.length,
                            regionStart = 0,
                            preferLast = true,
                            targetRole = prevSubjectPronoun.role,
                            state = state,
                            requireSubject = true,
                        )
                    return prevSubjectPronoun.role to spk
                }
            }
            if (prevNameHit != null) return prevNameHit.role to prevNameHit.name
            lookupCompatibleVoiceName(prevTail, targetRole = null, state = state)?.let {
                return DialogRole.NARRATION to it
            }
        }
        return DialogRole.MALE to null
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
        var openQuoteSpeaker: String? = null,
        var lastDialogRole: DialogRole? = null,
        var prevSentence: String = "",
        val nameGender: MutableMap<String, DialogRole> = LinkedHashMap(),
        val externalNameGender: Map<String, DialogRole> = emptyMap(),
        val externalVoiceNames: Set<String> = emptySet(),
        val activeSceneRoles: MutableSet<DialogRole> = LinkedHashSet(),
        var pureNarrationStreak: Int = 0,
    )

    internal fun mergeAdjacentSpans(raw: List<DialogSpan>): List<DialogSpan> = mergeAdjacent(raw)

    private fun mergeAdjacent(raw: List<DialogSpan>): List<DialogSpan> {
        if (raw.size <= 1) return raw
        val merged = ArrayList<DialogSpan>(raw.size)
        for (sp in raw) {
            val last = merged.lastOrNull()
            if (last != null && last.role == sp.role && last.speaker == sp.speaker) {
                merged[merged.lastIndex] = DialogSpan(last.text + sp.text, last.role, last.speaker)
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
        learnSceneAndNames(trimmed, state)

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
                return listOf(DialogSpan(trimmed, state.openQuoteRole, state.openQuoteSpeaker))
            } else {
                val part = workText.substring(0, closeIdx + 1).trim()
                if (part.isNotEmpty()) {
                    rawSpans.add(DialogSpan(part, state.openQuoteRole, state.openQuoteSpeaker))
                    sentenceLastDialogRole = state.openQuoteRole
                }
                state.inQuote = false
                state.openQuoteSpeaker = null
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
                val (role, speaker) = inferRoleAndSpeakerFromText(
                    fullText = workText,
                    quoteStart = m.range.first,
                    quoteEndInclusive = m.range.last,
                    state = state,
                    lastDialogRole = sentenceLastDialogRole ?: state.lastDialogRole,
                    isPureLeadingQuote = isPureLeading,
                    dualGender = dualGender,
                )
                rawSpans.add(DialogSpan(dlg, role, speaker))
                if (role != DialogRole.NARRATION) {
                    state.activeSceneRoles.add(role)
                    sentenceLastDialogRole = role
                }
                if (m.range.last == workText.lastIndex && role != DialogRole.NARRATION) sentenceEndedWithDialog = true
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
                val (role, speaker) = inferRoleAndSpeakerFromText(
                    fullText = workText,
                    quoteStart = unclosedAbs,
                    quoteEndInclusive = workText.lastIndex,
                    state = state,
                    lastDialogRole = sentenceLastDialogRole ?: state.lastDialogRole,
                    isPureLeadingQuote = isPureLeading,
                    dualGender = dualGender,
                )
                rawSpans.add(DialogSpan(openPart, role, speaker))
                if (role != DialogRole.NARRATION) {
                    state.activeSceneRoles.add(role)
                    sentenceLastDialogRole = role
                }
                state.inQuote = true
                state.openQuoteRole = role
                state.openQuoteSpeaker = speaker
                if (role != DialogRole.NARRATION) sentenceEndedWithDialog = true
            }
        } else if (cursor < workText.length) {
            val tail = workText.substring(cursor).trim()
            if (tail.isNotEmpty()) rawSpans.add(DialogSpan(tail, DialogRole.NARRATION))
        }

        state.prevSentence = trimmed
        if (sentenceEndedWithDialog || sentenceLastDialogRole != null) {
            state.lastDialogRole = sentenceLastDialogRole
            state.pureNarrationStreak = 0
        } else {
            state.lastDialogRole = null
            state.pureNarrationStreak++
            if (state.pureNarrationStreak >= 3) {
                state.activeSceneRoles.clear()
            }
        }
        return if (rawSpans.isEmpty()) listOf(DialogSpan(trimmed, DialogRole.NARRATION)) else mergeAdjacent(rawSpans)
    }

    /**
     * 基于 [ChapterQuoteSlicer] 整章结构化引号切分执行有状态规则解析：
     * - 完整保持跨句、跨段、跨 TTS 分组的引号状态、人名性别记忆与同场性别集合；
     * - 继承 [ChapterQuoteSlicer] 的漏闭引号自愈，杜绝漏打右引号导致后半章旁白与对话颠倒；
     * - 返回每句 [DialogSpan] 列表及整章 `quoteGroupId -> (DialogRole, speaker)` 映射，供清洗重切分与 SpeakerV5 回退精确查表。
     */
    internal fun parseChapterSpansWithDecisions(
        cleanedSentences: List<String>,
        multiRoleEnabled: Boolean,
        dualGender: Boolean,
        bookCharacterRoles: Map<String, DialogRole> = emptyMap(),
        bookVoiceNames: Set<String> = emptySet(),
        plan: ChapterQuoteSlicer.ChapterPlan? = null,
    ): ChapterRuleResult {
        if (cleanedSentences.isEmpty()) return ChapterRuleResult(emptyList(), emptyMap())
        if (!multiRoleEnabled) {
            return ChapterRuleResult(
                spansBySentence = cleanedSentences.map { text ->
                    if (text.isBlank()) emptyList() else listOf(DialogSpan(text, DialogRole.NARRATION))
                },
                groupDecisions = emptyMap(),
            )
        }
        val effectivePlan = plan ?: ChapterQuoteSlicer.sliceChapter(cleanedSentences)
        val state = ParseState(
            externalNameGender = bookCharacterRoles,
            externalVoiceNames = bookVoiceNames,
        )
        val groupDecisions = HashMap<Int, Pair<DialogRole, String?>>()
        val groupById = effectivePlan.quoteGroups.associateBy { it.id }
        val result = ArrayList<List<DialogSpan>>(cleanedSentences.size)

        for (si in cleanedSentences.indices) {
            val trimmed = cleanedSentences[si].trim()
            if (trimmed.isEmpty()) {
                result.add(emptyList())
                continue
            }
            learnSceneAndNames(trimmed, state)

            val slices = effectivePlan.slicesBySentence.getOrElse(si) { emptyList() }
            if (slices.isEmpty()) {
                result.add(listOf(DialogSpan(trimmed, DialogRole.NARRATION)))
                state.prevSentence = trimmed
                state.lastDialogRole = null
                state.pureNarrationStreak++
                if (state.pureNarrationStreak >= 3) state.activeSceneRoles.clear()
                continue
            }

            val sliceRanges = ArrayList<IntRange>(slices.size)
            var searchPos = 0
            for (sl in slices) {
                val found = trimmed.indexOf(sl.text, searchPos)
                if (found >= 0) {
                    sliceRanges.add(found until (found + sl.text.length))
                    searchPos = found + sl.text.length
                } else {
                    val safeEnd = (searchPos + sl.text.length).coerceAtMost(trimmed.length)
                    sliceRanges.add(searchPos until safeEnd)
                }
            }

            val singleSentQuotedIdxs = slices.indices.filter { idx ->
                val sl = slices[idx]
                if (!sl.isQuoted) return@filter false
                val g = groupById[sl.quoteGroupId]
                g != null && g.closed && g.startSentence == si && g.endSentence == si
            }
            val hasCrossSentQuote = slices.any { sl ->
                if (!sl.isQuoted) return@any false
                val g = groupById[sl.quoteGroupId]
                g == null || !g.closed || g.startSentence != g.endSentence
            }
            if (singleSentQuotedIdxs.size >= 3 && !hasCrossSentQuote) {
                val realQuotedIdxs = singleSentQuotedIdxs.filter { idx ->
                    val r = sliceRanges[idx]
                    !(r.first <= r.last && r.last < trimmed.length && isFakeDialog(trimmed, r.first, r.last))
                }
                if (realQuotedIdxs.size >= 3) {
                    val avgLen = realQuotedIdxs.sumOf { idx ->
                        (slices[idx].text.length - 2).coerceAtLeast(0)
                    } / realQuotedIdxs.size
                    if (avgLen <= 8) {
                        for (idx in singleSentQuotedIdxs) {
                            groupDecisions[slices[idx].quoteGroupId] = DialogRole.NARRATION to null
                        }
                        result.add(listOf(DialogSpan(trimmed, DialogRole.NARRATION)))
                        state.prevSentence = trimmed
                        state.lastDialogRole = null
                        continue
                    }
                }
            }

            val rawSpans = ArrayList<DialogSpan>(slices.size)
            var sentenceLastDialogRole: DialogRole? = null

            for ((idx, sl) in slices.withIndex()) {
                if (!sl.isQuoted) {
                    rawSpans.add(DialogSpan(sl.text, DialogRole.NARRATION))
                    continue
                }
                val gid = sl.quoteGroupId
                val existing = groupDecisions[gid]
                if (existing != null) {
                    rawSpans.add(DialogSpan(sl.text, existing.first, existing.second))
                    if (existing.first != DialogRole.NARRATION) {
                        sentenceLastDialogRole = existing.first
                    }
                    continue
                }
                val r = sliceRanges[idx]
                val g = groupById[gid]
                val isSingleClosed = g != null && g.closed && g.startSentence == si && g.endSentence == si
                if (isSingleClosed && r.first <= r.last && r.last < trimmed.length &&
                    isFakeDialog(trimmed, r.first, r.last)
                ) {
                    groupDecisions[gid] = DialogRole.NARRATION to null
                    rawSpans.add(DialogSpan(sl.text, DialogRole.NARRATION))
                    continue
                }
                val isPureLeading = slices.size == 1 && idx == 0 && r.first == 0
                val (role, speaker) = inferRoleAndSpeakerFromText(
                    fullText = trimmed,
                    quoteStart = r.first.coerceIn(0, trimmed.lastIndex),
                    quoteEndInclusive = r.last.coerceIn(0, trimmed.lastIndex),
                    state = state,
                    lastDialogRole = sentenceLastDialogRole ?: state.lastDialogRole,
                    isPureLeadingQuote = isPureLeading,
                    dualGender = dualGender,
                )
                groupDecisions[gid] = role to speaker
                rawSpans.add(DialogSpan(sl.text, role, speaker))
                if (role != DialogRole.NARRATION) {
                    state.activeSceneRoles.add(role)
                    sentenceLastDialogRole = role
                }
            }

            state.prevSentence = trimmed
            if (sentenceLastDialogRole != null) {
                state.lastDialogRole = sentenceLastDialogRole
                state.pureNarrationStreak = 0
            } else {
                state.lastDialogRole = null
                state.pureNarrationStreak++
                if (state.pureNarrationStreak >= 3) {
                    state.activeSceneRoles.clear()
                }
            }
            val merged = if (rawSpans.isEmpty()) listOf(DialogSpan(trimmed, DialogRole.NARRATION)) else mergeAdjacent(rawSpans)
            result.add(merged)
        }
        return ChapterRuleResult(spansBySentence = result, groupDecisions = groupDecisions)
    }

    internal fun parseChapterSpans(
        cleanedSentences: List<String>,
        multiRoleEnabled: Boolean,
        dualGender: Boolean,
        bookCharacterRoles: Map<String, DialogRole> = emptyMap(),
        bookVoiceNames: Set<String> = emptySet(),
        plan: ChapterQuoteSlicer.ChapterPlan? = null,
    ): List<List<DialogSpan>> = parseChapterSpansWithDecisions(
        cleanedSentences = cleanedSentences,
        multiRoleEnabled = multiRoleEnabled,
        dualGender = dualGender,
        bookCharacterRoles = bookCharacterRoles,
        bookVoiceNames = bookVoiceNames,
        plan = plan,
    ).spansBySentence

    /**
     * 对整组句子先做跨句有状态角色切分，再按 [maxSegChars] 切分为可直接送入 ONNX 合成的片段序列。
     */
    fun parseGroup(
        cleanedSentences: List<String>,
        maxSegChars: Int,
        multiRoleEnabled: Boolean,
        dualGender: Boolean,
        splitFn: (String, Int) -> List<String>,
        bookCharacterRoles: Map<String, DialogRole> = emptyMap(),
        bookVoiceNames: Set<String> = emptySet(),
    ): List<ScriptPiece> {
        val spansBySentence = parseChapterSpans(
            cleanedSentences = cleanedSentences,
            multiRoleEnabled = multiRoleEnabled,
            dualGender = dualGender,
            bookCharacterRoles = bookCharacterRoles,
            bookVoiceNames = bookVoiceNames,
        )
        val out = ArrayList<ScriptPiece>(cleanedSentences.size * 2)
        for ((si, spans) in spansBySentence.withIndex()) {
            for (sp in spans) {
                val segs = splitFn(sp.text, maxSegChars)
                for (seg in segs) {
                    if (seg.isNotBlank()) {
                        out.add(ScriptPiece(sentenceIndex = si, text = seg, role = sp.role, speaker = sp.speaker))
                    }
                }
            }
        }
        return out
    }
}
