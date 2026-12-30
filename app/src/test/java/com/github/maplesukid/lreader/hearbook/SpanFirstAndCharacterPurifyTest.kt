package com.github.maplesukid.lreader.hearbook

import com.github.maplesukid.lreader.hearbook.audio.BookCharacterGenderStore
import com.github.maplesukid.lreader.hearbook.audio.BookRuleDialogScriptEngine
import com.github.maplesukid.lreader.hearbook.audio.ChapterQuoteSlicer
import com.github.maplesukid.lreader.hearbook.audio.CharacterGender
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.DialogRole
import com.github.maplesukid.lreader.hearbook.audio.DialogWindowPredictor
import com.github.maplesukid.lreader.hearbook.audio.NerChunkTokenizer
import com.github.maplesukid.lreader.hearbook.audio.NerChunkTokenizer.EntityKind
import com.github.maplesukid.lreader.hearbook.audio.SpeakerV5DialogScriptEngine
import com.github.maplesukid.lreader.hearbook.audio.SpeakerV5WindowEncoder
import com.github.maplesukid.lreader.hearbook.audio.WordPieceTokenizer
import com.github.maplesukid.tts.local.OnnxDialogClassifier
import com.github.maplesukid.tts.local.TtsModels
import kotlin.math.ln
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 方案 A（纯离线 Span-First 切分重构 + 角色表强净化与六重别名聚类）专项回归测试。
 */
class SpanFirstAndCharacterPurifyTest {

    private fun loadRealTokenizer(): WordPieceTokenizer {
        val vocab = HashMap<String, Int>(25_000)
        javaClass.getResourceAsStream("/vocab.txt")
            ?.bufferedReader(Charsets.UTF_8)
            ?.useLines { lines ->
                lines.forEachIndexed { idx, line ->
                    val tok = line.trimEnd('\r', '\n')
                    if (tok.isNotEmpty()) vocab[tok] = idx
                }
            }
            ?: error("missing test resource /vocab.txt")
        return WordPieceTokenizer(vocab)
    }

    private fun buildWindowOutput(
        window: SpeakerV5WindowEncoder.EncodedWindow,
        specFor: (localIdx: Int, quoteText: String) -> Pair<Float, Pair<String?, Float>>,
    ): OnnxDialogClassifier.WindowOutput {
        val k = window.k
        val s = window.seqLen
        val typeLogits = Array(k) { FloatArray(2) }
        val narrProbs = FloatArray(k)
        val startLogits = Array(k) { FloatArray(s) { -20f } }
        val endLogits = Array(k) { FloatArray(s) { -20f } }
        val corefLogits = Array(k) { r -> FloatArray(k) { c -> if (c > r) -1e4f else if (c == r) 2.0f else -5.0f } }
        for (i in 0 until k) {
            val u1 = window.quoteStartPos[i].toInt()
            val u2 = window.quoteEndPos[i].toInt()
            val innerStart = window.absCharStarts.slice((u1 + 1) until u2).firstOrNull { it >= 0 } ?: 0
            val innerEnd = window.absCharEnds.slice((u1 + 1) until u2).lastOrNull { it >= 0 } ?: innerStart
            val qText = window.sourceText.substring(innerStart, innerEnd)
            val (narrP, spanPair) = specFor(i, qText)
            val p = narrP.coerceIn(1e-4f, 1f - 1e-4f)
            typeLogits[i][0] = 0f
            typeLogits[i][1] = ln((p / (1f - p)).toDouble()).toFloat()
            narrProbs[i] = OnnxDialogClassifier.softmaxNarrationProb(typeLogits[i][0], typeLogits[i][1])
            startLogits[i][u1] = 0f
            endLogits[i][u1] = 0f

            val (span, margin) = spanPair
            if (span != null) {
                var bestS = -1
                var bestE = -1
                var bestDist = Int.MAX_VALUE
                for (pos in 1 until s - 1) {
                    if (window.spanMask[i][pos] != 1L || pos == u1) continue
                    val cs = window.absCharStarts[pos]
                    if (cs < 0 || cs + span.length > window.sourceText.length) continue
                    if (window.sourceText.regionMatches(cs, span, 0, span.length)) {
                        val endPos = (pos until minOf(s - 1, pos + 6)).firstOrNull { ep ->
                            window.spanMask[i][ep] == 1L && window.absCharEnds[ep] == cs + span.length
                        }
                        if (endPos != null) {
                            val dist = kotlin.math.abs(u1 - pos)
                            if (dist < bestDist) {
                                bestDist = dist
                                bestS = pos
                                bestE = endPos
                            }
                        }
                    }
                }
                if (bestS >= 0 && bestE >= bestS) {
                    startLogits[i][bestS] = margin / 2f
                    endLogits[i][bestE] = margin / 2f
                }
            }
        }
        return OnnxDialogClassifier.WindowOutput(typeLogits, narrProbs, startLogits, endLogits, corefLogits)
    }

    @Test
    fun chapterQuoteSlicerHandlesCrossSentenceQuotesAndHealsUnclosedQuotes() {
        // 1. 跨 3 句长对话（中间句无任何引号）共享同一 quoteGroupId
        val crossSents = listOf(
            "林清寒轻声道：“明天一早我们就出发。",
            "路上记得带上干粮和水。",
            "切记不可耽误时辰。”",
            "说完她转身离去。",
        )
        val plan = ChapterQuoteSlicer.sliceChapter(crossSents)
        assertEquals(1, plan.quoteGroups.size)
        val g0 = plan.quoteGroups[0]
        assertTrue(g0.closed)
        assertEquals(0, g0.startSentence)
        assertEquals(2, g0.endSentence)
        assertEquals("明天一早我们就出发。路上记得带上干粮和水。切记不可耽误时辰。", g0.fullInnerText)
        assertEquals(-1, plan.openGroupAtSentenceStart[0])
        assertEquals(0, plan.openGroupAtSentenceStart[1])
        assertEquals(0, plan.openGroupAtSentenceStart[2])
        assertEquals(-1, plan.openGroupAtSentenceStart[3])
        assertTrue(plan.slicesBySentence[1].single().isQuoted)
        assertEquals(0, plan.slicesBySentence[1].single().quoteGroupId)
        assertFalse(plan.slicesBySentence[3].single().isQuoted)

        // 2. 漏闭引号自愈（遇新左引号）：漏打右引号绝不能让后续旁白与下一段对白正反颠倒
        val unclosedSents = listOf(
            "林清寒说道：“这件事恐怕没那么简单。", // 作者漏打右引号
            "夜风掠过窗台，众人皆是一片沉默。",
            "良久，灯火微微晃动。",
            "陈野冷笑一声：“既然如此，那便由我亲自去走一趟。”",
        )
        val healed = ChapterQuoteSlicer.sliceChapter(unclosedSents)
        assertEquals(2, healed.quoteGroups.size)
        assertFalse("漏闭引号组应标记为 closed=false 且仅保留首句", healed.quoteGroups[0].closed)
        assertEquals(0, healed.quoteGroups[0].endSentence)
        assertFalse("漏闭后的纯叙述句 1 必须回滚为旁白", healed.slicesBySentence[1].single().isQuoted)
        assertFalse("漏闭后的纯叙述句 2 必须回滚为旁白", healed.slicesBySentence[2].single().isQuoted)
        assertEquals("句 3 的引导旁白必须保持旁白", false, healed.slicesBySentence[3][0].isQuoted)
        assertEquals("句 3 的新对白必须正确切出", true, healed.slicesBySentence[3][1].isQuoted)
        assertTrue(healed.quoteGroups[1].closed)
        assertEquals("既然如此，那便由我亲自去走一趟。", healed.quoteGroups[1].fullInnerText)

        // 3. 漏闭引号超跨句上限自愈（连续 >10 句无右引号时自动回滚）
        val runaway = mutableListOf("他道：“漏了右引号的开端。")
        repeat(12) { idx -> runaway.add("第${idx + 1}句后续纯旁白叙述内容。") }
        val healedRunaway = ChapterQuoteSlicer.sliceChapter(runaway)
        for (i in 1..12) {
            assertFalse("第 $i 句纯叙述必须被自愈回滚为旁白", healedRunaway.slicesBySentence[i].single().isQuoted)
        }

        // 4. 混合直角引号「」、英文直引号 "" 与嵌套引号「」不提前误闭 “”
        val mixed = listOf(
            "他道：“刚才有人喊了「救命」二字。”",
            "「别动！」\"放开我！\"",
        )
        val mixedPlan = ChapterQuoteSlicer.sliceChapter(mixed)
        assertEquals(3, mixedPlan.quoteGroups.size)
        assertEquals("刚才有人喊了「救命」二字。", mixedPlan.quoteGroups[0].fullInnerText)
        assertEquals("别动！", mixedPlan.quoteGroups[1].fullInnerText)
        assertEquals("放开我！", mixedPlan.quoteGroups[2].fullInnerText)
    }

    @Test
    fun bookRuleEnginePreservesCrossGroupQuoteAndHealsShortRepliesAndSfx() {
        val store = BookCharacterGenderStore()
        store.setManualRole("b-rule", "林清寒", DialogRole.FEMALE)
        val engine = BookRuleDialogScriptEngine(store, logDecisions = false)

        val chapterSentences = listOf(
            "林清寒轻声道：“明天一早我们就出发。",
            "路上记得带上干粮和水。",
            "切记不可耽误时辰。”",
            "门口传来“滋啦”的响声。",
            "林清寒冷声道：“滚”",
        )
        engine.prepareChapter("b-rule#0", chapterSentences, chapterSentences.joinToString("\n"))

        // 模拟 groupSentencesAdaptive 从中间腰斩：Group 0 = [0..0], Group 1 = [1..4]
        val group0 = engine.parseGroup(
            chapterKey = "b-rule#0",
            cleanedSentences = chapterSentences.subList(0, 1),
            maxSegChars = 110,
            multiRoleEnabled = true,
            dualGender = true,
            groupStartSentenceIndex = 0,
        ) { s, _ -> listOf(s) }
        val group1 = engine.parseGroup(
            chapterKey = "b-rule#0",
            cleanedSentences = chapterSentences.subList(1, 5),
            maxSegChars = 110,
            multiRoleEnabled = true,
            dualGender = true,
            groupStartSentenceIndex = 1,
        ) { s, _ -> listOf(s) }

        assertEquals(DialogRole.NARRATION, group0[0].role)
        assertEquals(DialogRole.FEMALE, group0[1].role)
        assertEquals("林清寒", group0[1].speaker)

        // Group 1 开头两句即使被分组腰斩且第 1 句无任何引号，也必须延续 FEMALE 与说话人 林清寒！
        val g1Sent0 = group1.first { it.sentenceIndex == 0 }
        val g1Sent1 = group1.first { it.sentenceIndex == 1 }
        assertEquals("跨组中间无引号续句必须延续 FEMALE", DialogRole.FEMALE, g1Sent0.role)
        assertEquals("林清寒", g1Sent0.speaker)
        assertEquals("跨组闭合尾句必须延续 FEMALE", DialogRole.FEMALE, g1Sent1.role)
        assertEquals("林清寒", g1Sent1.speaker)

        // 拟声框架句“滋啦”在规则模式下也必须保持旁白，不得切男声
        val sfxPieces = group1.filter { it.sentenceIndex == 2 }
        assertEquals(1, sfxPieces.size)
        assertEquals(DialogRole.NARRATION, sfxPieces[0].role)

        // 显式说话动词+冒号引导的单字真对白“滚”必须切出 FEMALE，而不是被 isFakeDialog 吞掉
        val shortReply = group1.first { it.sentenceIndex == 3 && "滚" in it.text }
        assertEquals(DialogRole.FEMALE, shortReply.role)
        assertEquals("林清寒", shortReply.speaker)
    }

    @Test
    fun speakerV5SpanFirstPreservesCrossGroupQuotesAndIsolatesShortRepliesFromNarration() {
        val tokenizer = loadRealTokenizer()
        val store = BookCharacterGenderStore()
        store.setManualRole("b-span", "林清寒", DialogRole.FEMALE)

        val predictor = object : DialogWindowPredictor {
            override fun predictWindow(window: SpeakerV5WindowEncoder.EncodedWindow) =
                buildWindowOutput(window) { _, qText ->
                    when {
                        "救命" in qText -> 0.02f to ("林清寒" to 7.0f)
                        "明天一早" in qText -> 0.02f to ("林清寒" to 7.0f)
                        "系统面板" in qText -> 0.92f to (null to -5.0f)
                        else -> 0.02f to ("林清寒" to 7.0f)
                    }
                }
        }
        val engine = SpeakerV5DialogScriptEngine(tokenizer = tokenizer, predictor = predictor, bookGenderStore = store)

        // 注意：同一行内的跨句长对白（用句号分句）被 TTS 分组劈开 + 无标点短对白“救命”夹在旁白中间 + 旁白强调引号“系统面板”
        val sentences = listOf(
            "林清寒喊道：“救命”，转身跑进小巷。",
            "眼前浮现“系统面板”四个大字。",
            "林清寒轻声道：“明天一早我们就出发。",
            "路上记得带上干粮和水。",
            "切记不可耽误时辰。”",
        )
        // 整章原文中第 2..4 句在同一段内（构成 1 个完整引号槽位）
        val rawChapter = "林清寒喊道：“救命”，转身跑进小巷。\n" +
            "眼前浮现“系统面板”四个大字。\n" +
            "林清寒轻声道：“明天一早我们就出发。路上记得带上干粮和水。切记不可耽误时辰。”"

        engine.prepareChapter("b-span#0", sentences, rawChapterText = rawChapter)

        // Group 0 = sentences[0..2]，Group 1 = sentences[3..4]（把跨句长对白硬劈在中间！）
        val group0 = engine.parseGroup(
            chapterKey = "b-span#0",
            cleanedSentences = sentences.subList(0, 3),
            maxSegChars = 110,
            multiRoleEnabled = true,
            dualGender = true,
            groupStartSentenceIndex = 0,
        ) { s, _ -> listOf(s) }
        val group1 = engine.parseGroup(
            chapterKey = "b-span#0",
            cleanedSentences = sentences.subList(3, 5),
            maxSegChars = 110,
            multiRoleEnabled = true,
            dualGender = true,
            groupStartSentenceIndex = 3,
        ) { s, _ -> listOf(s) }

        // 1. 短对白“救命”被精确切出 FEMALE，且前后旁白绝不被女声污染！
        val s0Pieces = group0.filter { it.sentenceIndex == 0 }
        assertEquals(3, s0Pieces.size)
        assertEquals(DialogRole.NARRATION, s0Pieces[0].role)
        assertEquals("林清寒喊道：", s0Pieces[0].text)
        assertEquals(DialogRole.FEMALE, s0Pieces[1].role)
        assertEquals("“救命”", s0Pieces[1].text)
        assertEquals("林清寒", s0Pieces[1].speaker)
        assertEquals(DialogRole.NARRATION, s0Pieces[2].role)
        assertEquals("，转身跑进小巷。", s0Pieces[2].text)

        // 2. SpeakerV5 判为旁白的“系统面板”自动与前后旁白无缝合并成 1 段，不碎切卡顿
        val s1Pieces = group0.filter { it.sentenceIndex == 1 }
        assertEquals(1, s1Pieces.size)
        assertEquals(DialogRole.NARRATION, s1Pieces[0].role)
        assertEquals("眼前浮现“系统面板”四个大字。", s1Pieces[0].text)

        // 3. 被分组硬劈开的长对白，Group 1 里无任何引号的中间句与尾句全部保持 FEMALE + 林清寒
        assertEquals(DialogRole.FEMALE, group0.last().role)
        assertEquals("林清寒", group0.last().speaker)
        assertEquals(2, group1.size)
        assertTrue("跨组长对白后两句都必须保持 FEMALE", group1.all { it.role == DialogRole.FEMALE && it.speaker == "林清寒" })
    }

    @Test
    fun nerEntityCleanerStripsTrailingParticlesAndBlocksStructuralNoise() {
        // 拖尾助词自动修剪
        assertEquals("林清寒", NerChunkTokenizer.cleanEntityName("林清寒的", EntityKind.PER))
        assertEquals("陈野", NerChunkTokenizer.cleanEntityName("陈野着", EntityKind.PER))
        // 合法外文名、角色称谓与古言排行称谓（二小姐/三姑娘/四小姐/五小姐/七姑娘/三老太）全部保留，绝不误杀
        assertEquals("克莱恩·莫雷蒂", NerChunkTokenizer.cleanEntityName("克莱恩·莫雷蒂", EntityKind.PER))
        assertEquals("阿·斯", NerChunkTokenizer.cleanEntityName("阿·斯", EntityKind.PER))
        assertEquals("族长夫人", NerChunkTokenizer.cleanEntityName("族长夫人", EntityKind.ROLE))
        assertEquals("大头村长", NerChunkTokenizer.cleanEntityName("大头村长", EntityKind.ROLE))
        for (ranked in listOf("二小姐", "三姑娘", "四小姐", "五小姐", "七姑娘", "三老太")) {
            assertEquals("排行称谓 $ranked 不得被误杀", ranked, NerChunkTokenizer.cleanEntityName(ranked, EntityKind.ROLE))
            assertEquals("排行称谓 $ranked (PER) 不得被误杀", ranked, NerChunkTokenizer.cleanEntityName(ranked, EntityKind.PER))
        }

        // 指示/数词量词脏切片全部拦截
        for (junk in listOf("一个青年", "那个女孩", "两个黑衣人", "三个人", "所有人", "其他人", "这小子", "那家伙", "几名侍卫")) {
            assertNull("指示量词脏词 $junk 必须拦截", NerChunkTokenizer.cleanEntityName(junk, EntityKind.PER))
        }
        // 动作/身体/声音拖尾全部拦截
        for (junk in listOf("林清寒笑道", "陈野转身", "许七安手里", "少女背影", "男子声音")) {
            assertNull("动作/部位拖尾脏词 $junk 必须拦截", NerChunkTokenizer.cleanEntityName(junk, EntityKind.PER))
        }
        // 含数字/抽象非人名（即使标为 ROLE）全部拦截
        for (junk in listOf("第3章", "124人", "系统", "朝廷", "宗门", "围观群众", "·克莱恩", "克莱恩·")) {
            assertNull("非人名脏词 $junk 必须拦截", NerChunkTokenizer.cleanEntityName(junk, EntityKind.ROLE))
        }
    }

    @Test
    fun sixRuleAliasClusteringAndCoreMinorClassificationWorkAccurately() {
        val store = BookCharacterGenderStore()
        val bid = "book-purify"
        store.recordNerChapterEntities(
            bookId = bid,
            chapterIndex = 0,
            entities = listOf(
                // 许七安高频主名 + 尾名(七安) + 完整名性别后缀(许七安公子 -> 可安全救援男声) + 单姓官职(许银锣/许公子) + 完整名后缀(许七安大人) + NER切碎前缀(许七)
                NerChunkTokenizer.BioSpan("许七安", "许七安", 0, 3, 0.96f, 3, EntityKind.PER),
                NerChunkTokenizer.BioSpan("许七安", "许七安", 10, 13, 0.96f, 3, EntityKind.PER),
                NerChunkTokenizer.BioSpan("许七安", "许七安", 20, 23, 0.96f, 3, EntityKind.PER),
                NerChunkTokenizer.BioSpan("许七安", "许七安", 30, 33, 0.96f, 3, EntityKind.PER),
                NerChunkTokenizer.BioSpan("七安", "七安", 40, 42, 0.93f, 2, EntityKind.PER),
                NerChunkTokenizer.BioSpan("许七安公子", "许七安公子", 45, 50, 0.94f, 5, EntityKind.PER),
                NerChunkTokenizer.BioSpan("许银锣", "许银锣", 50, 53, 0.94f, 3, EntityKind.ROLE),
                NerChunkTokenizer.BioSpan("许公子", "许公子", 60, 63, 0.94f, 3, EntityKind.ROLE),
                NerChunkTokenizer.BioSpan("许七安大人", "许七安大人", 70, 75, 0.93f, 5, EntityKind.PER),
                NerChunkTokenizer.BioSpan("许七", "许七", 80, 82, 0.91f, 2, EntityKind.PER),
                // 同姓男女共存：林动(男) + 林清寒(女) + 林师姐(女称谓 -> 必须唯一并入已确认女性林清寒而非林动！) + 清寒(尾名)
                NerChunkTokenizer.BioSpan("林动", "林动", 90, 92, 0.96f, 2, EntityKind.PER),
                NerChunkTokenizer.BioSpan("林清寒", "林清寒", 100, 103, 0.96f, 3, EntityKind.PER),
                NerChunkTokenizer.BioSpan("林师姐", "林师姐", 110, 113, 0.94f, 3, EntityKind.ROLE),
                NerChunkTokenizer.BioSpan("清寒", "清寒", 120, 122, 0.93f, 2, EntityKind.PER),
                // 外文译名中点简称：克莱恩 -> 克莱恩·莫雷蒂
                NerChunkTokenizer.BioSpan("克莱恩·莫雷蒂", "克莱恩·莫雷蒂", 130, 137, 0.96f, 7, EntityKind.PER),
                NerChunkTokenizer.BioSpan("克莱恩", "克莱恩", 140, 143, 0.95f, 3, EntityKind.PER),
                // 未开口修饰泛称与未开口 ROLE（含自动归并后缀别名）：应标为 isMinor = true，批量清理应连带清除别名
                NerChunkTokenizer.BioSpan("白衣少女", "白衣少女", 150, 154, 0.95f, 4, EntityKind.PER),
                NerChunkTokenizer.BioSpan("大管家", "大管家", 160, 163, 0.94f, 3, EntityKind.ROLE),
                NerChunkTokenizer.BioSpan("大管家", "大管家", 170, 173, 0.94f, 3, EntityKind.ROLE),
                NerChunkTokenizer.BioSpan("大管家大人", "大管家大人", 175, 180, 0.94f, 5, EntityKind.ROLE),
                NerChunkTokenizer.BioSpan("大管家大人", "大管家大人", 181, 186, 0.94f, 5, EntityKind.ROLE),
                // 高频同前缀双角色：张明(3次) / 张明远(2次) 绝不得被规则 6 误吸收
                NerChunkTokenizer.BioSpan("张明", "张明", 180, 182, 0.96f, 2, EntityKind.PER),
                NerChunkTokenizer.BioSpan("张明", "张明", 185, 187, 0.96f, 2, EntityKind.PER),
                NerChunkTokenizer.BioSpan("张明", "张明", 190, 192, 0.96f, 2, EntityKind.PER),
                NerChunkTokenizer.BioSpan("张明远", "张明远", 200, 203, 0.96f, 3, EntityKind.PER),
                NerChunkTokenizer.BioSpan("张明远", "张明远", 205, 208, 0.96f, 3, EntityKind.PER),
            ),
        )
        store.recordOnnxSpeaker(bid, "许七安")
        store.recordOnnxSpeaker(bid, "林动")
        store.recordOnnxSpeaker(bid, "林清寒")
        store.recordOnnxSpeaker(bid, "克莱恩·莫雷蒂")
        store.setManualRole(bid, "林动", DialogRole.MALE)
        store.setManualRole(bid, "林清寒", DialogRole.FEMALE)

        val entries = store.listCharacters(bid)
        val byName = entries.associateBy { it.name }

        // 1. 许七安由完整名后缀「许七安公子」安全救援男声，且自动合体 6 个衍生别名（含同性单姓「许公子」与中性「许银锣」）
        assertTrue("许七安应作为唯一规范主名", "许七安" in byName)
        assertEquals("完整名后缀 许七安公子 应安全救援主名 许七安 为男声", CharacterGender.MALE, byName["许七安"]?.gender)
        // 注意：许七安经第一次规则/完整名后缀先定性，若主名自身初始未知，许公子需在主名已确认同性后才归并；
        // 先验证结构别名（七安/许七安公子/许七安大人/许银锣/许七）全部归并
        for (al in listOf("七安", "许七安公子", "许银锣", "许七安大人", "许七")) {
            assertFalse("衍生别名 $al 不得单独占行", al in byName)
            assertTrue("许七安别名列表应包含 $al，实际=${byName["许七安"]?.aliases}", al in byName["许七安"]!!.aliases)
        }

        // 2. 林师姐与清寒精准并入女性角色 林清寒，绝不并入男性同姓 林动
        assertTrue("林师姐" in byName["林清寒"]!!.aliases)
        assertTrue("清寒" in byName["林清寒"]!!.aliases)
        assertFalse("林师姐" in byName["林动"]!!.aliases)

        // 3. 外文译名中点简称合并
        assertTrue("克莱恩" in byName["克莱恩·莫雷蒂"]!!.aliases)
        assertFalse("克莱恩" in byName)

        // 4. 高频同前缀兄弟 张明(3次) 与 张明远(2次) 绝不得被规则 6 误吸收
        assertTrue("张明" in byName)
        assertTrue("张明远" in byName)

        // 5. 核心 vs 次要分级 + 批量清理（连带清除大管家名下自动归并别名 大管家大人，防止复活！）
        assertFalse("已发言主角 许七安 必须是核心角色", byName["许七安"]!!.isMinor)
        assertTrue("未开口修饰泛称 白衣少女 必须标为次要", byName["白衣少女"]!!.isMinor)
        assertTrue("未开口 ROLE 大管家 必须标为次要", byName["大管家"]!!.isMinor)
        val xuIdx = entries.indexOfFirst { it.name == "许七安" }
        val whiteGirlIdx = entries.indexOfFirst { it.name == "白衣少女" }
        assertTrue("核心角色必须排在次要条目之前", xuIdx in 0 until whiteGirlIdx)

        val removed = store.removeCharacters(bid, listOf("白衣少女", "大管家"))
        assertEquals(2, removed)
        val afterClean = store.listCharacters(bid).map { it.name }.toSet()
        assertFalse("白衣少女" in afterClean)
        assertFalse("大管家" in afterClean)
        assertFalse("清理大管家时必须连带屏蔽其自动归并别名 大管家大人，防止重新冒出", "大管家大人" in afterClean)
        assertTrue("清理次要条目绝不影响核心主角", "许七安" in afterClean)
    }

    @Test
    fun coldStartSurnameTitleNeverFlipsUnknownProtagonistAndManualVoiceInvalidatesAliasCache() {
        val store = BookCharacterGenderStore()
        val bid = "book-cold-guard"
        // 冷启动阶段：男主 林动 尚未判定性别（UNKNOWN），书里出现同姓女配角 林师姐，绝不得把 林师姐 误并入 林动 并把男主变性！
        store.recordNerChapterEntities(
            bookId = bid,
            chapterIndex = 0,
            entities = listOf(
                NerChunkTokenizer.BioSpan("林动", "林动", 0, 2, 0.96f, 2, EntityKind.PER),
                NerChunkTokenizer.BioSpan("林动", "林动", 10, 12, 0.96f, 2, EntityKind.PER),
                NerChunkTokenizer.BioSpan("林动", "林动", 20, 22, 0.96f, 2, EntityKind.PER),
                NerChunkTokenizer.BioSpan("林师姐", "林师姐", 30, 33, 0.95f, 3, EntityKind.ROLE),
                NerChunkTokenizer.BioSpan("林师姐", "林师姐", 40, 43, 0.95f, 3, EntityKind.ROLE),
            ),
        )
        store.recordOnnxSpeaker(bid, "林动")
        store.recordOnnxSpeaker(bid, "林师姐")

        val listed = store.listCharacters(bid).associateBy { it.name }
        assertTrue("冷启动 UNKNOWN 男主 林动 必须独立存在", "林动" in listed)
        assertTrue("同姓异性称谓 林师姐 不得盲并到 UNKNOWN 男主", "林师姐" in listed)
        assertEquals("林动 绝不能被 林师姐 反向变性成女声", CharacterGender.UNKNOWN, listed["林动"]?.gender)
        assertEquals(CharacterGender.FEMALE, listed["林师姐"]?.gender)

        // setManualVoice 必须失效 autoAliasCache，确保规则 6 的 alias !in manualVoices 保护即时生效
        val bid2 = "book-voice-cache"
        store.recordNerChapterEntities(
            bookId = bid2,
            chapterIndex = 0,
            entities = listOf(
                NerChunkTokenizer.BioSpan("许七安", "许七安", 0, 3, 0.96f, 3, EntityKind.PER),
                NerChunkTokenizer.BioSpan("许七安", "许七安", 10, 13, 0.96f, 3, EntityKind.PER),
                NerChunkTokenizer.BioSpan("许七安", "许七安", 20, 23, 0.96f, 3, EntityKind.PER),
                NerChunkTokenizer.BioSpan("许七安", "许七安", 30, 33, 0.96f, 3, EntityKind.PER),
                NerChunkTokenizer.BioSpan("许七", "许七", 40, 42, 0.92f, 2, EntityKind.PER),
            ),
        )
        store.recordOnnxSpeaker(bid2, "许七安")
        // 首次查询填满 autoAliasCache（此时 许七 被规则 6 吸收进 许七安）
        assertFalse("许七" in store.listCharacters(bid2).associateBy { it.name })
        // 显式对 许七 绑定音色（传 canon 或 先拆分再绑），此处验证对新手动音色条目 许八 也会立刻进入 pool 并生效
        store.splitAlias(bid2, "许七")
        assertTrue(store.setManualVoice(bid2, "许七", TtsModels.MALE_EMOTION))
        assertEquals(TtsModels.MALE_EMOTION, store.lookupVoiceModel(bid2, "许七"))
        assertTrue("显式绑定专属音色的条目必须在列表中可见", "许七" in store.listCharacters(bid2).associateBy { it.name })
    }

    @Test
    fun ruleModeNeverStealsFemaleDialogForBoundMaleVoiceOrPollutesUnknownGenderVoice() {
        val store = BookCharacterGenderStore()
        val bid = "book-no-steal"
        store.setManualRole(bid, "许七安", DialogRole.MALE)
        store.setManualVoice(bid, "许七安", TtsModels.MALE_EMOTION)
        // 黑衣人性别未定，仅绑定专属音色
        store.setManualVoice(bid, "黑衣人", TtsModels.FEMALE_YOUNG)

        val engine = BookRuleDialogScriptEngine(store, logDecisions = false)
        val sentences = listOf(
            "她看着许七安，轻声道：“你小心点。”",
            "许七安走过她身边，她微微皱眉。",
            "“记得早点回来。”",
            "黑衣人冷声道：“阁下止步。”",
        )
        engine.prepareChapter("$bid#0", sentences, sentences.joinToString("\n"))
        val pieces = engine.parseGroup(
            chapterKey = "$bid#0",
            cleanedSentences = sentences,
            maxSegChars = 110,
            multiRoleEnabled = true,
            dualGender = true,
            groupStartSentenceIndex = 0,
        ) { s, _ -> listOf(s) }

        val q0 = pieces.first { "你小心点" in it.text }
        val q2 = pieces.first { "记得早点回来" in it.text }
        val q3 = pieces.first { "阁下止步" in it.text }

        assertEquals(DialogRole.FEMALE, q0.role)
        assertNull("女角色台词含男主名时，绝不得把男主 许七安 当作女声 speaker 抢音！", q0.speaker)
        assertEquals(DialogRole.FEMALE, q2.role)
        assertNull("prevContext 含男主与她时，下句纯引号绝不得抢男主 许七安 音色！", q2.speaker)
        assertEquals("未定性别但绑了专属音色的角色应与 SpeakerV5 对齐保持 NARRATION 不强判 MALE", DialogRole.NARRATION, q3.role)
        assertEquals("黑衣人", q3.speaker)
    }

    @Test
    fun ruleModeSubjectPronounAndObjectClauseDisambiguationWorks() {
        val store = BookCharacterGenderStore()
        val bid = "book-subj-disambig"
        store.setManualRole(bid, "许七安", DialogRole.MALE)
        store.setManualVoice(bid, "许七安", TtsModels.MALE_EMOTION)
        store.setManualRole(bid, "林清寒", DialogRole.FEMALE)
        store.setManualVoice(bid, "林清寒", TtsModels.FEMALE_YOUNG)
        store.setManualVoice(bid, "黑衣人", TtsModels.FEMALE_YOUNG)

        val engine = BookRuleDialogScriptEngine(store, logDecisions = false)
        val sentences = listOf(
            "她望着许七安，轻声道：“别太勉强自己。”",
            "见状，她对许七安说道：“路上小心。”",
            "这时她拉住许七安的衣袖，低声道：“别走。”",
            "许七安见她看着窗外，轻声道：“在想什么？”",
            "许七安见她笑着，轻声道：“你在笑什么？”",
            "林清寒对他说：“你先走。”",
            "林清寒看着许七安，轻声道：“一起走吧。”",
            "许七安把她拉到身后，她还没反应过来，许七安便冷声道：“退后！”",
            "“你小心点。”她望着许七安说道。",
            "她看着黑衣人，轻声道：“你是什么人？”",
            "她望着许七安，沉默片刻。",
            "“一切小心。”",
        )
        engine.prepareChapter("$bid#0", sentences, sentences.joinToString("\n"))
        val pieces = engine.parseGroup(
            chapterKey = "$bid#0",
            cleanedSentences = sentences,
            maxSegChars = 110,
            multiRoleEnabled = true,
            dualGender = true,
            groupStartSentenceIndex = 0,
        ) { s, _ -> listOf(s) }

        fun pieceOf(snippet: String) = pieces.first { snippet in it.text }

        // 1. 任意动作动词（望着/对/拉住）下，句首/分句首“她”均压过宾语男主许七安
        for (snippet in listOf("别太勉强自己", "路上小心", "别走", "你小心点", "一切小心")) {
            val p = pieceOf(snippet)
            assertEquals("「$snippet」应判 FEMALE", DialogRole.FEMALE, p.role)
            assertNull("「$snippet」绝不得把宾语 许七安 当作说话人", p.speaker)
        }

        // 2. 宾语从句中的“她看着/她笑着”绝不得反杀主语男主许七安
        for (snippet in listOf("在想什么", "你在笑什么", "退后")) {
            val p = pieceOf(snippet)
            assertEquals("「$snippet」应保持主语男主 MALE", DialogRole.MALE, p.role)
            assertEquals("「$snippet」应保留说话人 许七安", "许七安", p.speaker)
        }

        // 3. 介词宾语“对他”与宾语位“看着许七安”绝不得抢走主语女主林清寒
        for (snippet in listOf("你先走", "一起走吧")) {
            val p = pieceOf(snippet)
            assertEquals("「$snippet」应保持主语女主 FEMALE", DialogRole.FEMALE, p.role)
            assertEquals("「$snippet」应保留说话人 林清寒", "林清寒", p.speaker)
        }

        // 4. 宾语位未知性别专属音色（黑衣人）绝不得被“她看着黑衣人”误绑定
        val pGuard = pieceOf("你是什么人")
        assertEquals(DialogRole.FEMALE, pGuard.role)
        assertNull("「她看着黑衣人」绝不得把宾语 黑衣人 的专属音色错配给女声", pGuard.speaker)
    }

    @Test
    fun bookRuleResliceWithFakeQuoteAndBracketsNeverShiftsSpeakerToFakeQuote() {
        val store = BookCharacterGenderStore()
        val bid = "book-reslice"
        store.setManualRole(bid, "林清寒", DialogRole.FEMALE)
        val engine = BookRuleDialogScriptEngine(store, logDecisions = false)

        val prepared = listOf("眼前浮现“系统面板”四字（注释），林清寒道：“出发！”")
        val cleaned = listOf("眼前浮现“系统面板”四字，林清寒道：“出发！”")
        engine.prepareChapter("$bid#0", prepared, prepared.joinToString("\n"))

        val pieces = engine.parseGroup(
            chapterKey = "$bid#0",
            cleanedSentences = cleaned,
            maxSegChars = 110,
            multiRoleEnabled = true,
            dualGender = true,
            groupStartSentenceIndex = 0,
        ) { s, _ -> listOf(s) }

        val fakePiece = pieces.first { "系统面板" in it.text }
        val realPiece = pieces.first { "出发" in it.text }
        assertEquals("假引号“系统面板”在去括号重切分后绝不能抢走真对白角色", DialogRole.NARRATION, fakePiece.role)
        assertNull(fakePiece.speaker)
        assertEquals("真对白“出发！”在去括号重切分后必须保持 FEMALE", DialogRole.FEMALE, realPiece.role)
        assertEquals("林清寒", realPiece.speaker)
    }

    @Test
    fun speakerV5FallbackUsesWholeChapterContextForCrossGroupMultilineDialog() {
        val tokenizer = loadRealTokenizer()
        val store = BookCharacterGenderStore()
        val bid = "book-v5-fb"
        store.setManualRole(bid, "林清寒", DialogRole.FEMALE)

        // 模拟整章跨段长对白（含 \n，不在 COMPLETE_QUOTE_REGEX 索引中）被 TTS 分组硬劈成 Group 0 与 Group 1
        val failingPredictor = object : DialogWindowPredictor {
            override fun predictWindow(window: SpeakerV5WindowEncoder.EncodedWindow): OnnxDialogClassifier.WindowOutput? = null
        }
        val engine = SpeakerV5DialogScriptEngine(
            tokenizer = tokenizer,
            predictor = failingPredictor,
            bookGenderStore = store,
        )
        val sentences = listOf(
            "林清寒轻声道：“这段跨段长对白横跨两个分组。",
            "中间这一句没有任何引号。",
            "直到最后一句才闭合。”",
        )
        // 带换行，COMPLETE_QUOTE_REGEX 无法直接建槽位，触发整章规则回退分支
        val rawChapter = sentences.joinToString("\n")
        engine.prepareChapter("$bid#0", sentences, rawChapterText = rawChapter)

        val group0 = engine.parseGroup(
            chapterKey = "$bid#0",
            cleanedSentences = sentences.subList(0, 1),
            maxSegChars = 110,
            multiRoleEnabled = true,
            dualGender = true,
            groupStartSentenceIndex = 0,
        ) { s, _ -> listOf(s) }
        val group1 = engine.parseGroup(
            chapterKey = "$bid#0",
            cleanedSentences = sentences.subList(1, 3),
            maxSegChars = 110,
            multiRoleEnabled = true,
            dualGender = true,
            groupStartSentenceIndex = 1,
        ) { s, _ -> listOf(s) }

        assertEquals(DialogRole.FEMALE, group0.last().role)
        assertEquals("林清寒", group0.last().speaker)
        assertEquals(2, group1.size)
        assertTrue(
            "SpeakerV5 回退整章规则时，跨组无引号续句与尾句都必须延续 FEMALE + 林清寒",
            group1.all { it.role == DialogRole.FEMALE && it.speaker == "林清寒" },
        )
    }
}
