package com.github.maplesukid.lreader.hearbook

import com.github.maplesukid.lreader.hearbook.audio.BookCharacterGenderStore
import com.github.maplesukid.lreader.hearbook.audio.CharacterGender
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.DialogRole
import com.github.maplesukid.lreader.hearbook.audio.DialogSpeakerPredictor
import com.github.maplesukid.lreader.hearbook.audio.GenderScorer
import com.github.maplesukid.lreader.hearbook.audio.NerChunkTokenizer
import com.github.maplesukid.lreader.hearbook.audio.NerChunkTokenizer.EntityKind
import com.github.maplesukid.lreader.hearbook.audio.OnnxDialogScriptEngine
import com.github.maplesukid.tts.local.TtsModels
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
                NerChunkTokenizer.BioSpan("未发言路人", "未发言路人", 30, 35, 0.95f, 5, EntityKind.ROLE),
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
        assertTrue("NER 启用后正则脏词与正则次数不得入表", store.listCharacters("book-sep").isEmpty())

        store.recordOnnxSpeaker("book-sep", "亚历山大")
        store.recordOnnxSpeaker("book-sep", "亚历山大")
        store.recordOnnxSpeaker("book-sep", "冷星河")
        store.recordOnnxSpeaker("book-sep", "方明月")
        store.recordOnnxSpeaker("book-sep", "克里斯")

        val defaultMap = store.listCharacters("book-sep", includeUnspoken = false).associateBy { it.name }
        assertTrue("高频 0.87 >= 0.85 应入表", "亚历山大" in defaultMap)
        assertTrue("单次 0.92 >= 0.90 应入表", "方明月" in defaultMap)
        assertTrue("高置信 speaker 反向补链应入表", "克里斯" in defaultMap)
        assertFalse("单次 0.87 < 0.90 不得入表（正则次数不得降门槛）", "冷星河" in defaultMap)
        assertFalse("默认不展示未发言角色", "未发言路人" in defaultMap)
        assertNull("UNKNOWN 数据层 role 必须为 null", defaultMap["亚历山大"]?.role)

        val res = store.resolveSpeakerWithTrace("book-sep", "亚历山大")
        assertEquals(DialogRole.MALE, res.role)
        assertEquals("unknown_default_male", res.source)

        val withUnspoken = store.listCharacters("book-sep", includeUnspoken = true).map { it.name }.toSet()
        assertTrue("开启显示未开口应包含跨 2 章高置信未发言角色", "未发言路人" in withUnspoken)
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
    fun round2ThresholdsGarbageSpanGuardAndTurnTakingWork() {
        assertEquals(0.30f, OnnxDialogScriptEngine.DEFAULT_NARRATION_THRESHOLD, 1e-6f)
        assertEquals(4.0f, OnnxDialogScriptEngine.DEFAULT_MARGIN_THRESHOLD, 1e-6f)

        val store = BookCharacterGenderStore()
        store.setManualRole("book-r2", "杜奕非", DialogRole.MALE)
        store.setManualRole("book-r2", "任芊芊", DialogRole.FEMALE)

        val predictor = object : DialogSpeakerPredictor {
            override fun predict(prevCtx: String, quote: String, nextCtx: String) = when {
                "第一句" in quote -> DialogSpeakerPredictor.Prediction(0.05f, "杜奕非", 5.0f)
                "第二句" in quote -> DialogSpeakerPredictor.Prediction(0.05f, "任芊芊", 5.0f)
                "第三句" in quote -> DialogSpeakerPredictor.Prediction(0.05f, null, -3.0f) // 纯对白无动作 -> 轮替回杜奕非(M)
                "第四句" in quote -> DialogSpeakerPredictor.Prediction(
                    0.05f,
                    "任芊芊小跑追上杜奕非，将另一只冰淇淋递给他", // 超长脏 span 应被拦截 -> 轮替回任芊芊(F)
                    5.0f,
                )
                "旁白" in quote -> DialogSpeakerPredictor.Prediction(0.35f, "杜奕非", 4.0f) // >= 0.30f 判旁白
                else -> DialogSpeakerPredictor.Prediction(0.05f, "路人甲", -0.5f) // m < 4.0f：不查表也不收录
            }
        }
        val engine = OnnxDialogScriptEngine(predictor = predictor, bookGenderStore = store)
        val raw = """
            杜奕非道：“第一句很短。”
            任芊芊道：“第二句很短。”
            “第三句没有动词。”
            “第四句命中垃圾超长span。”
            “这是旁白提示音。”
            “低分候选不收录。”
        """.trimIndent()
        val sents = raw.lines()
        engine.prepareChapter("book-r2#0", sents, raw)
        val pieces = engine.parseGroup("book-r2#0", sents, 110, true, true) { t, _ -> listOf(t) }

        assertEquals(DialogRole.MALE, pieces.first { "第一句" in it.text }.role)
        assertEquals(DialogRole.FEMALE, pieces.first { "第二句" in it.text }.role)
        assertEquals("无动作纯对白应交替回上一对白另一方杜奕非(M)", DialogRole.MALE, pieces.first { "第三句" in it.text }.role)
        assertEquals("超长脏 span 应被拦截并交替回任芊芊(F)", DialogRole.FEMALE, pieces.first { "第四句" in it.text }.role)
        assertEquals("narr=0.35 >= 0.30 应判旁白", DialogRole.NARRATION, pieces.first { "旁白" in it.text }.role)

        val names = store.listCharacters("book-r2").map { it.name }.toSet()
        assertFalse("超长脏 span 不得入表", names.any { it.length > 8 })
        assertFalse("margin=-0.5 < record 门槛 0.0 的 路人甲 不得被收录", "路人甲" in names)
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
        // 1. 强无冲突显式称谓不被 3 条反向弱证据翻转
        store.ingestChapter("book-g", "book-g#0", "少女怀庆说道：“走吧。”")
        store.recordOnnxSpeaker("book-g", "怀庆")
        repeat(3) {
            store.recordGenderEvidence(
                "book-g",
                "怀庆",
                GenderScorer.EvidenceDelta(skipped = false, scoreDelta = -1.1f, effWeight = 0.8f, pUnknown = 0.2f, pMale = 0.6f, pFemale = 0.2f),
            )
        }
        assertEquals("3 条反向模型票不得推翻无冲突显式称谓", CharacterGender.FEMALE, store.listCharacters("book-g").first { it.name == "怀庆" }.gender)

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
        assertEquals("sfx_punct", OnnxDialogScriptEngine.classifySfxOrPunctReason("", "……", ""))
        assertEquals("sfx_frame", OnnxDialogScriptEngine.classifySfxOrPunctReason("门口传来“", "滋啦", "”的响声。"))
        assertEquals("sfx_fallback", OnnxDialogScriptEngine.classifySfxOrPunctReason("", "呼——", ""))
        assertTrue(OnnxDialogScriptEngine.isPurePunctOrSfxQuote("……"))
        assertTrue(OnnxDialogScriptEngine.isPurePunctOrSfxQuote("呼——"))
        assertTrue(OnnxDialogScriptEngine.isPurePunctOrSfxQuote("呼呼——"))
        assertTrue(OnnxDialogScriptEngine.isPurePunctOrSfxQuote("呜呜"))
        // 纯 JVM 测试没有 Android assets，核心拟声词由 LexiconAssetsTest 注入并单独验证；此处临时注入后验证词表路径
        OnnxDialogScriptEngine.setSfxWordsForTest(setOf("哗啦啦"))
        try {
            assertTrue(OnnxDialogScriptEngine.isPurePunctOrSfxQuote("哗啦啦"))
        } finally {
            OnnxDialogScriptEngine.setSfxWordsForTest(null)
        }
        assertTrue(OnnxDialogScriptEngine.isFramedSfxQuote("嘴里发出“", "呜呜", "”的声音。"))
        assertTrue(OnnxDialogScriptEngine.isFramedSfxQuote("门口传来“", "滋啦", "”的响声。"))
        assertTrue(OnnxDialogScriptEngine.isFramedSfxQuote("“", "砰", "”的一声。"))
        assertFalse(OnnxDialogScriptEngine.isFramedSfxQuote("杜奕非道：“", "你别走", "”"))
        assertFalse(OnnxDialogScriptEngine.isPurePunctOrSfxQuote("嗯。"))
        assertFalse(OnnxDialogScriptEngine.isPurePunctOrSfxQuote("好。"))
        assertFalse(OnnxDialogScriptEngine.isPurePunctOrSfxQuote("哦！"))

        // 2. 呼语排除（拦截“自己喊自己”，不误伤正常喊别人）
        assertTrue(OnnxDialogScriptEngine.isSelfVocativeMismatch("崔秘书，帮我们照几张相。", "崔子嫣"))
        assertTrue(OnnxDialogScriptEngine.isSelfVocativeMismatch("禹哥，就交给我吧！", "鳌禹"))
        assertTrue(OnnxDialogScriptEngine.isSelfVocativeMismatch("林清寒，等等。", "林清寒"))
        assertFalse(OnnxDialogScriptEngine.isSelfVocativeMismatch("郡主，睡了吗？", "洛青舟"))
        assertFalse(OnnxDialogScriptEngine.isSelfVocativeMismatch("崔秘书，帮我们照几张相。", "任芊芊"))

        // 3. 强显式无冲突身份称谓防止极少数弱模型证据误翻（如 怀庆/临安 类）
        val store = BookCharacterGenderStore()
        store.ingestChapter("book-t", "book-t#0", "公主怀庆微微颔首。")
        store.recordOnnxSpeaker("book-t", "怀庆")
        store.recordGenderEvidence("book-t", "怀庆", GenderScorer.scoreLogits(floatArrayOf(0.5f, 1.2f, 0.2f)))
        assertEquals(CharacterGender.FEMALE, store.listCharacters("book-t").first { it.name == "怀庆" }.gender)
        // 强显式称谓在反向模型共识不足 5 条时保持；基线 + 4 条高置信反向模型证据达到阈值后才尊重模型聚合
        repeat(4) {
            store.recordGenderEvidence("book-t", "怀庆", GenderScorer.scoreLogits(floatArrayOf(-1f, 3f, -3f)))
        }
        assertEquals(CharacterGender.MALE, store.listCharacters("book-t").first { it.name == "怀庆" }.gender)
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
