package com.github.maplesukid.lreader.hearbook

import com.github.maplesukid.lreader.hearbook.audio.BookCharacterGenderStore
import com.github.maplesukid.lreader.hearbook.audio.BookRuleDialogScriptEngine
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.DialogRole
import com.github.maplesukid.lreader.hearbook.audio.DialogSpeakerPredictor
import com.github.maplesukid.lreader.hearbook.audio.GenerationScheduler
import com.github.maplesukid.lreader.hearbook.audio.OnnxDialogScriptEngine
import com.github.maplesukid.lreader.hearbook.audio.RuleDialogScriptEngine
import com.github.maplesukid.lreader.hearbook.audio.WordPieceTokenizer
import com.github.maplesukid.tts.local.OnnxDialogClassifier
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DialogScriptEngineTest {

    @Test
    fun wordPieceTokenizerEncodesStage1FormatWithQuoteTruncationAndSegmentTypes() {
        val vocab = mapOf(
            "[unused1]" to 1,
            "[unused2]" to 2,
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
        val encoded = tok.encode(prevCtx = "她笑", quote = "你好okay", nextCtx = "笑")
        // [CLS] 她 笑 [unused1] 你 好 ok ##ay [unused2] 笑 [SEP]
        assertEquals(
            listOf(101L, 200L, 201L, 1L, 202L, 203L, 204L, 205L, 2L, 201L, 102L),
            encoded.inputIds.toList(),
        )
        assertEquals(encoded.inputIds.size, encoded.attentionMask.size)
        assertEquals(encoded.inputIds.size, encoded.tokenTypeIds.size)
        // 仅 [unused1] quote [unused2]（索引 3..8）的 token_type_ids 为 1，叙述区全为 0
        assertEquals(
            listOf(0L, 0L, 0L, 1L, 1L, 1L, 1L, 1L, 1L, 0L, 0L),
            encoded.tokenTypeIds.toList(),
        )
        // span_mask：[CLS](0)、prev(1..2)、next 换行前(9) 为 1；引号区(3..8) 与 [SEP](10) 为 0
        assertEquals(
            listOf(1L, 1L, 1L, 0L, 0L, 0L, 0L, 0L, 0L, 1L, 0L),
            encoded.spanMask.toList(),
        )
        // 验证长对白头尾截断（前 32 + 后 16）与直角引号归一化
        val longQuote = "甲".repeat(40) + "乙".repeat(20)
        assertEquals("甲".repeat(32) + "乙".repeat(16), WordPieceTokenizer.truncateQuote(longQuote))
        assertEquals("“你好”", WordPieceTokenizer.normalizeQuotes("「你好」"))
    }

    @Test
    fun wordPieceTokenizerSanitizesControlCharsAndNonBmp() {
        val cleaned = WordPieceTokenizer.sanitize("你好\r\n\u0000世界\uD83D\uDE00\t！")
        assertEquals("你好\n世界\t！", cleaned)
    }

    @Test
    fun wordPieceTokenizerMasksPreviousQuotesQuoteBodyAndNextParagraphAfterNewline() {
        val vocab = mapOf(
            "[unused1]" to 1,
            "[unused2]" to 2,
            "[UNK]" to 100,
            "[CLS]" to 101,
            "[SEP]" to 102,
            "长" to 201,
            "公" to 202,
            "主" to 203,
            "”" to 204,
            "洛" to 205,
            "道" to 206,
            "“" to 207,
            "好" to 208,
            "笑" to 209,
            "舒" to 210,
            "月" to 211,
        )
        val tok = WordPieceTokenizer(vocab)
        val encoded = tok.encode(
            prevCtx = "长公主”洛道“",
            quote = "好",
            nextCtx = "”笑\n舒月",
        )
        // [CLS]=valid, "长公主”" 为残余历史引号内部=masked, "洛道"=valid, "“"=masked,
        // [unused1] 好 [unused2]=masked, "”"=masked, "笑"=valid, "\n"后"舒月"=masked, [SEP]=masked
        assertTrue(encoded.validSpanMask[0])
        val idxLo = encoded.inputIds.indexOf(205L)
        val idxGong = encoded.inputIds.indexOf(202L)
        val idxXiao = encoded.inputIds.indexOf(209L)
        val idxShu = encoded.inputIds.indexOf(210L)
        assertTrue("合法叙述主语应允许选中", encoded.validSpanMask[idxLo])
        assertFalse("历史引号内人物必须被屏蔽", encoded.validSpanMask[idxGong])
        assertTrue("同段后置叙述应允许选中", encoded.validSpanMask[idxXiao])
        assertFalse("nextCtx 首个换行后的下段人物必须物理屏蔽", encoded.validSpanMask[idxShu])
        assertEquals("送入 ONNX 的 span_mask 在 next 换行前应为 1", 1L, encoded.spanMask[idxXiao])
        assertEquals("送入 ONNX 的 span_mask 在 next 换行后必须为 0", 0L, encoded.spanMask[idxShu])
    }

    @Test
    fun decodeBestSpanBlocksNextParagraphAndColorSuffix() {
        val vocab = mapOf(
            "[unused1]" to 1,
            "[unused2]" to 2,
            "[UNK]" to 100,
            "[CLS]" to 101,
            "[SEP]" to 102,
            "月" to 201,
            "白" to 202,
            "色" to 203,
            "时" to 204,
            "雨" to 205,
            "道" to 206,
            "“" to 207,
            "嗯" to 208,
            "”" to 209,
            "舒" to 210,
        )
        val tok = WordPieceTokenizer(vocab)
        val encoded = tok.encode(
            prevCtx = "月白色时雨道“",
            quote = "嗯",
            nextCtx = "”\n舒月",
        )
        val n = encoded.inputIds.size
        val startLogits = FloatArray(n) { -5f }
        val endLogits = FloatArray(n) { -5f }
        // CLS logit = 0
        startLogits[0] = 0f
        endLogits[0] = 0f
        // 给 nextCtx 换行后的“舒月”打超高分，应被物理屏蔽
        val idxShu = encoded.inputIds.indexOf(210L)
        val idxYue2 = encoded.inputIds.lastIndexOf(201L)
        startLogits[idxShu] = 20f
        endLogits[idxYue2] = 20f
        // 给“月白”（紧跟“色”）打更高合并分 16f（单字分仅 3f），应被颜色后缀保护跳过
        val idxYue1 = encoded.inputIds.indexOf(201L)
        val idxBai = encoded.inputIds.indexOf(202L)
        startLogits[idxYue1] = 8f
        endLogits[idxBai] = 8f
        // 给真实主语“时雨”打 10f
        val idxShi = encoded.inputIds.indexOf(204L)
        val idxYu = encoded.inputIds.indexOf(205L)
        startLogits[idxShi] = 5f
        endLogits[idxYu] = 5f

        val pred = OnnxDialogScriptEngine.decodeBestSpan(
            encoded = encoded,
            output = OnnxDialogClassifier.SpanOutput(
                narrationProb = 0.05f,
                startLogits = startLogits,
                endLogits = endLogits,
            ),
        )
        assertEquals("时雨", pred.speakerSpan)
        assertEquals(10.0f, pred.spanMargin, 1e-4f)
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
        assertEquals(
            "截短 span 青舟在无前字时不得子串误命中苏青舟，应安全回退 MALE",
            DialogRole.MALE,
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
    fun onnxEngineResolvesFemaleViaBookTableAndCachesByChapter() {
        val store = BookCharacterGenderStore()
        var calls = 0
        val predictor = object : DialogSpeakerPredictor {
            override fun predict(prevCtx: String, quote: String, nextCtx: String): DialogSpeakerPredictor.Prediction {
                calls++
                return DialogSpeakerPredictor.Prediction(
                    narrationProb = 0.02f,
                    speakerSpan = "林清寒",
                    spanMargin = 6.5f,
                    spanContextText = prevCtx,
                    spanCharStart = prevCtx.indexOf("林清寒").coerceAtLeast(0),
                )
            }
        }
        val engine = OnnxDialogScriptEngine(predictor = predictor, bookGenderStore = store)
        engine.warmupBook("bookA", listOf("bookA#0" to "少女林清寒微微一笑，她轻轻点头。"))
        val sentences = listOf("林清寒微微一笑：“今日便到此为止吧。”")
        engine.prepareChapter("bookA#1", sentences)

        val first = engine.parseGroup("bookA#1", sentences, 110, multiRoleEnabled = true, dualGender = true) { s, _ -> listOf(s) }
        val second = engine.parseGroup("bookA#1", sentences, 110, multiRoleEnabled = true, dualGender = true) { s, _ -> listOf(s) }

        assertEquals(DialogRole.FEMALE, first.last().role)
        assertEquals(DialogRole.FEMALE, second.last().role)
        assertEquals("同章同句应命中缓存，不重复推理", 1, calls)
    }

    @Test
    fun onnxEngineHandlesMixedGenderObjectTrapLowMarginAndNarration() {
        val store = BookCharacterGenderStore()
        store.ingestChapter("bookB", "bookB#0", "少年洛青舟道：“老子不去。”")
        val predictor = object : DialogSpeakerPredictor {
            override fun predict(prevCtx: String, quote: String, nextCtx: String): DialogSpeakerPredictor.Prediction = when {
                "系统提示" in quote -> DialogSpeakerPredictor.Prediction(
                    narrationProb = 0.88f,
                    speakerSpan = "少女",
                    spanMargin = 5.0f,
                )
                "郡主" in quote -> DialogSpeakerPredictor.Prediction(
                    narrationProb = 0.05f,
                    speakerSpan = "洛青舟",
                    spanMargin = 7.2f,
                    spanContextText = prevCtx,
                    spanCharStart = prevCtx.indexOf("洛青舟").coerceAtLeast(0),
                )
                else -> DialogSpeakerPredictor.Prediction(
                    narrationProb = 0.08f,
                    speakerSpan = "少女",
                    spanMargin = -8.5f, // 低于默认阈值 -4.0，必须安全回退 MALE
                )
            }
        }
        val engine = OnnxDialogScriptEngine(
            predictor = predictor,
            bookGenderStore = store,
            marginThreshold = -4.0f,
            narrationThreshold = 0.50f,
        )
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
        assertEquals("低于 margin 阈值必须保守回退 MALE，防止误切女声", DialogRole.MALE, q2.role)
        assertEquals("高旁白概率应降级为 NARRATION", DialogRole.NARRATION, q3.role)
    }

    @Test
    fun onnxEngineDistinguishesDuplicateShortQuotesByContext() {
        var calls = 0
        val predictor = object : DialogSpeakerPredictor {
            override fun predict(prevCtx: String, quote: String, nextCtx: String): DialogSpeakerPredictor.Prediction {
                calls++
                assertEquals("好，我知道了。", quote)
                assertTrue("prevCtx 应包含紧邻开引号", prevCtx.endsWith("“"))
                assertTrue("nextCtx 应包含紧邻闭引号", nextCtx.startsWith("”"))
                val span = if ("少女" in prevCtx) "少女" else "少年"
                return DialogSpeakerPredictor.Prediction(
                    narrationProb = 0.03f,
                    speakerSpan = span,
                    spanMargin = 6.0f,
                )
            }
        }
        val engine = OnnxDialogScriptEngine(predictor = predictor)
        val sentences = listOf(
            "少年点头道：“好，我知道了。”",
            "少女微笑道：“好，我知道了。”",
        )
        engine.prepareChapter("bookC#0", sentences)
        val pieces = engine.parseGroup("bookC#0", sentences, 110, multiRoleEnabled = true, dualGender = true) { s, _ -> listOf(s) }
        val dialogRoles = pieces.filter { it.role != DialogRole.NARRATION }.map { it.role }
        assertEquals(listOf(DialogRole.MALE, DialogRole.FEMALE), dialogRoles)
        assertEquals("两条不同上下文的相同对白应分别推理", 2, calls)
    }

    @Test
    fun onnxEngineLazyInfersOnlyCurrentGroupWithoutBlockingFirstGroup() {
        val store = BookCharacterGenderStore()
        var calls = 0
        val predictor = object : DialogSpeakerPredictor {
            override fun predict(prevCtx: String, quote: String, nextCtx: String): DialogSpeakerPredictor.Prediction {
                calls++
                val span = if ("林清寒" in prevCtx) "林清寒" else "洛青舟"
                return DialogSpeakerPredictor.Prediction(
                    narrationProb = 0.02f,
                    speakerSpan = span,
                    spanMargin = 7.0f,
                )
            }
        }
        val engine = OnnxDialogScriptEngine(predictor = predictor, bookGenderStore = store)
        engine.warmupBook("bookLazy", listOf("bookLazy#0" to "少女林清寒轻笑。少年洛青舟皱眉。"))

        val rawChapter = buildString {
            appendLine("林清寒轻声道：“第一组开篇对白，马上要播。”")
            repeat(10) { idx ->
                appendLine("洛青舟道：“后半章第${idx + 2}条尚未播到的长对白。”")
            }
        }
        val allSentences = rawChapter.lines().filter { it.isNotBlank() }

        // 整章准备只建索引，绝不同步推理整章 11 条引号阻塞首包
        engine.prepareChapter("bookLazy#1", allSentences, rawChapterText = rawChapter)
        assertEquals("prepareChapter 不应同步阻塞推理整章引号", 0, calls)

        // 首包只包含第 1 句，应仅推理 1 次
        val group0 = engine.parseGroup(
            chapterKey = "bookLazy#1",
            cleanedSentences = listOf(allSentences.first()),
            maxSegChars = 110,
            multiRoleEnabled = true,
            dualGender = true,
        ) { s, _ -> listOf(s) }
        assertEquals(DialogRole.FEMALE, group0.last().role)
        assertEquals("第 0 组首包只应按需推理当前组命中的 1 条引号", 1, calls)

        // 再次解析同一组直接命中槽位缓存，不重复推理
        engine.parseGroup(
            chapterKey = "bookLazy#1",
            cleanedSentences = listOf(allSentences.first()),
            maxSegChars = 110,
            multiRoleEnabled = true,
            dualGender = true,
        ) { s, _ -> listOf(s) }
        assertEquals(1, calls)
    }

    @Test
    fun onnxEngineNeverMismatchesShortQuoteIntoUnrelatedLongQuote() {
        val store = BookCharacterGenderStore()
        val predictor = object : DialogSpeakerPredictor {
            override fun predict(prevCtx: String, quote: String, nextCtx: String): DialogSpeakerPredictor.Prediction {
                // 只看紧邻该引号所在当前行的说话人线索，避免把上一行少女语境带进第二句
                val localPrev = prevCtx.substringAfterLast('\n')
                val span = if ("少女" in localPrev) "少女" else "少年"
                return DialogSpeakerPredictor.Prediction(
                    narrationProb = 0.02f,
                    speakerSpan = span,
                    spanMargin = 7.0f,
                )
            }
        }
        val engine = OnnxDialogScriptEngine(predictor = predictor, bookGenderStore = store)
        val rawChapter = """
            少女微微一笑道：“好吧，这件事就这么定了，明天出发。”
            少年点头道：“好吧。”
            少年冷哼道：“好”
        """.trimIndent()
        val allSentences = listOf(
            "少女微微一笑道：“好吧，这件事就这么定了，明天出发。”",
            "少年点头道：“好吧。”",
            "少年冷哼道：“好”",
        )
        engine.prepareChapter("bookShort#0", allSentences, rawChapterText = rawChapter)

        // 模拟直接解析后半组（cursor=0 时先遇到短对白“好吧。”和单字“好”）：
        // 旧子串逻辑会把“好吧”和“好”错误命中第 0 条女性长对白“好吧这件事就这么定了明天出发”而串号成 FEMALE！
        val group1Pieces = engine.parseGroup(
            chapterKey = "bookShort#0",
            cleanedSentences = listOf("少年点头道：“好吧。”", "少年冷哼道：“好”"),
            maxSegChars = 110,
            multiRoleEnabled = true,
            dualGender = true,
        ) { s, _ -> listOf(s) }

        val maleExactShort = group1Pieces.first { it.text.trim() == "“好吧。”" }
        // 无标点单字引号按规则解析器口径归入整句旁白，不含独立“好”dialog piece；
        // 仍须确认这句旁白没有被错误串成女声。
        val maleOneChar = group1Pieces.first { "“好”" in it.text }
        assertEquals("短对白“好吧。”必须优先精确匹配男性槽位，绝不能被前面女性长对白子串截胡", DialogRole.MALE, maleExactShort.role)
        assertTrue("未入索引的单字完整短对白绝不能借位匹配女性长对白串号成 FEMALE", maleOneChar.role != DialogRole.FEMALE)
    }

    @Test
    fun onnxEngineLruChapterCacheSurvivesPrefetchOfNextChapter() {
        val store = BookCharacterGenderStore()
        val seenPrev = mutableListOf<String>()
        val predictor = object : DialogSpeakerPredictor {
            override fun predict(prevCtx: String, quote: String, nextCtx: String): DialogSpeakerPredictor.Prediction {
                seenPrev.add(prevCtx)
                return DialogSpeakerPredictor.Prediction(
                    narrationProb = 0.02f,
                    speakerSpan = if ("林清寒" in prevCtx) "林清寒" else "少年",
                    spanMargin = 7.0f,
                )
            }
        }
        val engine = OnnxDialogScriptEngine(predictor = predictor, bookGenderStore = store)
        engine.warmupBook("bookLru", listOf("bookLru#0" to "少女林清寒笑道。"))

        val ch1Raw = "林清寒低声道：“第一章的第二组对白。”"
        val ch2Raw = "少年道：“第二章预取对白。”"
        engine.prepareChapter("bookLru#1", listOf(ch1Raw), rawChapterText = ch1Raw)
        // 模拟后台预取第二章：不应冲掉第一章缓存
        engine.prepareChapter("bookLru#2", listOf(ch2Raw), rawChapterText = ch2Raw)

        val pieces = engine.parseGroup("bookLru#1", listOf("“第一章的第二组对白。”"), 110, multiRoleEnabled = true, dualGender = true) { s, _ -> listOf(s) }
        assertEquals("预取下一章后，第一章仍应保留原章上下文解析出女声", DialogRole.FEMALE, pieces.first().role)
        assertTrue(seenPrev.any { "林清寒" in it })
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

        // 手动把林青改为女声，删除屏蔽“王芳”
        assertTrue(store.setManualRole("book-m", "林青", DialogRole.FEMALE))
        assertTrue(store.removeCharacter("book-m", "王芳"))
        assertEquals(DialogRole.FEMALE, store.lookupRole("book-m", "林青"))
        assertNull(store.lookupRole("book-m", "王芳"))

        // 后续扫章再出现更多男票和已删除词，均不得覆盖手动更正或复活已删除词
        store.ingestChapter("book-m", "book-m#1", "公子林青冷哼，他转身离去。少女王芳又笑道：“哼。”")
        assertEquals(DialogRole.FEMALE, store.lookupRole("book-m", "林青"))
        assertNull(store.lookupRole("book-m", "王芳"))
        assertTrue(store.listCharacters("book-m").none { it.name == "王芳" })

        // 落盘并重新加载到全新 Store 实例，验证手动更正与屏蔽项完整保留
        val tmp = File.createTempFile("char_gender_test_", ".tsv")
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

            // 撤销手动更正后恢复自动识别（MALE）
            assertTrue(reloaded.clearManualRole("book-m", "林青"))
            assertEquals(DialogRole.MALE, reloaded.lookupRole("book-m", "林青"))
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun bookGenderStoreRejectsCommonNounDirtyWordsAndMigratesV2Cache() {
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
        // 阿宝叔含男性亲属称谓后缀“叔”，无论是否在表中都必须稳判 MALE
        val abaoRes = store.resolveSpeakerWithTrace("book-clean", "阿宝叔")
        assertEquals(DialogRole.MALE, abaoRes.role)
        assertEquals("title", abaoRes.source)

        // 验证旧 v2 缓存自动迁移到 v3：丢弃被脏词污染的自动票数并要求重新预热，但完整保留手动更正与屏蔽项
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
                老头老	2	0	0
                身上	2	0	0
                """.trimIndent() + "\n",
                Charsets.UTF_8,
            )
            val migrated = BookCharacterGenderStore()
            assertFalse("旧 v2 缓存应触发重新扫章（返回 false）", migrated.loadFromFile("book-mig", legacyFile))
            assertNull("旧 v2 脏词自动票数必须被丢弃", migrated.lookupRole("book-mig", "手中"))
            assertNull("旧 v2 脏词自动票数必须被丢弃", migrated.lookupRole("book-mig", "老头老"))
            assertEquals("旧 v2 里的手动更正必须完整保留", DialogRole.FEMALE, migrated.lookupRole("book-mig", "林青"))
            // 已屏蔽项在后续扫章中仍不得复活
            migrated.ingestChapter("book-mig", "book-mig#1", "少女王芳轻笑。")
            assertNull("旧 v2 里的屏蔽项必须完整保留", migrated.lookupRole("book-mig", "王芳"))
        } finally {
            legacyFile.delete()
        }
    }

    @Test
    fun onnxEngineMatchesQuoteSlotAfterBracketStripping() {
        val store = BookCharacterGenderStore()
        var calls = 0
        val predictor = object : DialogSpeakerPredictor {
            override fun predict(prevCtx: String, quote: String, nextCtx: String): DialogSpeakerPredictor.Prediction {
                calls++
                return DialogSpeakerPredictor.Prediction(
                    narrationProb = 0.02f,
                    speakerSpan = "阿宝叔",
                    spanMargin = 3.5f,
                )
            }
        }
        val engine = OnnxDialogScriptEngine(predictor = predictor, bookGenderStore = store)
        val rawChapter = "阿宝叔看着众人道：“车队里（压低声音）现在只剩下四十四人。”"
        engine.prepareChapter("bookBr#1", listOf(rawChapter), rawChapterText = rawChapter)

        // 模拟 skipBrackets=true 清洗掉括号内容后送入 parseGroup：仍必须命中 ONNX 槽位而非槽位未命中回退规则
        val cleaned = listOf("阿宝叔看着众人道：“车队里现在只剩下四十四人。”")
        val pieces = engine.parseGroup("bookBr#1", cleaned, 110, multiRoleEnabled = true, dualGender = true) { s, _ -> listOf(s) }
        assertEquals("跳过括号后仍应命中整章 ONNX 槽位", 1, calls)
        assertEquals(DialogRole.MALE, pieces.last().role)
    }

    @Test
    fun speakerAnchoredV4CapturesPreAndPostQuoteExcludesObjectsAndGatesOnnxRecording() {
        val store = BookCharacterGenderStore()
        val chapterText = """
            陈野对阿宝叔说道：“之前我们车队里一共有124人。”
            “阿澈！”
            阿宝叔的声音在耳边响起。
            “亏的他上次还说是你的粉丝。”
            周晓晓一边开着车一边抱怨道。
            周晓晓微微一笑，她轻轻点头。
            高声在山谷回荡，她转身离去。
            许久，她才缓缓开口。
            陈野说道：“走吧，别掉队。”
        """.trimIndent()
        store.ingestChapter("book-v4", "book-v4#0", chapterText)

        val listed = store.listCharacters("book-v4").associateBy { it.name }
        // 前置归属 + 排除宾语：陈野在“陈野对阿宝叔说道”被计为说话人（共 2 次），阿宝叔通过后置“阿宝叔的声音”被计为说话人（1 次 + title=MALE）
        assertTrue("前置说话人 陈野 应进入角色表", "陈野" in listed)
        assertEquals(2, listed["陈野"]?.speakerCount)
        assertTrue("后置说话人 阿宝叔 应进入角色表", "阿宝叔" in listed)
        assertEquals(1, listed["阿宝叔"]?.speakerCount)
        assertEquals(DialogRole.MALE, listed["阿宝叔"]?.role)
        // 后置抱怨道归属：周晓晓 应进入角色表并结合她票判女
        assertTrue("后置说话人 周晓晓 应进入角色表", "周晓晓" in listed)
        assertEquals(DialogRole.FEMALE, listed["周晓晓"]?.role)
        // 仅在叙述句出现、从未开口的非说话人/常用词绝不进入角色页
        assertFalse("高声 绝不能进入角色表", "高声" in listed)
        assertFalse("许久 绝不能进入角色表", "许久" in listed)

        // 验证 ONNX 实时收录门槛：低分地名（长寿村 m=-13.32）与旁白路径（narr=0.55）绝不注入表，高置信真说话人仅增 speakerCount 不注性别票
        val predictor = object : DialogSpeakerPredictor {
            override fun predict(prevCtx: String, quote: String, nextCtx: String): DialogSpeakerPredictor.Prediction = when {
                "长寿村" in quote -> DialogSpeakerPredictor.Prediction(
                    narrationProb = 0.13f,
                    speakerSpan = "长寿村",
                    spanMargin = -13.32f,
                )
                "咳咳" in quote -> DialogSpeakerPredictor.Prediction(
                    narrationProb = 0.55f,
                    speakerSpan = "李明",
                    spanMargin = 4.2f,
                )
                else -> DialogSpeakerPredictor.Prediction(
                    narrationProb = 0.04f,
                    speakerSpan = "孙茜茜",
                    spanMargin = 6.8f,
                )
            }
        }
        val engine = OnnxDialogScriptEngine(predictor = predictor, bookGenderStore = store)
        val qSents = listOf(
            "“长寿村里到底发生了什么？”",
            "“咳咳，等等我。”",
            "“第一句高置信对白。”",
            "“第二句高置信对白。”",
        )
        engine.prepareChapter("book-v4#1", qSents)
        engine.parseGroup("book-v4#1", qSents, 110, multiRoleEnabled = true, dualGender = true) { s, _ -> listOf(s) }

        val afterNames = store.listCharacters("book-v4").map { it.name }.toSet()
        assertFalse("低分地名 长寿村 绝不能被 ONNX 收录进角色表", "长寿村" in afterNames)
        assertFalse("旁白路径(narr>=0.50)的 李明 绝不能被收录进角色表", "李明" in afterNames)
        assertTrue("高置信度对话 2 次以上的 孙茜茜 应被收录进角色表", "孙茜茜" in afterNames)
        // ONNX 收录绝不注入虚假性别票：孙茜茜未出现性别线索时票数保持 0/0
        val sun = store.listCharacters("book-v4").first { it.name == "孙茜茜" }
        assertEquals(0, sun.strongFemale + sun.weakFemale + sun.strongMale)
    }

    @Test
    fun bookRuleEngineAppliesBookTableAndManualOverridesWithoutOnnx() {
        val store = BookCharacterGenderStore()
        val ruleEngine = BookRuleDialogScriptEngine(store)
        ruleEngine.warmupBook("book-r", listOf("book-r#0" to "少女林清寒缓步走来，她轻轻点头。少年洛青舟皱眉。"))
        // 把洛青舟手动更正为女声验证手动表在纯规则模式同样优先
        store.setManualRole("book-r", "洛青舟", DialogRole.FEMALE)

        // 第 5 章正文里没有任何“她/他/少女/少年”代词称谓，全靠整书角色表识别
        val sents = listOf(
            "林清寒道：“今日便到此为止吧。”",
            "洛青舟轻声道：“我也正有此意。”",
        )
        // 与生产链路一致：本轮正文先计入说话人，性别仍需从整书表（第 0 章）取得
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

        // 把洛青舟改回男声后，下一次解析立刻按新性别生效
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
    fun onnxEngineInvalidatesCachedSlotsWhenCharacterTableChanges() {
        val store = BookCharacterGenderStore()
        store.ingestChapter("bookInv", "bookInv#0", "少年林青冷笑一声。")
        val predictor = object : DialogSpeakerPredictor {
            override fun predict(prevCtx: String, quote: String, nextCtx: String): DialogSpeakerPredictor.Prediction =
                DialogSpeakerPredictor.Prediction(
                    narrationProb = 0.02f,
                    speakerSpan = "林青",
                    spanMargin = 7.0f,
                    spanContextText = prevCtx,
                    spanCharStart = prevCtx.indexOf("林青").coerceAtLeast(0),
                )
        }
        val engine = OnnxDialogScriptEngine(predictor = predictor, bookGenderStore = store)
        val sents = listOf("林青道：“今天风很大。”")
        engine.prepareChapter("bookInv#1", sents)
        val before = engine.parseGroup("bookInv#1", sents, 110, multiRoleEnabled = true, dualGender = true) { s, _ -> listOf(s) }
        assertEquals(DialogRole.MALE, before.last().role)

        // 用户手动更正并刷新内存剧本缓存后，后续解析立即变女声
        store.setManualRole("bookInv", "林青", DialogRole.FEMALE)
        engine.invalidateBookCache("bookInv")
        engine.prepareChapter("bookInv#1", sents)
        val after = engine.parseGroup("bookInv#1", sents, 110, multiRoleEnabled = true, dualGender = true) { s, _ -> listOf(s) }
        assertEquals(DialogRole.FEMALE, after.last().role)
    }

    @Test
    fun jumpPlaybackPackingPreservesFemaleRoleAcrossSplitLeadAndTailBatches() {
        val store = BookCharacterGenderStore()
        store.setManualRole("bookJump", "林清寒", DialogRole.FEMALE)
        val predictor = object : DialogSpeakerPredictor {
            override fun predict(prevCtx: String, quote: String, nextCtx: String): DialogSpeakerPredictor.Prediction =
                DialogSpeakerPredictor.Prediction(
                    narrationProb = 0.01f,
                    speakerSpan = if ("林清寒" in prevCtx) "林清寒" else "少年",
                    spanMargin = 8.0f,
                    spanContextText = prevCtx,
                    spanCharStart = prevCtx.indexOf("林清寒").coerceAtLeast(0),
                )
        }
        val engine = OnnxDialogScriptEngine(predictor = predictor, bookGenderStore = store)
        val rawChapter = """
            前文铺垫一段旁白，说明此时正在山门之前。
            林清寒轻声道：“这件事其实我早就知道了，只是之前一直没有机会告诉你，今天既然说到这里，不如把所有误会一次说清楚吧。”
            山风吹过树梢，落叶纷飞。
        """.trimIndent()
        val allSentences = rawChapter.lines().map { it.trim() }.filter { it.isNotEmpty() }

        // 模拟跳转到第 1 句（中段起跳）：先建立整章索引再解析跳转片段，然后打包 L + T0/T1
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
        // 关键回归断言：引号被切分到 L 和 T0/T1 后，每一段对白都必须保留 FEMALE，绝不能丢角色退化为旁白或男声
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
