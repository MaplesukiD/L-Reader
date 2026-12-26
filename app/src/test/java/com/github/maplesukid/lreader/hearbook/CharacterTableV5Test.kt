package com.github.maplesukid.lreader.hearbook

import com.github.maplesukid.lreader.hearbook.audio.BookCharacterGenderStore
import com.github.maplesukid.lreader.hearbook.audio.CharacterGender
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.DialogRole
import com.github.maplesukid.lreader.hearbook.audio.DialogWindowPredictor
import com.github.maplesukid.lreader.hearbook.audio.GenderScorer
import com.github.maplesukid.lreader.hearbook.audio.NerChunkTokenizer
import com.github.maplesukid.lreader.hearbook.audio.NerChunkTokenizer.EntityKind
import com.github.maplesukid.lreader.hearbook.audio.SfxQuoteFilter
import com.github.maplesukid.lreader.hearbook.audio.SpeakerV5ClusterDecoder
import com.github.maplesukid.lreader.hearbook.audio.SpeakerV5DialogScriptEngine
import com.github.maplesukid.lreader.hearbook.audio.SpeakerV5WindowEncoder
import com.github.maplesukid.lreader.hearbook.audio.WordPieceTokenizer
import com.github.maplesukid.tts.local.DialogClassifierStorage
import com.github.maplesukid.tts.local.OnnxDialogClassifier
import com.github.maplesukid.tts.local.TtsModels
import kotlin.math.ln
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CharacterTableV5Test {

    @Test
    fun cleanJsonRoundTripPersistsKindGenderEvidenceAndRejectsOldSchema() {
        val dir = createTempDir(prefix = "lreader_clean_json_")
        try {
            val file = File(dir, BookCharacterGenderStore.CACHE_FILE_NAME)
            // 旧 version=5 混表 JSON 应被干净拒绝（无迁移兼容包袱）
            file.writeText("""{"version":5,"warmedUp":true,"manualOverrides":{"林青":"F"}}""", Charsets.UTF_8)
            val rejected = BookCharacterGenderStore()
            assertFalse(rejected.loadFromFile("book-old", file))
            assertNull(rejected.lookupRole("book-old", "林青"))

            val store = BookCharacterGenderStore()
            store.recordNerChapterEntities(
                bookId = "book-m",
                chapterIndex = 0,
                entities = listOf(
                    NerChunkTokenizer.BioSpan("克里斯蒂娜", "克里斯蒂娜", 0, 5, 0.94f, 5, EntityKind.PER),
                    NerChunkTokenizer.BioSpan("族长夫人", "族长夫人", 10, 14, 0.92f, 4, EntityKind.ROLE),
                ),
            )
            store.recordGenderEvidence(
                bookId = "book-m",
                rawName = "克里斯蒂娜",
                delta = GenderScorer.scoreLogits(floatArrayOf(-1.4f, -2.5f, 1.4f)),
            )
            store.recordOnnxSpeaker("book-m", "克里斯蒂娜")
            store.recordOnnxSpeaker("book-m", "族长夫人")
            store.mergeAlias("book-m", "蒂娜", "克里斯蒂娜")
            store.setManualRole("book-m", "林青", DialogRole.FEMALE)
            store.removeCharacter("book-m", "王芳")
            store.markWarmedUp("book-m")
            store.saveToFile("book-m", file)
            assertTrue(file.isFile)

            val reloaded = BookCharacterGenderStore()
            assertTrue(reloaded.loadFromFile("book-m", file))
            assertTrue(reloaded.isNerChapterScanned("book-m", 0))
            assertEquals(DialogRole.FEMALE, reloaded.lookupRole("book-m", "林青"))
            assertNull(reloaded.lookupRole("book-m", "王芳"))

            val listed = reloaded.listCharacters("book-m").associateBy { it.name }
            assertEquals(CharacterGender.FEMALE, listed["克里斯蒂娜"]?.gender)
            assertEquals("PER", listed["克里斯蒂娜"]?.kind)
            assertEquals("gender_model", listed["克里斯蒂娜"]?.source)
            assertEquals(listOf("蒂娜"), listed["克里斯蒂娜"]?.aliases)
            assertEquals("ROLE", listed["族长夫人"]?.kind)
            assertEquals(CharacterGender.FEMALE, listed["族长夫人"]?.gender)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun genderPriorityManualOverModelOverRuleOverPriorAndUnknown() {
        val store = BookCharacterGenderStore()
        val text = """
            少女林清寒微微一笑，她轻轻点头。
            周晓晓微微一笑，她轻轻点头。
            苏晚微笑道，她点点头。苏晚转身走了，她叹了口气。
            陈野说道：“走吧。”
            林冷笑道：“老子不怕。”林冷低声道：“本姑娘不怕。”
        """.trimIndent()
        store.ingestChapter("book-p", "book-p#0", text)
        store.recordOnnxSpeaker("book-p", "林清寒")
        store.recordOnnxSpeaker("book-p", "周晓晓")
        store.recordOnnxSpeaker("book-p", "苏晚")
        store.recordOnnxSpeaker("book-p", "陈野")
        store.recordOnnxSpeaker("book-p", "林冷")

        val listed = store.listCharacters("book-p").associateBy { it.name }
        assertEquals(CharacterGender.FEMALE, listed["林清寒"]?.gender)
        assertEquals("单条主语位 她 不足 2 条，应标待确认", CharacterGender.UNKNOWN, listed["周晓晓"]?.gender)
        assertEquals(CharacterGender.FEMALE, listed["苏晚"]?.gender)
        assertEquals(CharacterGender.UNKNOWN, listed["陈野"]?.gender)
        assertEquals(CharacterGender.UNKNOWN, listed["林冷"]?.gender)
        assertTrue(listed["林冷"]?.hasConflict == true)

        // model 证据覆盖 UNKNOWN（陈野 -> MALE）且保守先验可挽救无冲突 UNKNOWN（周晓晓先验 +1 -> FEMALE）
        store.recordGenderEvidence("book-p", "陈野", GenderScorer.scoreLogits(floatArrayOf(0.2f, 2.8f, -3.5f)))
        store.recordGenderEvidence("book-p", "周晓晓", GenderScorer.EvidenceDelta(true, 0f, 0f, 0.9f, 0.05f, 0.05f), priorDelta = 1f)
        val afterModel = store.listCharacters("book-p").associateBy { it.name }
        assertEquals(CharacterGender.MALE, afterModel["陈野"]?.gender)
        assertEquals(CharacterGender.FEMALE, afterModel["周晓晓"]?.gender)

        val summary = store.formatEvidenceSummary("book-p", listOf("陈野", "周晓晓"))
        assertTrue("证据摘要应包含角色名与判定结果：$summary", summary.contains("陈野(M,") && summary.contains("周晓晓(F,"))
        assertTrue("证据摘要应包含先验与代词票数：$summary", summary.contains("p=1.0") && summary.contains("pf=1/pm=0"))

        // 手动更正最高优先（覆盖模型和冲突）
        store.setManualRole("book-p", "陈野", DialogRole.FEMALE)
        store.setManualRole("book-p", "林冷", DialogRole.MALE)
        val afterManual = store.listCharacters("book-p").associateBy { it.name }
        assertEquals(CharacterGender.FEMALE, afterManual["陈野"]?.gender)
        assertEquals(CharacterGender.MALE, afterManual["林冷"]?.gender)
        assertFalse(afterManual["林冷"]?.hasConflict == true)
    }

    @Test
    fun nerTieredIntersectionAndRegexIsolationWork() {
        val store = BookCharacterGenderStore()
        store.recordNerChapterEntities(
            bookId = "book-sep",
            chapterIndex = 0,
            entities = listOf(
                NerChunkTokenizer.BioSpan("亚历山大", "亚历山大", 0, 4, 0.87f, 4, EntityKind.PER),
                NerChunkTokenizer.BioSpan("冷星河", "冷星河", 10, 13, 0.87f, 3, EntityKind.PER),
                NerChunkTokenizer.BioSpan("方明月", "方明月", 20, 23, 0.92f, 3, EntityKind.PER),
                NerChunkTokenizer.BioSpan("周晓晓", "周晓晓", 24, 27, 0.86f, 3, EntityKind.PER),
                NerChunkTokenizer.BioSpan("周晓晓", "周晓晓", 28, 31, 0.87f, 3, EntityKind.PER),
                NerChunkTokenizer.BioSpan("未发言路人", "未发言路人", 32, 37, 0.95f, 5, EntityKind.ROLE),
            ),
        )
        store.recordNerChapterEntities(
            bookId = "book-sep",
            chapterIndex = 1,
            entities = listOf(NerChunkTokenizer.BioSpan("未发言路人", "未发言路人", 0, 5, 0.95f, 5, EntityKind.ROLE)),
        )
        store.ingestChapter(
            bookId = "book-sep",
            chapterKey = "book-sep#0",
            rawText = "陈野愣了一下，说道：“走吧。”\n冷星河说道：“来。”\n冷星河问道：“去吗？”",
        )
        val preSpeakNames = store.listCharacters("book-sep").map { it.name }.toSet()
        assertFalse("NER 启用后 regex-only 角色不得绕过入表", "陈野" in preSpeakNames)
        assertFalse("单次低分 0.87 且未高频提及的冷星河不得入表", "冷星河" in preSpeakNames)
        assertTrue("高置信 NER PER 方明月(0.92) 开口前即应入表", "方明月" in preSpeakNames)
        assertTrue("高频提及 NER PER 周晓晓(2次,0.87) 开口前即应入表", "周晓晓" in preSpeakNames)
        assertTrue("跨 2 章高置信 NER ROLE 未发言路人应直接入表", "未发言路人" in preSpeakNames)

        val preSpeakUntargeted = store.untargetedConfirmedSpeakers("book-sep").toSet()
        assertTrue("开口前 NER 合格主角 方明月 必须进入 3 桶定向性别采样队列", "方明月" in preSpeakUntargeted)
        assertTrue("开口前 NER 合格主角 周晓晓 必须进入 3 桶定向性别采样队列", "周晓晓" in preSpeakUntargeted)

        // 纯泛称（如 少女/老者）不得混入角色表或白跑全书 3 桶定向性别采样，但实时查表仍直接按称谓判女声
        assertNull("纯泛称 少女 不应录入 onnxSpeakerCounts", store.recordOnnxSpeaker("book-sep", "少女"))
        assertFalse("纯泛称 少女 不得进入定向采样队列", "少女" in store.untargetedConfirmedSpeakers("book-sep"))
        val genericRes = store.resolveSpeakerWithTrace("book-sep", "少女")
        assertEquals(DialogRole.FEMALE, genericRes.role)
        assertEquals("title", genericRes.source)

        store.recordOnnxSpeaker("book-sep", "亚历山大")
        store.recordOnnxSpeaker("book-sep", "亚历山大")
        store.recordOnnxSpeaker("book-sep", "冷星河")
        store.recordOnnxSpeaker("book-sep", "方明月")
        store.recordOnnxSpeaker("book-sep", "克里斯")

        val defaultMap = store.listCharacters("book-sep").associateBy { it.name }
        assertTrue("高频发言 0.87 >= 0.85 应入表", "亚历山大" in defaultMap)
        assertTrue("单次 0.92 >= 0.90 应入表", "方明月" in defaultMap)
        assertTrue("高置信 speaker 反向补链应入表", "克里斯" in defaultMap)
        assertFalse("单次 0.87 < 0.90 不得入表（正则次数不得降门槛）", "冷星河" in defaultMap)
        assertTrue("角色表直接展示全部合格角色，不再藏在未开口开关后", "未发言路人" in defaultMap)
        assertNull("UNKNOWN 数据层 role 必须为 null", defaultMap["亚历山大"]?.role)

        val res = store.resolveSpeakerWithTrace("book-sep", "亚历山大")
        assertNull("UNKNOWN 角色三态查表 role 必须诚实返回 null", res.role)
        assertEquals("unknown", res.source)
    }

    @Test
    fun aliasClusteringRespectsUniquenessGenderAndCannotLink() {
        val store = BookCharacterGenderStore()
        store.recordNerChapterEntities(
            bookId = "book-a1",
            chapterIndex = 0,
            entities = listOf(
                NerChunkTokenizer.BioSpan("褚澈", "褚澈", 0, 2, 0.95f, 2),
                NerChunkTokenizer.BioSpan("阿澈", "阿澈", 5, 7, 0.95f, 2),
            ),
        )
        store.recordOnnxSpeaker("book-a1", "褚澈")
        store.recordOnnxSpeaker("book-a1", "阿澈")
        store.setManualRole("book-a1", "褚澈", DialogRole.MALE)
        val merged = store.listCharacters("book-a1").associateBy { it.name }
        assertTrue("唯一候选阿澈应自动归并到褚澈", "阿澈" !in merged && merged["褚澈"]?.aliases == listOf("阿澈"))
        assertEquals(DialogRole.MALE, store.lookupRole("book-a1", "阿澈"))

        assertTrue(store.splitAlias("book-a1", "阿澈"))
        val splitMap = store.listCharacters("book-a1").associateBy { it.name }
        assertTrue("拆分后阿澈应独立存在", "阿澈" in splitMap && "褚澈" in splitMap)

        store.recordNerChapterEntities(
            bookId = "book-a2",
            chapterIndex = 0,
            entities = listOf(
                NerChunkTokenizer.BioSpan("林澈", "林澈", 0, 2, 0.95f, 2),
                NerChunkTokenizer.BioSpan("褚澈", "褚澈", 5, 7, 0.95f, 2),
                NerChunkTokenizer.BioSpan("阿澈", "阿澈", 10, 12, 0.95f, 2),
            ),
        )
        store.recordOnnxSpeaker("book-a2", "林澈")
        store.recordOnnxSpeaker("book-a2", "褚澈")
        store.recordOnnxSpeaker("book-a2", "阿澈")
        val ambiguous = store.listCharacters("book-a2").map { it.name }.toSet()
        assertTrue("候选不唯一时阿澈严禁自动误并", "阿澈" in ambiguous && "林澈" in ambiguous && "褚澈" in ambiguous)
    }

    @Test
    fun speakerV5EngineEnforcesMarginVocativeAndConservativeFallback() {
        assertEquals(0.30f, SpeakerV5ClusterDecoder.Config.STRICT_93.narrTh, 1e-6f)
        assertEquals(1.5f, SpeakerV5ClusterDecoder.Config.STRICT_93.marginTh, 1e-6f)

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
        val tokenizer = WordPieceTokenizer(vocab)

        data class QuoteMock(
            val narrProb: Float,
            val span: String?,
            val margin: Float,
            val corefParentLocalIdx: Int? = null,
        )

        fun buildWindowOutput(
            window: SpeakerV5WindowEncoder.EncodedWindow,
            specFor: (quoteText: String) -> QuoteMock,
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
                val innerRangeStart = window.absCharStarts.slice((u1 + 1) until u2).firstOrNull { it >= 0 } ?: 0
                val innerRangeEnd = window.absCharEnds.slice((u1 + 1) until u2).lastOrNull { it >= 0 } ?: innerRangeStart
                val qText = window.sourceText.substring(innerRangeStart, innerRangeEnd)
                val spec = specFor(qText)
                val p = spec.narrProb.coerceIn(1e-4f, 1f - 1e-4f)
                typeLogits[i][0] = 0f
                typeLogits[i][1] = ln((p / (1f - p)).toDouble()).toFloat()
                narrProbs[i] = OnnxDialogClassifier.softmaxNarrationProb(typeLogits[i][0], typeLogits[i][1])
                startLogits[i][u1] = 0f
                endLogits[i][u1] = 0f

                if (spec.span != null) {
                    for (pos in 1 until s - 1) {
                        if (window.spanMask[i][pos] != 1L || pos == u1) continue
                        val cs = window.absCharStarts[pos]
                        if (cs < 0 || cs + spec.span.length > window.sourceText.length) continue
                        if (window.sourceText.regionMatches(cs, spec.span, 0, spec.span.length)) {
                            val endPos = (pos until minOf(s - 1, pos + 6)).firstOrNull { ep ->
                                window.spanMask[i][ep] == 1L && window.absCharEnds[ep] == cs + spec.span.length
                            }
                            if (endPos != null) {
                                startLogits[i][pos] = spec.margin / 2f
                                endLogits[i][endPos] = spec.margin / 2f
                                break
                            }
                        }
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

        // 1. 低分 span (margin < 1.5)、高旁白概率 (>= 0.30)、未入表陌生人（主路径与兜底路径一致）均诚实回退 NARRATION；
        //    同时校验低分/旁白候选绝不写入 BookCharacterGenderStore。
        val store = BookCharacterGenderStore()
        store.setManualRole("book-v5chk", "褚澈", DialogRole.MALE)
        store.setManualRole("book-v5chk", "周晓晓", DialogRole.FEMALE)
        val raw = """
            褚澈道：“香烟和酒，都是好东西啊。”
            周晓晓道：“姐，这些烟又不能吃又不能喝的。”
            “小声点儿，你看看周围人的眼神。”
            “这是旁白提示音。”
            路边站着一名少女和路人甲，气氛很安静。
            “低分路人不能入表。”
            陌生人开口道：“怎么都是这些啊！”
        """.trimIndent()
        val predictor = object : DialogWindowPredictor {
            override fun predictWindow(window: SpeakerV5WindowEncoder.EncodedWindow) = buildWindowOutput(window) { q ->
                when {
                    "香烟和酒" in q -> QuoteMock(0.05f, "褚澈", 6.0f)
                    "这些烟又不能吃" in q -> QuoteMock(0.05f, "周晓晓", 12.0f)
                    "小声点儿" in q -> QuoteMock(0.05f, null, -5.0f, corefParentLocalIdx = 1)
                    "旁白提示" in q -> QuoteMock(0.45f, "褚澈", 6.0f)
                    "低分路人" in q -> QuoteMock(0.05f, "路人甲", 0.4f) // < marginTh(1.5)
                    else -> QuoteMock(0.05f, "陌生人", 10.0f)
                }
            }
        }
        val engine = SpeakerV5DialogScriptEngine(tokenizer = tokenizer, predictor = predictor, bookGenderStore = store)
        val sents = raw.lines()
        engine.prepareChapter("book-v5chk#0", sents, raw)
        val pieces = engine.parseGroup("book-v5chk#0", sents, 110, true, true) { t, _ -> listOf(t) }

        assertEquals(DialogRole.MALE, pieces.first { "香烟和酒" in it.text }.role)
        assertEquals(DialogRole.FEMALE, pieces.first { "这些烟又不能吃" in it.text }.role)
        assertEquals("隐式句经 Coref 并入周晓晓簇应判 FEMALE", DialogRole.FEMALE, pieces.first { "小声点儿" in it.text }.role)
        assertEquals("narr=0.45 >= 0.30 应判旁白", DialogRole.NARRATION, pieces.first { "旁白提示" in it.text }.role)
        assertEquals("低分候选 (m=0.4 < 1.5) 应保守回退 NARRATION", DialogRole.NARRATION, pieces.first { "低分路人" in it.text }.role)
        assertEquals("主路径未知性别角色 陌生人 应诚实回退 NARRATION", DialogRole.NARRATION, pieces.first { "怎么都是这些" in it.text }.role)

        val names = store.listCharacters("book-v5chk").map { it.name }.toSet()
        assertFalse("低分候选 路人甲 绝不得入表", "路人甲" in names)

        // 2. 不调 prepareChapter 直接走单组兜底路径，未知性别角色口径与主路径完全一致
        val unkLine = "陌生人开口道：“怎么都是这些啊！”"
        val unkFallback = engine.parseGroup("book-v5chk#1", listOf(unkLine), 110, true, true) { t, _ -> listOf(t) }
        assertEquals("兜底路径未知角色应诚实回退 NARRATION", DialogRole.NARRATION, unkFallback.first { "怎么都是这些" in it.text }.role)
    }

    @Test
    fun modelPackUpgradeResetsAutoEvidenceWhilePreservingManualEdits() {
        val dir = createTempDir(prefix = "lreader_pack_upgrade_")
        try {
            val file = File(dir, BookCharacterGenderStore.CACHE_FILE_NAME)
            val oldStore = BookCharacterGenderStore()
            oldStore.recordNerChapterEntities(
                bookId = "book-up",
                chapterIndex = 0,
                entities = listOf(NerChunkTokenizer.BioSpan("周晓晓", "周晓晓", 0, 3, 0.95f, 3)),
            )
            oldStore.recordGenderEvidence(
                bookId = "book-up",
                rawName = "周晓晓",
                delta = GenderScorer.scoreLogits(floatArrayOf(-1f, 3f, -3f)),
            )
            oldStore.markTargetedGenderScanned("book-up", "周晓晓")
            oldStore.recordOnnxSpeaker("book-up", "周晓晓")
            oldStore.setManualRole("book-up", "林青", DialogRole.FEMALE)
            oldStore.mergeAlias("book-up", "阿青", "林青")
            oldStore.removeCharacter("book-up", "脏词")
            oldStore.recordNerChapterEntities(
                bookId = "book-up",
                chapterIndex = 1,
                entities = listOf(
                    NerChunkTokenizer.BioSpan("林澈", "林澈", 0, 2, 0.95f, 2),
                    NerChunkTokenizer.BioSpan("阿澈", "阿澈", 4, 6, 0.95f, 2),
                ),
                cannotLinkPairs = listOf("林澈" to "阿澈"),
            )
            oldStore.markWarmedUp("book-up")
            oldStore.saveToFile("book-up", file)

            // 模拟旧 MiniRBT 角色表（缺 modelPackId）在新 release_v3 模型包下加载：
            val upgraded = BookCharacterGenderStore()
            val warmedHit = upgraded.loadFromFile(
                bookId = "book-up",
                file = file,
                expectedModelPackId = DialogClassifierStorage.MODEL_PACK_ID,
            )
            assertFalse("模型包升级后应返回 false 触发重新扫描", warmedHit)
            assertEquals(DialogClassifierStorage.MODEL_PACK_ID, upgraded.modelPackIdOf("book-up"))
            assertTrue("升级清理后应标记 dirty 便于落盘", upgraded.isDirty("book-up"))
            assertEquals("旧 NER 扫章进度应清空", 0, upgraded.nerScannedChapterCount("book-up"))
            assertFalse("旧定向采样标记应清空", upgraded.isTargetedGenderScanned("book-up", "周晓晓"))
            assertNull("旧自动性别证据应清空", upgraded.lookupRole("book-up", "周晓晓"))

            // 所有手动设置必须 100% 保留
            assertEquals("手动性别更正必须保留", DialogRole.FEMALE, upgraded.lookupRole("book-up", "林青"))
            assertEquals("手动别名归并必须保留", DialogRole.FEMALE, upgraded.lookupRole("book-up", "阿青"))
            assertNull("手动屏蔽词必须保留", upgraded.lookupRole("book-up", "脏词"))
            upgraded.recordOnnxSpeaker("book-up", "脏词")
            assertTrue("屏蔽词后续仍不得复活", upgraded.listCharacters("book-up").none { it.name == "脏词" })
            // cannotLink（林澈 <-> 阿澈）必须保留：即便重新扫出两人也不得自动合并
            upgraded.recordNerChapterEntities(
                bookId = "book-up",
                chapterIndex = 0,
                entities = listOf(
                    NerChunkTokenizer.BioSpan("林澈", "林澈", 0, 2, 0.95f, 2),
                    NerChunkTokenizer.BioSpan("阿澈", "阿澈", 4, 6, 0.95f, 2),
                ),
            )
            upgraded.recordOnnxSpeaker("book-up", "林澈")
            upgraded.recordOnnxSpeaker("book-up", "阿澈")
            val keptSeparate = upgraded.listCharacters("book-up").map { it.name }.toSet()
            assertTrue("升级后 cannotLink 必须保留，林澈与阿澈不得误并", "林澈" in keptSeparate && "阿澈" in keptSeparate)

            // 落盘后按同一 modelPackId 重载应干净命中
            upgraded.markWarmedUp("book-up")
            upgraded.saveToFile("book-up", file)
            assertFalse("saveToFile 后 dirty 应清零", upgraded.isDirty("book-up"))
            val samePack = BookCharacterGenderStore()
            assertTrue(samePack.loadFromFile("book-up", file, expectedModelPackId = DialogClassifierStorage.MODEL_PACK_ID))
            assertEquals(DialogRole.FEMALE, samePack.lookupRole("book-up", "阿青"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun streamingTargetedSamplingBatchedMatchesSequentialExactly() = runBlocking {
        val chapters = (0 until 12).map { ch ->
            val body = when {
                ch % 3 == 0 -> "她抬头看了一眼周晓晓，轻声说道：“走吧。”".repeat(3)
                ch % 3 == 1 -> "周晓晓静静坐在窗边看着雨落下来。".repeat(3)
                else -> "他转头看向陈野，点了点头。周晓晓微笑着摆摆手。".repeat(2)
            }
            ch to body
        }
        val chapterMap = chapters.toMap()
        val expected = GenderScorer.sampleTargetedMentions(
            chapters = chapters,
            targetName = "周晓晓",
            targetCount = 15,
            maxCtxChars = 150,
        )
        var batchCalls = 0
        val batched = GenderScorer.sampleTargetedMentionsStreaming(
            chapterCount = chapters.size,
            readChapter = { chapterMap[it] },
            targetNames = listOf("周晓晓"),
            targetCount = 15,
            maxCtxChars = 150,
            readChapterBatch = { idxs ->
                batchCalls++
                idxs.mapNotNull { i -> chapterMap[i]?.let { i to it } }.toMap()
            },
            batchSize = 4,
        )["周晓晓"].orEmpty()

        assertEquals("分批流式 3 桶采样结果必须与内存版逐条完全一致", expected, batched)
        assertTrue("12 章按 batchSize=4 分批应显著少于逐章查库，实际调用=$batchCalls", batchCalls <= 6)
    }

    @Test
    fun targetedSamplingAndSentenceBoundContextFollowPhase0Rules() {
        val text = "第一章引子。周岚冷笑一声。她看着陈野，没有说话。外面下着雨。"
        val start = text.indexOf("陈野")
        val (prev, next) = GenderScorer.extractSentenceBoundContext(text, start, start + 2, maxChars = 150)
        assertEquals("第一章引子。周岚冷笑一声。她看着", prev)
        assertEquals("，没有说话。外面下着雨。", next)

        val (shortPrev, shortNext) = GenderScorer.extractSentenceBoundContext(text, start, start + 2, maxChars = 10)
        assertTrue("左窗长度不得超限：$shortPrev", shortPrev.length <= 10)
        assertTrue("右窗长度不得超限：$shortNext", shortNext.length <= 10)

        assertFalse("阿宝叔自身含 叔 不得自触发强线索", GenderScorer.hasStrongClue("阿宝叔坐在车里。", "阿宝叔"))
        assertFalse("复数 他们/其他 不得误触强线索", GenderScorer.hasStrongClue("他们和其他人看着周晓晓。", "周晓晓"))
        assertTrue("单数 她 应命中强线索", GenderScorer.hasStrongClue("周晓晓低下头，她轻轻点头。", "周晓晓"))

        val ch0 = (1..12).joinToString("") { "她抬头看了一眼周晓晓${it}。" }
        val ch1 = (1..12).joinToString("") { "周晓晓静静坐在窗边上${it}。" }
        val ch2 = (1..12).joinToString("") { "她轻轻挥手看着周晓晓${it}。" }
        val sampled20 = GenderScorer.sampleTargetedMentions(
            chapters = listOf(0 to ch0, 1 to ch1, 2 to ch2),
            targetName = "周晓晓",
            targetCount = 20,
            maxCtxChars = 150,
        )
        assertEquals(20, sampled20.size)
        assertEquals("前/中/后 3 桶配额 7/7/6 下应精准选出 7+0+6=13 条强线索句", 13, sampled20.count { it.isStrong })
        assertTrue("前中后 3 章均应覆盖", sampled20.map { it.chapterIndex }.toSet() == setOf(0, 1, 2))
    }

    @Test
    fun swingProtectionTitleGuardAndTargetedReplacementWork() {
        val store = BookCharacterGenderStore()
        // 1. 名称本身自带明确性别称谓（怀庆公主）不被 3 条反向弱证据翻转；
        //    而普通人名（怀庆）仅靠旧全文正则 1 次称谓（tf=1）绝不得压死 100M 性别模型聚合！
        store.recordNerChapterEntities(
            "book-g",
            0,
            listOf(
                NerChunkTokenizer.BioSpan("怀庆公主", "怀庆公主", 0, 4, 0.95f, 4),
                NerChunkTokenizer.BioSpan("怀庆", "怀庆", 6, 8, 0.95f, 2),
            ),
        )
        store.ingestChapter("book-g", "book-g#0", "少女怀庆说道：“走吧。”")
        store.recordOnnxSpeaker("book-g", "怀庆公主")
        store.recordOnnxSpeaker("book-g", "怀庆")
        repeat(3) {
            store.recordGenderEvidence(
                "book-g",
                "怀庆公主",
                GenderScorer.EvidenceDelta(skipped = false, scoreDelta = -1.1f, effWeight = 0.8f, pUnknown = 0.2f, pMale = 0.6f, pFemale = 0.2f),
            )
            store.recordGenderEvidence(
                "book-g",
                "怀庆",
                GenderScorer.EvidenceDelta(skipped = false, scoreDelta = -1.1f, effWeight = 0.8f, pUnknown = 0.2f, pMale = 0.6f, pFemale = 0.2f),
            )
        }
        assertEquals("3 条反向模型票不得推翻名字自带明确女性称谓 怀庆公主", CharacterGender.FEMALE, store.listCharacters("book-g").first { it.name == "怀庆公主" }.gender)
        assertEquals("全文旧正则 1 次称谓不得压死 100M 性别模型对普通人名 怀庆 的 3 条聚合判定", CharacterGender.MALE, store.listCharacters("book-g").first { it.name == "怀庆" }.gender)

        // 2. 五五开摇摆（14 F / 14 M）不得硬锁模型判定，应标 UNKNOWN + hasConflict
        // 模型路径前置：先由 NER 收录无姓氏白名单角色，再记录真实 ONNX 说话人
        store.recordNerChapterEntities(
            "book-g",
            0,
            listOf(NerChunkTokenizer.BioSpan("无名客", "无名客", 0, 3, 0.95f, 3)),
        )
        store.recordOnnxSpeaker("book-g", "无名客")
        val fVotes = List(14) {
            GenderScorer.EvidenceDelta(skipped = false, scoreDelta = 1.2f, effWeight = 0.8f, pUnknown = 0.2f, pMale = 0.2f, pFemale = 0.6f)
        }
        val mVotes = List(14) {
            GenderScorer.EvidenceDelta(skipped = false, scoreDelta = -0.9f, effWeight = 0.8f, pUnknown = 0.2f, pMale = 0.6f, pFemale = 0.2f)
        }
        store.replaceGenderEvidence("book-g", "无名客", fVotes + mVotes)
        val swingEntry = store.listCharacters("book-g").first { it.name == "无名客" }
        assertEquals("14:14 净胜率 0.0 应保护为 UNKNOWN", CharacterGender.UNKNOWN, swingEntry.gender)
        assertTrue("摇摆冲突应置 hasConflict=true", swingEntry.hasConflict)
        assertTrue("已定向采样角色不得再出现在 untargeted 列表", "无名客" !in store.untargetedConfirmedSpeakers("book-g"))
        assertTrue("证据摘要应含 vf/vm 票数", store.formatEvidenceSummary("book-g", listOf("无名客")).contains("vf=14/vm=14"))

        // 3. replaceGenderEvidence 整体替换旧偏斜证据并可落盘恢复 targetedGenderScanned
        store.replaceGenderEvidence("book-g", "无名客", fVotes.take(5))
        assertEquals(CharacterGender.FEMALE, store.listCharacters("book-g").first { it.name == "无名客" }.gender)
        assertTrue(store.isTargetedGenderScanned("book-g", "无名客"))
        val tmpDir = createTempDir(prefix = "lreader_targeted_")
        try {
            val file = File(tmpDir, BookCharacterGenderStore.CACHE_FILE_NAME)
            store.saveToFile("book-g", file)
            val reloaded = BookCharacterGenderStore()
            reloaded.loadFromFile("book-g", file)
            assertTrue(reloaded.isTargetedGenderScanned("book-g", "无名客"))
            assertTrue(reloaded.formatEvidenceSummary("book-g", listOf("无名客")).contains("vf=5/vm=0"))
        } finally {
            tmpDir.deleteRecursively()
        }
        // 4. 无样本角色标记已扫 & 别名 replaceGenderEvidence 统一按规范名存储并清理旧别名键
        store.markTargetedGenderScanned("book-g", "失踪配角")
        assertTrue(store.isTargetedGenderScanned("book-g", "失踪配角"))

        store.recordNerChapterEntities(
            "book-a",
            0,
            listOf(
                NerChunkTokenizer.BioSpan("周晓晓", "周晓晓", 0, 3, 0.95f, 3),
                NerChunkTokenizer.BioSpan("晓晓", "晓晓", 4, 6, 0.95f, 2),
            ),
        )
        store.recordOnnxSpeaker("book-a", "周晓晓")
        store.recordOnnxSpeaker("book-a", "晓晓")
        assertTrue(store.mergeAlias("book-a", "晓晓", "周晓晓"))
        store.recordGenderEvidence("book-a", "晓晓", mVotes.first())
        store.replaceGenderEvidence("book-a", "晓晓", fVotes.take(5))
        assertTrue(store.isTargetedGenderScanned("book-a", "周晓晓"))
        assertTrue(store.isTargetedGenderScanned("book-a", "晓晓"))
        assertEquals(CharacterGender.FEMALE, store.listCharacters("book-a").first { it.name == "周晓晓" }.gender)
        assertTrue(store.formatEvidenceSummary("book-a", listOf("周晓晓")).contains("vf=5/vm=0"))
    }

    @Test
    fun physicalConstraintsBlockSelfVocativePureSfxAndWeakTitleFlip() {
        // 1. 纯标点/纯拟声三层拦截拆清日志标签（仅判旁白不删字），且不误伤“嗯/好/哦”等真实短对白
        assertEquals("sfx_punct", SfxQuoteFilter.classifySfxOrPunctReason("", "……", ""))
        assertEquals("sfx_frame", SfxQuoteFilter.classifySfxOrPunctReason("门口传来“", "滋啦", "”的响声。"))
        assertEquals("sfx_fallback", SfxQuoteFilter.classifySfxOrPunctReason("", "呼——", ""))
        assertTrue(SfxQuoteFilter.isPurePunctOrSfxQuote("……"))
        assertTrue(SfxQuoteFilter.isPurePunctOrSfxQuote("呼——"))
        assertTrue(SfxQuoteFilter.isPurePunctOrSfxQuote("呼呼——"))
        assertTrue(SfxQuoteFilter.isPurePunctOrSfxQuote("呜呜"))
        // 纯 JVM 测试没有 Android assets，核心拟声词由 LexiconAssetsTest 注入并单独验证；此处临时注入后验证词表路径
        SfxQuoteFilter.setSfxWordsForTest(setOf("哗啦啦"))
        try {
            assertTrue(SfxQuoteFilter.isPurePunctOrSfxQuote("哗啦啦"))
        } finally {
            SfxQuoteFilter.setSfxWordsForTest(null)
        }
        assertTrue(SfxQuoteFilter.isFramedSfxQuote("嘴里发出“", "呜呜", "”的声音。"))
        assertTrue(SfxQuoteFilter.isFramedSfxQuote("门口传来“", "滋啦", "”的响声。"))
        assertTrue(SfxQuoteFilter.isFramedSfxQuote("“", "砰", "”的一声。"))
        assertFalse(SfxQuoteFilter.isFramedSfxQuote("杜奕非道：“", "你别走", "”"))
        assertFalse(SfxQuoteFilter.isPurePunctOrSfxQuote("嗯。"))
        assertFalse(SfxQuoteFilter.isPurePunctOrSfxQuote("好。"))
        assertFalse(SfxQuoteFilter.isPurePunctOrSfxQuote("哦！"))

        // 2. 呼语排除（拦截“自己喊自己”，不误伤正常喊别人）
        assertTrue(SpeakerV5ClusterDecoder.isSelfVocativeMismatch("崔秘书，帮我们照几张相。", "崔子嫣"))
        assertTrue(SpeakerV5ClusterDecoder.isSelfVocativeMismatch("禹哥，就交给我吧！", "鳌禹"))
        assertTrue(SpeakerV5ClusterDecoder.isSelfVocativeMismatch("林清寒，等等。", "林清寒"))
        assertFalse(SpeakerV5ClusterDecoder.isSelfVocativeMismatch("郡主，睡了吗？", "洛青舟"))
        assertFalse(SpeakerV5ClusterDecoder.isSelfVocativeMismatch("崔秘书，帮我们照几张相。", "任芊芊"))

        // 3. 名字本身自带明确性别称谓（怀庆公主）在反向模型共识不足 5 条时保持；
        //    达到 >=5 条高置信反向模型共识后才尊重模型聚合；而纯规则模式下“公主怀庆”仍正常走规则兜底判 FEMALE
        val store = BookCharacterGenderStore()
        store.ingestChapter("book-t", "book-t#0", "公主怀庆微微颔首。")
        store.recordOnnxSpeaker("book-t", "怀庆")
        assertEquals("无模型证据时纯规则显式称谓仍应判 FEMALE", CharacterGender.FEMALE, store.listCharacters("book-t").first { it.name == "怀庆" }.gender)

        store.recordNerChapterEntities(
            "book-t",
            0,
            listOf(NerChunkTokenizer.BioSpan("怀庆公主", "怀庆公主", 0, 4, 0.95f, 4)),
        )
        store.recordOnnxSpeaker("book-t", "怀庆公主")
        store.recordGenderEvidence("book-t", "怀庆公主", GenderScorer.scoreLogits(floatArrayOf(0.5f, 1.2f, 0.2f)))
        assertEquals(CharacterGender.FEMALE, store.listCharacters("book-t").first { it.name == "怀庆公主" }.gender)
        repeat(4) {
            store.recordGenderEvidence("book-t", "怀庆公主", GenderScorer.scoreLogits(floatArrayOf(-1f, 3f, -3f)))
        }
        assertEquals(CharacterGender.MALE, store.listCharacters("book-t").first { it.name == "怀庆公主" }.gender)
    }

    @Test
    fun coldStartThreeBucketInterleaveEarlyStopAndGenderPriorityWork() {
        // 1. 3 桶交错重排：前 9 条即均匀覆盖全书前/中/后三段，且任意长度均无丢漏
        val seq30 = (0 until 30).toList()
        val interleaved30 = GenderScorer.interleaveThreeBuckets(seq30)
        assertEquals(30, interleaved30.size)
        assertEquals(seq30.toSet(), interleaved30.toSet())
        assertEquals(listOf(0, 10, 20, 1, 11, 21, 2, 12, 22), interleaved30.take(9))
        for (len in listOf(0, 1, 2, 3, 5, 10, 29)) {
            val src = (0 until len).toList()
            val out = GenderScorer.interleaveThreeBuckets(src)
            assertEquals("len=$len 交错后元素集合必须严格守恒", src, out.sorted())
        }

        // 2. 强共识安全早停边界：单边 10:0 高置信早停；含噪音/摇摆/低权重绝不早停
        assertFalse("不足 10 条有效推理不得早停", GenderScorer.hasEarlyStopConsensus(9, 15.0f, 9.0f, 9, 0))
        assertTrue("10:0 压倒性女声共识应安全早停", GenderScorer.hasEarlyStopConsensus(10, 15.0f, 8.5f, 10, 0))
        assertTrue("0:10 压倒性男声共识应安全早停", GenderScorer.hasEarlyStopConsensus(10, -15.0f, 8.5f, 0, 10))
        assertFalse("9:1 含反对票且未满 12 条不得早停", GenderScorer.hasEarlyStopConsensus(10, 14.0f, 8.5f, 9, 1))
        assertFalse("11:1 净差比 0.833 < 0.85 不得早停", GenderScorer.hasEarlyStopConsensus(12, 14.0f, 9.0f, 11, 1))
        assertTrue("13:1 净差比 0.857 >= 0.85 应安全早停", GenderScorer.hasEarlyStopConsensus(14, 16.0f, 10.5f, 13, 1))
        assertFalse("8:6 摇摆角色绝不得早停", GenderScorer.hasEarlyStopConsensus(14, 4.0f, 10.0f, 8, 6))
        assertFalse("有效权重 effSum < 8.0 绝不得早停", GenderScorer.hasEarlyStopConsensus(12, 15.0f, 6.0f, 12, 0))
        assertFalse("绝对分值 |scoreSum| < 12.0 绝不得早停", GenderScorer.hasEarlyStopConsensus(12, 9.5f, 10.0f, 12, 0))

        // 3. 冷启动扫描优先级：UNKNOWN 角色按本章出场顺序排最前，已有称谓性别（长腿少女/阿宝叔）排后面复核
        val store = BookCharacterGenderStore()
        val bid = "book-cold-start"
        val chContent = "对于长腿少女的行为，褚澈嘴角抽搐。结果被娜娜喝了。陈野看呆了。阿宝叔站在旁边。周岚和周晓晓走了过来。"
        store.recordNerChapterEntities(
            bid,
            0,
            listOf("长腿少女", "褚澈", "娜娜", "陈野", "阿宝叔", "周岚", "周晓晓").mapIndexed { idx, nm ->
                NerChunkTokenizer.BioSpan(nm, nm, idx * 4, idx * 4 + nm.length, 0.96f, nm.length)
            },
        )
        assertTrue("自带女性称谓应判为已解析", store.hasResolvedGender(bid, "长腿少女"))
        assertTrue("自带男性称谓应判为已解析", store.hasResolvedGender(bid, "阿宝叔"))
        assertFalse("无称谓未知角色应判为未解析", store.hasResolvedGender(bid, "娜娜"))
        assertFalse("无称谓未知角色应判为未解析", store.hasResolvedGender(bid, "褚澈"))

        val ordered = store.untargetedConfirmedSpeakers(bid, limit = 15)
            .sortedWith(
                compareBy<String> { store.hasResolvedGender(bid, it) }
                    .thenBy { nm -> chContent.indexOf(nm).let { p -> if (p >= 0) p else Int.MAX_VALUE } }
            )
        assertEquals(listOf("褚澈", "娜娜", "陈野", "周岚", "周晓晓", "长腿少女", "阿宝叔"), ordered)

        // 娜娜一旦完成性别写入，hasResolvedGender 立刻翻 true
        store.replaceGenderEvidence(
            bid,
            "娜娜",
            List(10) { GenderScorer.EvidenceDelta(false, 1.5f, 0.85f, 0.05f, 0.05f, 0.90f) },
        )
        assertTrue(store.hasResolvedGender(bid, "娜娜"))
    }

    @Test
    fun ttsModelNamesUseDashSeparatorWithoutParentheses() {
        assertTrue(TtsModels.all.isNotEmpty())
        for (m in TtsModels.all) {
            assertTrue("音色名应使用 ' - ' 分割：${m.name}", m.name.contains(" - "))
            assertFalse("音色名不得包含括号：${m.name}", m.name.contains('(') || m.name.contains(')') || m.name.contains('（') || m.name.contains('）'))
            assertEquals(m.name.substringBefore(" - "), TtsModels.shortName(m.id))
        }
    }
}
