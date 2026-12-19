package com.github.maplesukid.lreader.hearbook

import com.github.maplesukid.lreader.hearbook.audio.BookCharacterGenderStore
import com.github.maplesukid.lreader.hearbook.audio.CharacterGender
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.DialogRole
import com.github.maplesukid.lreader.hearbook.audio.DialogSpeakerPredictor
import com.github.maplesukid.lreader.hearbook.audio.NerChunkTokenizer
import com.github.maplesukid.lreader.hearbook.audio.OnnxDialogScriptEngine
import com.github.maplesukid.tts.local.DialogClassifierStorage
import com.github.maplesukid.tts.local.TtsModels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CharacterTableV5Test {

    @Test
    fun v5JsonRoundTripAndLosslessMigrationFromV4Tsv() {
        val dir = createTempDir(prefix = "lreader_v5_mig_")
        try {
            val legacyTsv = File(dir, BookCharacterGenderStore.CACHE_FILE_NAME)
            legacyTsv.writeText(
                """
                #lreader_char_gender_v4
                #warmedUp=1
                #scanned=book-m#0
                #override=林青	F
                #ignored=王芳
                #speaker=陈旧	5
                陈旧	3	0	0
                """.trimIndent() + "\n",
                Charsets.UTF_8,
            )
            val v5File = File(dir, BookCharacterGenderStore.CACHE_FILE_V5_NAME)

            val store = BookCharacterGenderStore(strictV5Gender = true)
            val hit = store.loadFromFile("book-m", v5File)
            assertFalse("首次从旧 v4 迁移应返回 false 触发重新扫描", hit)
            assertEquals("手动更正必须完整保留", DialogRole.FEMALE, store.lookupRole("book-m", "林青"))
            assertNull("旧 v4 自动脏票数必须被丢弃", store.lookupRole("book-m", "陈旧"))

            // 写入 M1 数据与手动别名并持久化为 v5 JSON
            store.recordM1ChapterEntities(
                bookId = "book-m",
                chapterIndex = 0,
                entities = listOf(
                    NerChunkTokenizer.BioSpan("克里斯蒂娜", "克里斯蒂娜", 0, 5, 0.94f, 5),
                ),
            )
            store.recordOnnxSpeaker("book-m", "克里斯蒂娜")
            store.mergeAlias("book-m", "蒂娜", "克里斯蒂娜")
            store.markWarmedUp("book-m")
            store.saveToFile("book-m", v5File)
            assertTrue(v5File.isFile)

            val reloaded = BookCharacterGenderStore(strictV5Gender = true)
            assertTrue("加载 v5 JSON 应命中 warmedUp=true", reloaded.loadFromFile("book-m", v5File))
            assertEquals(DialogRole.FEMALE, reloaded.lookupRole("book-m", "林青"))
            assertTrue(reloaded.isM1ChapterScanned("book-m", 0))
            val names = reloaded.listCharacters("book-m").map { it.name }.toSet()
            assertTrue("外文名应从 v5 JSON 完整恢复", "克里斯蒂娜" in names)
            assertFalse("屏蔽项不得恢复", "王芳" in names)
            val entry = reloaded.listCharacters("book-m").first { it.name == "克里斯蒂娜" }
            assertEquals(listOf("蒂娜"), entry.aliases)
            assertEquals(CharacterGender.UNKNOWN, entry.gender)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun strictV5GenderRequiresProofAndDemotesConflictToUnknown() {
        val store = BookCharacterGenderStore(strictV5Gender = true)
        val text = """
            少女林清寒微微一笑，她轻轻点头。
            少女许薇路过窗边。
            周晓晓微微一笑，她轻轻点头。
            苏晚微笑道，她点点头。苏晚转身走了，她叹了口气。
            陈野说道：“走吧。”
            林冷笑道：“老子不怕。”林冷低声道：“本姑娘不怕。”
        """.trimIndent()
        store.ingestChapter("book-strict", "book-strict#0", text)
        store.recordOnnxSpeaker("book-strict", "林清寒")
        store.recordOnnxSpeaker("book-strict", "周晓晓")
        store.recordOnnxSpeaker("book-strict", "苏晚")
        store.recordOnnxSpeaker("book-strict", "陈野")
        store.recordOnnxSpeaker("book-strict", "林冷")

        val listed = store.listCharacters("book-strict").associateBy { it.name }
        assertEquals("显式称谓 少女 且已开口应判女", CharacterGender.FEMALE, listed["林清寒"]?.gender)
        assertFalse("仅出现在叙述句、从未开口的路人绝不能混入角色页", "许薇" in listed)
        assertEquals("单条主语位 她 不足 2 条，应诚实标待确认", CharacterGender.UNKNOWN, listed["周晓晓"]?.gender)
        assertEquals("2 条主语位 她 且零冲突应判女", CharacterGender.FEMALE, listed["苏晚"]?.gender)
        assertEquals("无性别证据的说话人应标待确认", CharacterGender.UNKNOWN, listed["陈野"]?.gender)
        assertEquals("正反自称冲突必须降回待确认", CharacterGender.UNKNOWN, listed["林冷"]?.gender)
        assertTrue("林冷应标记 hasConflict=true", listed["林冷"]?.hasConflict == true)

        // 播放口径：UNKNOWN 必须保守回退 MALE 且标记 unknown_default_male
        val res = store.resolveSpeakerWithTrace("book-strict", "陈野")
        assertEquals(DialogRole.MALE, res.role)
        assertEquals("unknown_default_male", res.source)

        // 手动指定应覆盖冲突
        store.setManualRole("book-strict", "林冷", DialogRole.MALE)
        val afterManual = store.listCharacters("book-strict").associateBy { it.name }
        assertEquals(CharacterGender.MALE, afterManual["林冷"]?.gender)
        assertFalse(afterManual["林冷"]?.hasConflict == true)
    }

    @Test
    fun m1TieredIntersectionAndWhitelistFreeReverseFeedWork() {
        val store = BookCharacterGenderStore(strictV5Gender = true)
        store.recordM1ChapterEntities(
            bookId = "book-m1",
            chapterIndex = 0,
            entities = listOf(
                NerChunkTokenizer.BioSpan("亚历山大", "亚历山大", 0, 4, 0.87f, 4), // 高频 >=2 允许 0.85
                NerChunkTokenizer.BioSpan("冷星河", "冷星河", 10, 13, 0.87f, 3), // 仅发言 1 次不足 0.90，应拦截
                NerChunkTokenizer.BioSpan("方明月", "方明月", 20, 23, 0.92f, 3), // 发言 1 次 >=0.90，应收录
                NerChunkTokenizer.BioSpan("未发言路人", "未发言路人", 30, 35, 0.95f, 5), // 仅 1 章且未发言
            ),
        )
        store.recordM1ChapterEntities(
            bookId = "book-m1",
            chapterIndex = 1,
            entities = listOf(
                NerChunkTokenizer.BioSpan("未发言路人", "未发言路人", 0, 5, 0.95f, 5), // 跨 2 章 >=0.90
            ),
        )
        // M1 启用后，反向补链不走 COMMON_SURNAMES 白名单
        store.recordOnnxSpeaker("book-m1", "亚历山大")
        store.recordOnnxSpeaker("book-m1", "亚历山大")
        store.recordOnnxSpeaker("book-m1", "冷星河")
        store.recordOnnxSpeaker("book-m1", "方明月")

        val defaultNames = store.listCharacters("book-m1", includeUnspoken = false).map { it.name }.toSet()
        assertTrue("高频档 0.87 >= 0.85 应入表", "亚历山大" in defaultNames)
        assertTrue("单次档 0.92 >= 0.90 应入表", "方明月" in defaultNames)
        assertFalse("单次档 0.87 < 0.90 不得入表", "冷星河" in defaultNames)
        assertFalse("默认不展示未发言角色", "未发言路人" in defaultNames)

        val allNames = store.listCharacters("book-m1", includeUnspoken = true).map { it.name }.toSet()
        assertTrue("开启含未发言时应展示跨 >=2 章高置信 M1 实体", "未发言路人" in allNames)
    }

    @Test
    fun aliasClusteringRespectsUniquenessGenderAndCannotLink() {
        val store = BookCharacterGenderStore(strictV5Gender = true)
        // 场景 1：唯一候选“褚澈” → “阿澈”自动归并；同句禁并时禁止归并
        store.recordM1ChapterEntities(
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

        // 手动拆分后写入禁并集，不再自动归并
        assertTrue(store.splitAlias("book-a1", "阿澈"))
        val splitMap = store.listCharacters("book-a1").associateBy { it.name }
        assertTrue("拆分后阿澈应独立存在", "阿澈" in splitMap && "褚澈" in splitMap)

        // 场景 2：林澈 与 褚澈 共存时，阿澈 候选不唯一，严禁误并
        store.recordM1ChapterEntities(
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
    fun stage1Threshold040Vs050FlipsBorderlineQuoteAndManualOverrideTakesEffect() {
        val store = BookCharacterGenderStore(strictV5Gender = true)
        store.recordM1ChapterEntities(
            bookId = "book-th",
            chapterIndex = 0,
            entities = listOf(NerChunkTokenizer.BioSpan("苏晚", "苏晚", 0, 2, 0.95f, 2)),
        )
        val borderlinePredictor = object : DialogSpeakerPredictor {
            override fun predict(prevCtx: String, quote: String, nextCtx: String) =
                DialogSpeakerPredictor.Prediction(
                    narrationProb = 0.45f,
                    speakerSpan = "苏晚",
                    spanMargin = 3.2f,
                )
        }
        val stdEngine = OnnxDialogScriptEngine(
            predictor = borderlinePredictor,
            bookGenderStore = store,
            narrationThreshold = OnnxDialogScriptEngine.DEFAULT_NARRATION_THRESHOLD,
            engineTag = "Stage1.0",
        )
        val expEngine = OnnxDialogScriptEngine(
            predictor = borderlinePredictor,
            bookGenderStore = store,
            narrationThreshold = OnnxDialogScriptEngine.STAGE1_V2_NARRATION_THRESHOLD,
            engineTag = "Stage1v2",
        )
        val raw = "苏晚轻声道：“这里很安静。”"
        stdEngine.prepareChapter("book-th#0", listOf(raw), raw)
        expEngine.prepareChapter("book-th#0", listOf(raw), raw)

        val stdPieces = stdEngine.parseGroup("book-th#0", listOf(raw), 110, true, true) { t, _ -> listOf(t) }
        val expPieces = expEngine.parseGroup("book-th#0", listOf(raw), 110, true, true) { t, _ -> listOf(t) }
        assertEquals("标准版 th=0.50 下 0.45 应判对白且 UNKNOWN 回退男声", DialogRole.MALE, stdPieces.first { it.text.contains("这里很安静") }.role)
        assertEquals("实验版 th=0.40 下 0.45 应判旁白", DialogRole.NARRATION, expPieces.first { it.text.contains("这里很安静") }.role)

        // 手动更正 + 清理缓存后，新解析必须立即生效为 FEMALE
        val dialogPredictor = object : DialogSpeakerPredictor {
            override fun predict(prevCtx: String, quote: String, nextCtx: String) =
                DialogSpeakerPredictor.Prediction(
                    narrationProb = 0.05f,
                    speakerSpan = "苏晚",
                    spanMargin = 4.0f,
                )
        }
        val liveEngine = OnnxDialogScriptEngine(
            predictor = dialogPredictor,
            bookGenderStore = store,
            narrationThreshold = OnnxDialogScriptEngine.DEFAULT_NARRATION_THRESHOLD,
            engineTag = "Stage1.0",
        )
        liveEngine.prepareChapter("book-th#1", listOf(raw), raw)
        assertEquals(DialogRole.MALE, liveEngine.parseGroup("book-th#1", listOf(raw), 110, true, true) { t, _ -> listOf(t) }.first { it.text.contains("这里很安静") }.role)

        store.setManualRole("book-th", "苏晚", DialogRole.FEMALE)
        liveEngine.invalidateBookCache("book-th")
        liveEngine.prepareChapter("book-th#1", listOf(raw), raw)
        assertEquals(DialogRole.FEMALE, liveEngine.parseGroup("book-th#1", listOf(raw), 110, true, true) { t, _ -> listOf(t) }.first { it.text.contains("这里很安静") }.role)
    }

    @Test
    fun modelFilesDeleteInIsolationWithoutTouchingPeers() {
        val dir = createTempDir(prefix = "lreader_iso_")
        try {
            val vocab = File(dir, DialogClassifierStorage.VOCAB_FILE).apply { writeText("v") }
            val v1 = File(dir, DialogClassifierStorage.ONNX_FILE).apply { writeText("1") }
            val v2 = File(dir, DialogClassifierStorage.STAGE1_V2_FILE).apply { writeText("2") }
            val m1 = File(dir, DialogClassifierStorage.M1_NER_FILE).apply { writeText("m") }

            assertTrue(DialogClassifierStorage.deleteOnlyFile(v1))
            assertFalse(v1.exists())
            assertTrue("删标准版不得误删词表", vocab.exists())
            assertTrue("删标准版不得误删实验版", v2.exists())
            assertTrue("删标准版不得误删角色名增强", m1.exists())

            assertTrue(DialogClassifierStorage.deleteOnlyFile(m1))
            assertFalse(m1.exists())
            assertTrue("删角色名增强不得误删实验版", v2.exists())
            assertTrue("删角色名增强不得误删词表", vocab.exists())

            assertTrue(DialogClassifierStorage.deleteOnlyFile(v2))
            assertFalse(v2.exists())
            assertTrue("删实验版不得误删词表", vocab.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun regexCountsDoNotPolluteM1OrLowerThresholdAndUnknownRoleIsNull() {
        val store = BookCharacterGenderStore(strictV5Gender = true)
        store.recordM1ChapterEntities(
            bookId = "book-sep",
            chapterIndex = 0,
            entities = listOf(
                NerChunkTokenizer.BioSpan("冷星河", "冷星河", 0, 3, 0.87f, 3),
            ),
        )
        // 旧正则误切出 陈野愣 / 松垮，且为 冷星河 凑出 >=2 次正则说话记录
        store.ingestChapter(
            bookId = "book-sep",
            chapterKey = "book-sep#0",
            rawText = """
                陈野愣了一下，说道：“走吧。”
                松垮说道：“嗯。”
                冷星河说道：“来。”
                冷星河问道：“去吗？”
            """.trimIndent(),
        )
        val afterRegexOnly = store.listCharacters("book-sep").associateBy { it.name }
        assertFalse("M1 启用后正则脏词 陈野愣 不得经后门入表", "陈野愣" in afterRegexOnly)
        assertFalse("M1 启用后正则脏词 松垮 不得经后门入表", "松垮" in afterRegexOnly)
        assertFalse("正则说话次数不得让 冷星河 入表", "冷星河" in afterRegexOnly)

        // 仅 1 次真实 ONNX 说话：正则次数不得把门槛从 0.90 降到 0.85
        store.recordOnnxSpeaker("book-sep", "冷星河")
        assertFalse("onnxSc==1 且 maxAvgProb=0.87<0.90 时仍不得入表", store.listCharacters("book-sep").any { it.name == "冷星河" })

        // 第 2 次真实 ONNX 说话后才满足 0.85 档；speakerCount 只算 ONNX 2 次，且 UNKNOWN 的 role 必须为 null
        store.recordOnnxSpeaker("book-sep", "冷星河")
        store.recordOnnxSpeaker("book-sep", "克里斯")
        val listed = store.listCharacters("book-sep").associateBy { it.name }
        val leng = listed["冷星河"]
        assertTrue(leng != null)
        assertEquals(2, leng?.speakerCount)
        assertEquals("m1", leng?.source)
        assertEquals(CharacterGender.UNKNOWN, leng?.gender)
        assertNull("UNKNOWN 角色数据层不得被压成 DialogRole.MALE", leng?.role)

        val chris = listed["克里斯"]
        assertTrue(chris != null)
        assertEquals("onnx", chris?.source)
        assertEquals(CharacterGender.UNKNOWN, chris?.gender)
        assertNull(chris?.role)

        // 播放出口才做 UNKNOWN -> MALE 回退
        val res = store.resolveSpeakerWithTrace("book-sep", "冷星河")
        assertEquals(DialogRole.MALE, res.role)
        assertEquals("unknown_default_male", res.source)
    }

    @Test
    fun legacyMixedV5JsonMigrationPreservesManualDataAndDropsMixedCounts() {
        val dir = createTempDir(prefix = "lreader_v5_to_v6_")
        try {
            val file = File(dir, BookCharacterGenderStore.CACHE_FILE_V5_NAME)
            file.writeText(
                """
                {"version":5,"warmedUp":true,"m1ScannedChapters":[0],"speakerCounts":{"陈野愣":3},"m1Entities":{"陈野":{"maxAvgProb":0.95,"mentionCount":10,"chapters":[0]}},"manualOverrides":{"苏曼":"F"},"ignoredNames":["松垮"],"manualAliases":{"蒂娜":"克里斯蒂娜"},"cannotLink":[["林澈","褚澈"]]}
                """.trimIndent(),
                Charsets.UTF_8,
            )
            val store = BookCharacterGenderStore(strictV5Gender = true)
            assertFalse("旧混表 version=5 应返回 false 触发干净重扫", store.loadFromFile("book-v5m", file))
            assertEquals(DialogRole.FEMALE, store.lookupRole("book-v5m", "苏曼"))
            assertFalse("旧混表脏自动统计不得保留", store.listCharacters("book-v5m").any { it.name == "陈野愣" })
            assertEquals(0, store.m1ScannedChapterCount("book-v5m"))
        } finally {
            dir.deleteRecursively()
        }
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
