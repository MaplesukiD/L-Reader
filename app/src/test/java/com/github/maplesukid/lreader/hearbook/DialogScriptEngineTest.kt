package com.github.maplesukid.lreader.hearbook

import com.github.maplesukid.lreader.hearbook.audio.BookCharacterGenderStore
import com.github.maplesukid.lreader.hearbook.audio.BookRuleDialogScriptEngine
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.DialogRole
import com.github.maplesukid.lreader.hearbook.audio.DialogWindowPredictor
import com.github.maplesukid.lreader.hearbook.audio.GenerationScheduler
import com.github.maplesukid.lreader.hearbook.audio.RuleDialogScriptEngine
import com.github.maplesukid.lreader.hearbook.audio.SpeakerV5DialogScriptEngine
import com.github.maplesukid.lreader.hearbook.audio.SpeakerV5WindowEncoder
import com.github.maplesukid.lreader.hearbook.audio.WordPieceTokenizer
import com.github.maplesukid.tts.local.OnnxDialogClassifier
import java.io.File
import kotlin.math.ln
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 端侧剧本引擎与整书角色性别表回归测试（全面迁移至 Speaker v5.4 架构，保留全部历史边界与防回归断言）。
 */
class DialogScriptEngineTest {

    private data class QuoteMock(
        val narrProb: Float,
        val span: String?,
        val margin: Float,
        val corefParentLocalIdx: Int? = null,
    )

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

    /**
     * 构造真实的 [OnnxDialogClassifier.WindowOutput]，让每个测试都完整经过
     * [SpeakerV5WindowEncoder.decodeBestSpan] 与 [SpeakerV5ClusterDecoder] 生产代码路径。
     */
    private fun buildWindowOutput(
        window: SpeakerV5WindowEncoder.EncodedWindow,
        specFor: (localIdx: Int, quoteText: String, prevText: String) -> QuoteMock,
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
            val prevStart = (innerStart - 1 - 60).coerceAtLeast(0)
            val prevText = window.sourceText.substring(prevStart, (innerStart - 1).coerceAtLeast(prevStart))
            val spec = specFor(i, qText, prevText)

            val p = spec.narrProb.coerceIn(1e-4f, 1f - 1e-4f)
            typeLogits[i][0] = 0f
            typeLogits[i][1] = ln((p / (1f - p)).toDouble()).toFloat()
            narrProbs[i] = OnnxDialogClassifier.softmaxNarrationProb(typeLogits[i][0], typeLogits[i][1])
            startLogits[i][u1] = 0f
            endLogits[i][u1] = 0f

            if (spec.span != null) {
                var bestStartPos = -1
                var bestEndPos = -1
                var bestDist = Int.MAX_VALUE
                for (pos in 1 until s - 1) {
                    if (window.spanMask[i][pos] != 1L || pos == u1) continue
                    val cs = window.absCharStarts[pos]
                    if (cs < 0 || cs + spec.span.length > window.sourceText.length) continue
                    if (window.sourceText.regionMatches(cs, spec.span, 0, spec.span.length)) {
                        val endPos = (pos until minOf(s - 1, pos + 6)).firstOrNull { ep ->
                            window.spanMask[i][ep] == 1L && window.absCharEnds[ep] == cs + spec.span.length
                        }
                        if (endPos != null) {
                            val dist = kotlin.math.abs(u1 - pos)
                            if (dist < bestDist) {
                                bestDist = dist
                                bestStartPos = pos
                                bestEndPos = endPos
                            }
                        }
                    }
                }
                if (bestStartPos >= 0 && bestEndPos >= bestStartPos) {
                    startLogits[i][bestStartPos] = spec.margin / 2f
                    endLogits[i][bestEndPos] = spec.margin / 2f
                }
            }
            val parent = spec.corefParentLocalIdx
            if (parent != null && parent in 0 until i) {
                corefLogits[i][parent] = 6.0f
                corefLogits[i][i] = 0.0f
            }
        }
        return OnnxDialogClassifier.WindowOutput(typeLogits, narrProbs, startLogits, endLogits, corefLogits)
    }

    @Test
    fun wordPieceTokenizerTokenizesCjkAsciiSubwordsAndSanitizes() {
        val vocab = mapOf(
            "[UNK]" to 100,
            "[CLS]" to 101,
            "[SEP]" to 102,
            "她" to 200,
            "笑" to 201,
            "你" to 202,
            "好" to 203,
            "ok" to 204,
            "##ay" to 205,
        )
        val tok = WordPieceTokenizer(vocab)
        val pieces = tok.tokenizeWithOffsets("她笑 你好Okay")
        assertEquals(listOf(200, 201, 202, 203, 204, 205), pieces.map { it.id })
        assertEquals(listOf(0, 1, 3, 4, 5, 7), pieces.map { it.charStart })
        assertEquals(listOf(1, 2, 4, 5, 7, 9), pieces.map { it.charEnd })
        assertEquals("“你好”", WordPieceTokenizer.normalizeQuotes("「你好」"))
        assertEquals("你好\n世界\t！", WordPieceTokenizer.sanitize("你好\r\n\u0000世界\uD83D\uDE00\t！"))
    }

    @Test
    fun bookGenderStoreAppliesUniversalTableBRulesAndSafeLookup() {
        val store = BookCharacterGenderStore()
        val chapterText = """
            洛青舟这才松开了她，冷笑一声。
            黎漠看着她的俏脸，微微皱眉。
            少年洛青舟道：“老子才不怕！”
            林清寒微微一笑，她轻声道：“本姑娘自有打算。”
            洛青舟看向蓝烟，道：“姑娘，请留步。”
            一块月白色的手帕掉在地上。
        """.trimIndent()
        store.ingestChapter(bookId = "book-1", chapterKey = "book-1#0", rawText = chapterText)

        assertEquals("林清寒应由严格同句她+自称判女", DialogRole.FEMALE, store.lookupRole("book-1", "林清寒"))
        assertEquals("蓝烟应由宾语呼语规则判女", DialogRole.FEMALE, store.lookupRole("book-1", "蓝烟"))
        assertEquals("洛青舟应由称谓与自称判男", DialogRole.MALE, store.lookupRole("book-1", "洛青舟"))
        assertNull("黎漠看着她的俏脸绝不能给黎漠记女票", store.lookupRole("book-1", "黎漠"))
        assertNull("月白色后缀保护下绝不能把月白记入角色表", store.lookupRole("book-1", "月白"))

        // 安全查表验证：再加入同后缀女性角色“苏青舟”，验证截短 span="青舟" 绝不子串误命中
        store.ingestChapter("book-1", "book-1#1", "少女苏青舟笑道：“本姑娘来了。”")
        assertEquals(DialogRole.FEMALE, store.lookupRole("book-1", "苏青舟"))
        assertNull(
            "截短 span 青舟在存在双候选且无前字时不得误命中，应诚实返回 null（UNKNOWN）",
            store.resolveSpeakerRole("book-1", rawSpan = "青舟"),
        )
        assertEquals(
            "截短 span 青舟向原文前补 1 字“洛”后精确命中洛青舟=MALE",
            DialogRole.MALE,
            store.resolveSpeakerRole("book-1", rawSpan = "青舟", contextText = "洛青舟道", spanCharStart = 1),
        )
        assertEquals(
            "截短 span 青舟向原文前补 1 字“苏”后精确命中苏青舟=FEMALE",
            DialogRole.FEMALE,
            store.resolveSpeakerRole("book-1", rawSpan = "青舟", contextText = "苏青舟道", spanCharStart = 1),
        )
    }

    @Test
    fun speakerV5EngineResolvesFemaleViaBookTableAndCachesByChapter() {
        val tokenizer = loadRealTokenizer()
        val store = BookCharacterGenderStore()
        var calls = 0
        val predictor = object : DialogWindowPredictor {
            override fun predictWindow(window: SpeakerV5WindowEncoder.EncodedWindow): OnnxDialogClassifier.WindowOutput {
                calls++
                return buildWindowOutput(window) { _, _, _ -> QuoteMock(0.02f, "林清寒", 6.5f) }
            }
        }
        val engine = SpeakerV5DialogScriptEngine(tokenizer = tokenizer, predictor = predictor, bookGenderStore = store)
        engine.warmupBook("bookA", listOf("bookA#0" to "少女林清寒微微一笑，她轻轻点头。"))
        val sentences = listOf("林清寒微微一笑：“今日便到此为止吧。”")
        engine.prepareChapter("bookA#1", sentences)

        val first = engine.parseGroup("bookA#1", sentences, 110, multiRoleEnabled = true, dualGender = true) { s, _ -> listOf(s) }
        val second = engine.parseGroup("bookA#1", sentences, 110, multiRoleEnabled = true, dualGender = true) { s, _ -> listOf(s) }

        assertEquals(DialogRole.FEMALE, first.last().role)
        assertEquals(DialogRole.FEMALE, second.last().role)
        assertEquals("同章同句应命中窗口缓存，不重复推理", 1, calls)
    }

    @Test
    fun speakerV5EngineHandlesMixedGenderObjectTrapLowMarginAndNarration() {
        val tokenizer = loadRealTokenizer()
        val store = BookCharacterGenderStore()
        store.ingestChapter("bookB", "bookB#0", "少年洛青舟道：“老子不去。”")
        val predictor = object : DialogWindowPredictor {
            override fun predictWindow(window: SpeakerV5WindowEncoder.EncodedWindow) =
                buildWindowOutput(window) { _, quote, _ ->
                    when {
                        "系统提示" in quote -> QuoteMock(0.88f, "少女", 5.0f)
                        "郡主" in quote -> QuoteMock(0.05f, "洛青舟", 7.2f)
                        else -> QuoteMock(0.08f, "少女", -2.5f) // 低于 marginTh=1.5，必须回退 NARRATION
                    }
                }
        }
        val engine = SpeakerV5DialogScriptEngine(tokenizer = tokenizer, predictor = predictor, bookGenderStore = store)
        val sentences = listOf(
            "洛青舟这才松开了她，道：“郡主，睡了吗？”",
            "少女轻声道：“这里很安静，师兄。”",
            "眼前弹出光幕：“系统提示：任务已完成。”",
        )
        engine.prepareChapter("bookB#1", sentences)
        val pieces = engine.parseGroup("bookB#1", sentences, 110, multiRoleEnabled = true, dualGender = true) { s, _ -> listOf(s) }

        val q1 = pieces.first { "郡主" in it.text }
        val q2 = pieces.first { "这里很安静" in it.text }
        val q3 = pieces.first { "系统提示" in it.text }
        assertEquals("男女同场宾语她+呼语郡主下，说话人洛青舟应稳判 MALE", DialogRole.MALE, q1.role)
        assertEquals("低于 margin 阈值的低分 span 不得捡漏称谓，应保守回退 NARRATION", DialogRole.NARRATION, q2.role)
        assertEquals("高旁白概率应降级为 NARRATION", DialogRole.NARRATION, q3.role)
    }

    @Test
    fun speakerV5EngineDistinguishesDuplicateShortQuotesByContext() {
        val tokenizer = loadRealTokenizer()
        val predictor = object : DialogWindowPredictor {
            override fun predictWindow(window: SpeakerV5WindowEncoder.EncodedWindow) =
                buildWindowOutput(window) { _, quote, prev ->
                    assertEquals("好，我知道了。", quote)
                    val span = if ("少女" in prev.substringAfterLast('\n')) "少女" else "少年"
                    QuoteMock(0.03f, span, 6.0f)
                }
        }
        val engine = SpeakerV5DialogScriptEngine(tokenizer = tokenizer, predictor = predictor)
        val sentences = listOf(
            "少年点头道：“好，我知道了。”",
            "少女微笑道：“好，我知道了。”",
        )
        engine.prepareChapter("bookC#0", sentences)
        val pieces = engine.parseGroup("bookC#0", sentences, 110, multiRoleEnabled = true, dualGender = true) { s, _ -> listOf(s) }
        val dialogRoles = pieces.filter { it.role != DialogRole.NARRATION }.map { it.role }
        assertEquals(listOf(DialogRole.MALE, DialogRole.FEMALE), dialogRoles)
    }

    @Test
    fun speakerV5EngineLazyInfersOnlyNeededWindowWithoutBlockingFirstGroup() {
        val tokenizer = loadRealTokenizer()
        val store = BookCharacterGenderStore()
        var calls = 0
        val predictor = object : DialogWindowPredictor {
            override fun predictWindow(window: SpeakerV5WindowEncoder.EncodedWindow): OnnxDialogClassifier.WindowOutput {
                calls++
                return buildWindowOutput(window) { _, _, prev ->
                    val span = if ("林清寒" in prev.substringAfterLast('\n')) "林清寒" else "洛青舟"
                    QuoteMock(0.02f, span, 7.0f)
                }
            }
        }
        val engine = SpeakerV5DialogScriptEngine(tokenizer = tokenizer, predictor = predictor, bookGenderStore = store)
        engine.warmupBook("bookLazy", listOf("bookLazy#0" to "少女林清寒轻笑。少年洛青舟皱眉。"))

        val rawChapter = buildString {
            appendLine("林清寒轻声道：“第一组开篇对白，马上要播。”")
            repeat(18) { idx ->
                appendLine("洛青舟道：“后半章第${idx + 2}条尚未播到的长对白内容，用来撑开多个动态五百一十二词元窗口。”")
            }
        }.trim()
        val allSentences = rawChapter.lines().filter { it.isNotBlank() }

        engine.prepareChapter("bookLazy#1", allSentences, rawChapterText = rawChapter)
        assertEquals("prepareChapter 不应同步阻塞推理", 0, calls)
        assertTrue(engine.totalWindowCount("bookLazy#1") >= 2)

        val group0 = engine.parseGroup(
            chapterKey = "bookLazy#1",
            cleanedSentences = listOf(allSentences.first()),
            maxSegChars = 110,
            multiRoleEnabled = true,
            dualGender = true,
        ) { s, _ -> listOf(s) }
        assertEquals(DialogRole.FEMALE, group0.last().role)
        assertEquals("第 0 组首包只应按需推理第 0 窗（1 次）", 1, calls)

        engine.parseGroup(
            chapterKey = "bookLazy#1",
            cleanedSentences = listOf(allSentences.first()),
            maxSegChars = 110,
            multiRoleEnabled = true,
            dualGender = true,
        ) { s, _ -> listOf(s) }
        assertEquals("重复解析首组应命中缓存", 1, calls)
    }

    @Test
    fun speakerV5EngineNeverMismatchesShortQuoteIntoUnrelatedLongQuote() {
        val tokenizer = loadRealTokenizer()
        val predictor = object : DialogWindowPredictor {
            override fun predictWindow(window: SpeakerV5WindowEncoder.EncodedWindow) =
                buildWindowOutput(window) { _, _, prev ->
                    val span = if ("少女" in prev.substringAfterLast('\n')) "少女" else "少年"
                    QuoteMock(0.02f, span, 7.0f)
                }
        }
        val engine = SpeakerV5DialogScriptEngine(tokenizer = tokenizer, predictor = predictor)
        val rawChapter = """
            少女微微一笑道：“好吧，这件事就这么定了，明天出发。”
            少年点头道：“好吧。”
            少年冷哼道：“好”
        """.trimIndent()
        val allSentences = rawChapter.lines()
        engine.prepareChapter("bookShort#0", allSentences, rawChapterText = rawChapter)

        val group1Pieces = engine.parseGroup(
            chapterKey = "bookShort#0",
            cleanedSentences = listOf("少年点头道：“好吧。”", "少年冷哼道：“好”"),
            maxSegChars = 110,
            multiRoleEnabled = true,
            dualGender = true,
        ) { s, _ -> listOf(s) }

        val maleExactShort = group1Pieces.first { it.text.trim() == "“好吧。”" }
        val maleOneChar = group1Pieces.first { "“好”" in it.text }
        assertEquals("短对白“好吧。”必须优先精确匹配男性槽位，绝不能被前面女性长对白子串截胡", DialogRole.MALE, maleExactShort.role)
        assertTrue("未入索引的单字完整短对白绝不能借位匹配女性长对白串号成 FEMALE", maleOneChar.role != DialogRole.FEMALE)
    }

    @Test
    fun speakerV5EngineLruChapterCacheSurvivesPrefetchOfNextChapter() {
        val tokenizer = loadRealTokenizer()
        val store = BookCharacterGenderStore()
        val seenTexts = mutableListOf<String>()
        val predictor = object : DialogWindowPredictor {
            override fun predictWindow(window: SpeakerV5WindowEncoder.EncodedWindow): OnnxDialogClassifier.WindowOutput {
                seenTexts.add(window.sourceText)
                return buildWindowOutput(window) { _, _, prev ->
                    val span = if ("林清寒" in prev) "林清寒" else "少年"
                    QuoteMock(0.02f, span, 7.0f)
                }
            }
        }
        val engine = SpeakerV5DialogScriptEngine(tokenizer = tokenizer, predictor = predictor, bookGenderStore = store)
        engine.warmupBook("bookLru", listOf("bookLru#0" to "少女林清寒笑道。"))

        val ch1Raw = "林清寒低声道：“第一章的第二组对白。”"
        val ch2Raw = "少年道：“第二章预取对白。”"
        engine.prepareChapter("bookLru#1", listOf(ch1Raw), rawChapterText = ch1Raw)
        engine.prepareChapter("bookLru#2", listOf(ch2Raw), rawChapterText = ch2Raw)

        val pieces = engine.parseGroup("bookLru#1", listOf("“第一章的第二组对白。”"), 110, multiRoleEnabled = true, dualGender = true) { s, _ -> listOf(s) }
        assertEquals("预取下一章后，第一章仍应保留原章上下文解析出女声", DialogRole.FEMALE, pieces.first().role)
        assertTrue(seenTexts.any { "林清寒" in it })
    }

    @Test
    fun ruleEngineMatchesExistingBehavior() {
        val pieces = RuleDialogScriptEngine.parseGroup(
            chapterKey = "ch-3",
            cleanedSentences = listOf("他冷哼一声：“休想逃走！”"),
            maxSegChars = 110,
            multiRoleEnabled = true,
            dualGender = true,
        ) { s, _ -> listOf(s) }
        assertTrue(pieces.any { it.role == DialogRole.MALE })
    }

    @Test
    fun bookGenderStoreManualOverrideAndIgnoreSurviveScansAndPersistence() {
        val store = BookCharacterGenderStore()
        store.ingestChapter("book-m", "book-m#0", "少年林青道：“老子才不怕！”少女王芳轻笑。")
        assertEquals(DialogRole.MALE, store.lookupRole("book-m", "林青"))
        assertEquals(DialogRole.FEMALE, store.lookupRole("book-m", "王芳"))

        assertTrue(store.setManualRole("book-m", "林青", DialogRole.FEMALE))
        assertTrue(store.removeCharacter("book-m", "王芳"))
        assertEquals(DialogRole.FEMALE, store.lookupRole("book-m", "林青"))
        assertNull(store.lookupRole("book-m", "王芳"))

        store.ingestChapter("book-m", "book-m#1", "公子林青冷哼，他转身离去。少女王芳又笑道：“哼。”")
        assertEquals(DialogRole.FEMALE, store.lookupRole("book-m", "林青"))
        assertNull(store.lookupRole("book-m", "王芳"))
        assertTrue(store.listCharacters("book-m").none { it.name == "王芳" })

        val tmp = File.createTempFile("char_gender_test_", ".json")
        try {
            store.markWarmedUp("book-m")
            store.saveToFile("book-m", tmp)

            val reloaded = BookCharacterGenderStore()
            assertTrue(reloaded.loadFromFile("book-m", tmp))
            assertEquals(DialogRole.FEMALE, reloaded.lookupRole("book-m", "林青"))
            assertNull(reloaded.lookupRole("book-m", "王芳"))
            val linEntry = reloaded.listCharacters("book-m").first { it.name == "林青" }
            assertTrue(linEntry.isManual)
            assertTrue(linEntry.hasAutoVotes)

            assertTrue(reloaded.clearManualRole("book-m", "林青"))
            assertEquals(DialogRole.MALE, reloaded.lookupRole("book-m", "林青"))
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun bookGenderStoreRejectsCommonNounDirtyWordsAndRejectsLegacyV2Tsv() {
        val store = BookCharacterGenderStore()
        val noisyChapter = """
            少女手中握着一把手电筒，微微发抖。
            路边站着一对老头老太太，正盯着车队看。
            少女身上满是灰尘，少女身子一颤。
            这声音像极了邻家小妹妹，门口还站着一个老太太。
            粉毛少女一甩手，冷哼一声。
            阿宝叔沉声道：“之前我们车队里一共有124人。”
            少女周岚微微一笑，她轻声道：“本姑娘自有安排。”
            孙茜茜笑道：“本小姐先走一步。”
            小华轻声道：“本姑娘来帮你。”
            褚澈沉声道：“老子才不信！”
        """.trimIndent()
        store.ingestChapter("book-clean", "book-clean#0", noisyChapter)

        val names = store.listCharacters("book-clean").map { it.name }.toSet()
        for (dirty in listOf("手中", "老头老", "身上", "身子", "邻家小", "一个老", "一甩手", "冷哼")) {
            assertFalse("脏词 $dirty 绝不能进入角色性别表，实际=$names", dirty in names)
        }
        assertEquals(DialogRole.FEMALE, store.lookupRole("book-clean", "周岚"))
        assertEquals(DialogRole.FEMALE, store.lookupRole("book-clean", "孙茜茜"))
        assertEquals(DialogRole.FEMALE, store.lookupRole("book-clean", "小华"))
        assertEquals(DialogRole.MALE, store.lookupRole("book-clean", "褚澈"))
        val abaoRes = store.resolveSpeakerWithTrace("book-clean", "阿宝叔")
        assertEquals(DialogRole.MALE, abaoRes.role)
        assertEquals("table", abaoRes.source)

        val legacyFile = File.createTempFile("char_gender_v2_", ".tsv")
        try {
            legacyFile.writeText(
                """
                #lreader_char_gender_v2
                #warmedUp=1
                #scanned=book-mig#0
                #override=林青	F
                #ignored=王芳
                手中	2	0	0
                """.trimIndent() + "\n",
                Charsets.UTF_8,
            )
            val rejected = BookCharacterGenderStore()
            assertFalse("旧 v2 TSV 格式已移除，应直接返回 false", rejected.loadFromFile("book-mig", legacyFile))
            assertNull(rejected.lookupRole("book-mig", "手中"))
            assertNull(rejected.lookupRole("book-mig", "林青"))
        } finally {
            legacyFile.delete()
        }
    }

    @Test
    fun speakerV5EngineMatchesQuoteSlotAfterBracketStripping() {
        val tokenizer = loadRealTokenizer()
        val store = BookCharacterGenderStore()
        var calls = 0
        val predictor = object : DialogWindowPredictor {
            override fun predictWindow(window: SpeakerV5WindowEncoder.EncodedWindow): OnnxDialogClassifier.WindowOutput {
                calls++
                return buildWindowOutput(window) { _, _, _ -> QuoteMock(0.02f, "阿宝叔", 6.5f) }
            }
        }
        val engine = SpeakerV5DialogScriptEngine(tokenizer = tokenizer, predictor = predictor, bookGenderStore = store)
        val rawChapter = "阿宝叔看着众人道：“车队里（压低声音）现在只剩下四十四人。”"
        engine.prepareChapter("bookBr#1", listOf(rawChapter), rawChapterText = rawChapter)

        val cleaned = listOf("阿宝叔看着众人道：“车队里现在只剩下四十四人。”")
        val pieces = engine.parseGroup("bookBr#1", cleaned, 110, multiRoleEnabled = true, dualGender = true) { s, _ -> listOf(s) }
        assertEquals("跳过括号后仍应命中整章 v5.4 槽位", 1, calls)
        assertEquals(DialogRole.MALE, pieces.last().role)
    }

    @Test
    fun speakerAnchoredV4CapturesPreAndPostQuoteExcludesObjectsAndGatesOnnxRecording() {
        val tokenizer = loadRealTokenizer()
        val store = BookCharacterGenderStore()
        val chapterText = """
            陈野对阿宝叔说道：“之前我们车队里一共有124人。”
            “阿澈！”
            阿宝叔的声音在耳边响起。
            “亏的他上次还说是你的粉丝。”
            周晓晓一边开着车一边抱怨道。
            周晓晓微微一笑，她轻轻点头。
            周晓晓叹了口气，她望向窗外。
            高声在山谷回荡，她转身离去。
            许久，她才缓缓开口。
            陈野说道：“走吧，别掉队。”
        """.trimIndent()
        store.ingestChapter("book-v4", "book-v4#0", chapterText)

        val listed = store.listCharacters("book-v4").associateBy { it.name }
        assertTrue("前置说话人 陈野 应进入角色表", "陈野" in listed)
        assertEquals(2, listed["陈野"]?.speakerCount)
        assertTrue("后置说话人 阿宝叔 应进入角色表", "阿宝叔" in listed)
        assertEquals(1, listed["阿宝叔"]?.speakerCount)
        assertEquals(DialogRole.MALE, listed["阿宝叔"]?.role)
        assertTrue("后置说话人 周晓晓 应进入角色表", "周晓晓" in listed)
        assertEquals(DialogRole.FEMALE, listed["周晓晓"]?.role)
        assertFalse("高声 绝不能进入角色表", "高声" in listed)
        assertFalse("许久 绝不能进入角色表", "许久" in listed)

        val predictor = object : DialogWindowPredictor {
            override fun predictWindow(window: SpeakerV5WindowEncoder.EncodedWindow) =
                buildWindowOutput(window) { _, quote, _ ->
                    when {
                        "长寿村" in quote -> QuoteMock(0.13f, "长寿村", -8.0f)
                        "咳咳" in quote -> QuoteMock(0.55f, "李明", 4.2f)
                        else -> QuoteMock(0.04f, "孙茜茜", 6.8f)
                    }
                }
        }
        val engine = SpeakerV5DialogScriptEngine(tokenizer = tokenizer, predictor = predictor, bookGenderStore = store)
        val qSents = listOf(
            "长寿村的雾很大。“长寿村里到底发生了什么？”",
            "李明清了清嗓子。“咳咳，等等我。”",
            "孙茜茜说道：“第一句高置信对白。”",
            "孙茜茜笑道：“第二句高置信对白。”",
        )
        engine.prepareChapter("book-v4#1", qSents)
        engine.parseGroup("book-v4#1", qSents, 110, multiRoleEnabled = true, dualGender = true) { s, _ -> listOf(s) }

        val afterNames = store.listCharacters("book-v4").map { it.name }.toSet()
        assertFalse("低分地名 长寿村 绝不能被收录进角色表", "长寿村" in afterNames)
        assertFalse("旁白路径(narr>=0.30)的 李明 绝不能被收录进角色表", "李明" in afterNames)
        assertTrue("高置信度对话 2 次以上的 孙茜茜 应被收录进角色表", "孙茜茜" in afterNames)
        val sun = store.listCharacters("book-v4").first { it.name == "孙茜茜" }
        assertEquals(0, sun.strongFemale + sun.weakFemale + sun.strongMale)
    }

    @Test
    fun bookRuleEngineAppliesBookTableAndManualOverridesWithoutOnnx() {
        val store = BookCharacterGenderStore()
        val ruleEngine = BookRuleDialogScriptEngine(store)
        ruleEngine.warmupBook("book-r", listOf("book-r#0" to "少女林清寒缓步走来，她轻轻点头。少年洛青舟皱眉。"))
        store.setManualRole("book-r", "洛青舟", DialogRole.FEMALE)

        val sents = listOf(
            "林清寒道：“今日便到此为止吧。”",
            "洛青舟轻声道：“我也正有此意。”",
        )
        ruleEngine.prepareChapter("book-r#5", sents, "")
        val pieces = ruleEngine.parseGroup(
            chapterKey = "book-r#5",
            cleanedSentences = sents,
            maxSegChars = 110,
            multiRoleEnabled = true,
            dualGender = true,
        ) { s, _ -> listOf(s) }
        val dialogRoles = pieces.filter { it.role != DialogRole.NARRATION }.map { it.role }
        assertEquals(listOf(DialogRole.FEMALE, DialogRole.FEMALE), dialogRoles)

        store.setManualRole("book-r", "洛青舟", DialogRole.MALE)
        val updated = ruleEngine.parseGroup(
            chapterKey = "book-r#5",
            cleanedSentences = sents,
            maxSegChars = 110,
            multiRoleEnabled = true,
            dualGender = true,
        ) { s, _ -> listOf(s) }
        val updatedRoles = updated.filter { it.role != DialogRole.NARRATION }.map { it.role }
        assertEquals(listOf(DialogRole.FEMALE, DialogRole.MALE), updatedRoles)
    }

    @Test
    fun speakerV5EngineInvalidatesCachedDecisionsWithoutRedundantOnnxReinference() {
        val tokenizer = loadRealTokenizer()
        val store = BookCharacterGenderStore()
        store.ingestChapter("bookInv", "bookInv#0", "少年林青冷笑一声。")
        var calls = 0
        val predictor = object : DialogWindowPredictor {
            override fun predictWindow(window: SpeakerV5WindowEncoder.EncodedWindow): OnnxDialogClassifier.WindowOutput {
                calls++
                return buildWindowOutput(window) { _, _, _ -> QuoteMock(0.02f, "林青", 7.0f) }
            }
        }
        val engine = SpeakerV5DialogScriptEngine(tokenizer = tokenizer, predictor = predictor, bookGenderStore = store)
        val sents = listOf("林青道：“今天风很大。”")
        engine.prepareChapter("bookInv#1", sents)
        val before = engine.parseGroup("bookInv#1", sents, 110, multiRoleEnabled = true, dualGender = true) { s, _ -> listOf(s) }
        assertEquals(DialogRole.MALE, before.last().role)
        assertEquals(1, calls)

        // 用户手动更正并刷新内存缓存后，直接复用原始 WindowOutput 重解出 FEMALE，零额外 ONNX 推理
        store.setManualRole("bookInv", "林青", DialogRole.FEMALE)
        engine.invalidateBookCache("bookInv")
        val after = engine.parseGroup("bookInv#1", sents, 110, multiRoleEnabled = true, dualGender = true) { s, _ -> listOf(s) }
        assertEquals(DialogRole.FEMALE, after.last().role)
        assertEquals("修改角色性别后应复用已缓存 WindowOutput，绝不重跑 ONNX", 1, calls)
    }

    @Test
    fun jumpPlaybackPackingPreservesFemaleRoleAcrossSplitLeadAndTailBatches() {
        val tokenizer = loadRealTokenizer()
        val store = BookCharacterGenderStore()
        store.setManualRole("bookJump", "林清寒", DialogRole.FEMALE)
        val predictor = object : DialogWindowPredictor {
            override fun predictWindow(window: SpeakerV5WindowEncoder.EncodedWindow) =
                buildWindowOutput(window) { _, _, prev ->
                    val span = if ("林清寒" in prev) "林清寒" else "少年"
                    QuoteMock(0.01f, span, 8.0f)
                }
        }
        val engine = SpeakerV5DialogScriptEngine(tokenizer = tokenizer, predictor = predictor, bookGenderStore = store)
        val rawChapter = """
            前文铺垫一段旁白，说明此时正在山门之前。
            林清寒轻声道：“这件事其实我早就知道了，只是之前一直没有机会告诉你，今天既然说到这里，不如把所有误会一次说清楚吧。”
            山风吹过树梢，落叶纷飞。
        """.trimIndent()
        val allSentences = rawChapter.lines().map { it.trim() }.filter { it.isNotEmpty() }

        engine.prepareChapter("bookJump#2", allSentences, rawChapterText = rawChapter)
        val jumpSentences = allSentences.subList(1, allSentences.size)
        val parsedPieces = engine.parseGroup(
            chapterKey = "bookJump#2",
            cleanedSentences = jumpSentences,
            maxSegChars = 110,
            multiRoleEnabled = true,
            dualGender = true,
        ) { s, _ -> listOf(s) }
        val batches = GenerationScheduler.packJumpPieceBatches(parsedPieces)

        assertTrue("长句跳转应切出极速首包与至少一个尾包", batches.size >= 2)
        val leadChars = batches.first().sumOf { it.text.length }
        assertTrue("首包 L 应保持轻量化 (<=28字)，实际=$leadChars", leadChars <= 28)
        val allPacked = batches.flatten()
        val quoteChunks = allPacked.filter { it.sentenceIndex == 0 && "林清寒" !in it.text }
        assertTrue("对白应跨首包与尾包拆成多段", quoteChunks.size >= 2)
        assertTrue("被切分到首包和尾包的每一段对白都必须保持 FEMALE 角色", quoteChunks.all { it.role == DialogRole.FEMALE })
        assertEquals(
            "打包前后文本必须完全无损",
            parsedPieces.joinToString("") { it.text },
            allPacked.joinToString("") { it.text },
        )
    }
}
