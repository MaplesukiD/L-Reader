package com.github.maplesukid.lreader.hearbook

import com.github.maplesukid.lreader.hearbook.audio.BookCharacterGenderStore
import com.github.maplesukid.lreader.hearbook.audio.BookRuleDialogScriptEngine
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.DialogRole
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.ScriptPiece
import com.github.maplesukid.lreader.hearbook.audio.DialogWindowPredictor
import com.github.maplesukid.lreader.hearbook.audio.GenerationScheduler
import com.github.maplesukid.lreader.hearbook.audio.HearBookTts
import com.github.maplesukid.lreader.hearbook.audio.SpeakerV5DialogScriptEngine
import com.github.maplesukid.lreader.hearbook.audio.SpeakerV5WindowEncoder
import com.github.maplesukid.lreader.hearbook.audio.WordPieceTokenizer
import com.github.maplesukid.tts.local.OnnxDialogClassifier
import com.github.maplesukid.tts.local.TtsModels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.ln

/**
 * 主角专属离线音色绑定、说话人透传与路由兜底回归测试。
 */
class CharacterVoiceAndRegenerateTest {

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

    private fun buildSingleQuoteWindowOutput(
        window: SpeakerV5WindowEncoder.EncodedWindow,
        spansByIdx: Map<Int, Pair<String?, Float>>,
        corefParents: Map<Int, Int> = emptyMap(),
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
            val p = 0.02f
            typeLogits[i][0] = 0f
            typeLogits[i][1] = ln((p / (1f - p)).toDouble()).toFloat()
            narrProbs[i] = OnnxDialogClassifier.softmaxNarrationProb(typeLogits[i][0], typeLogits[i][1])
            startLogits[i][u1] = 0f
            endLogits[i][u1] = 0f
            val (span, margin) = spansByIdx[i] ?: (null to -5f)
            if (span != null) {
                var bestStartPos = -1
                var bestEndPos = -1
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
                                bestStartPos = pos
                                bestEndPos = endPos
                            }
                        }
                    }
                }
                if (bestStartPos >= 0 && bestEndPos >= bestStartPos) {
                    startLogits[i][bestStartPos] = margin / 2f
                    endLogits[i][bestEndPos] = margin / 2f
                }
            }
            val parent = corefParents[i]
            if (parent != null && parent in 0 until i) {
                corefLogits[i][parent] = 6.0f
                corefLogits[i][i] = 0.0f
            }
        }
        return OnnxDialogClassifier.WindowOutput(typeLogits, narrProbs, startLogits, endLogits, corefLogits)
    }

    @Test
    fun manualVoiceBindingPersistsAcrossReloadAndModelPackUpgrade() {
        val dir = File(System.getProperty("java.io.tmpdir"), "lreader_voice_json_${System.nanoTime()}").apply { mkdirs() }
        try {
            val file = File(dir, BookCharacterGenderStore.CACHE_FILE_NAME)
            val store = BookCharacterGenderStore()
            store.setManualRole("b1", "许七安", DialogRole.MALE)
            assertTrue(store.setManualVoice("b1", "许七安", TtsModels.MALE_EMOTION))
            store.mergeAlias("b1", "许宁宴", "许七安")
            store.markWarmedUp("b1")

            assertTrue(store.hasAnyManualVoice("b1"))
            assertEquals(TtsModels.MALE_EMOTION, store.lookupVoiceModel("b1", "许七安"))
            assertEquals("别名应继承主名专属音色", TtsModels.MALE_EMOTION, store.lookupVoiceModel("b1", "许宁宴"))
            val map = store.resolvedVoiceModelsMap("b1")
            assertEquals(TtsModels.MALE_EMOTION, map["许七安"])
            assertEquals(TtsModels.MALE_EMOTION, map["许宁宴"])
            val listed = store.listCharacters("b1").associateBy { it.name }
            assertEquals(TtsModels.MALE_EMOTION, listed["许七安"]?.voiceModelId)

            store.saveToFile("b1", file)

            // 模拟模型包升级（新指纹）：自动证据被清空，但用户手动专属音色绑定 100% 保留
            val upgraded = BookCharacterGenderStore()
            assertFalse(upgraded.loadFromFile("b1", file, expectedModelPackId = "new_pack_fp_001"))
            assertEquals(TtsModels.MALE_EMOTION, upgraded.lookupVoiceModel("b1", "许七安"))
            assertEquals(TtsModels.MALE_EMOTION, upgraded.lookupVoiceModel("b1", "许宁宴"))
            assertEquals(TtsModels.MALE_EMOTION, upgraded.listCharacters("b1").first { it.name == "许七安" }.voiceModelId)

            // 兼容旧版 v1 JSON（无 manualVoices 字段）
            val legacyFile = File(dir, "legacy_v1.json")
            legacyFile.writeText(
                """{"version":1,"warmedUp":true,"manualOverrides":{"林清寒":"F"}}""",
                Charsets.UTF_8,
            )
            val legacyStore = BookCharacterGenderStore()
            assertTrue(legacyStore.loadFromFile("b_legacy", legacyFile))
            assertFalse(legacyStore.hasAnyManualVoice("b_legacy"))
            assertNull(legacyStore.lookupVoiceModel("b_legacy", "林清寒"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun manualVoiceClearRemoveAndAliasMigrationWorkCleanly() {
        val store = BookCharacterGenderStore()
        assertTrue(store.setManualVoice("b2", "老张", TtsModels.MALE_EMOTION))
        assertEquals(TtsModels.MALE_EMOTION, store.lookupVoiceModel("b2", "老张"))

        // 合并别名时若主名无专属音色，应平滑迁移到主名
        assertTrue(store.mergeAlias("b2", "老张", "张长老"))
        assertEquals(TtsModels.MALE_EMOTION, store.lookupVoiceModel("b2", "张长老"))
        assertEquals(TtsModels.MALE_EMOTION, store.lookupVoiceModel("b2", "老张"))

        // 传入 null 或 SYSTEM 视为清除专属绑定
        assertTrue(store.setManualVoice("b2", "张长老", TtsModels.SYSTEM))
        assertNull(store.lookupVoiceModel("b2", "张长老"))
        assertFalse(store.hasAnyManualVoice("b2"))
        assertFalse("重复清除应返回 false", store.setManualVoice("b2", "张长老", null))

        // 删除角色同时清除其专属音色并屏蔽查询
        assertTrue(store.setManualVoice("b2", "苏晚", TtsModels.FEMALE_YOUNG))
        assertTrue(store.removeCharacter("b2", "苏晚"))
        assertNull(store.lookupVoiceModel("b2", "苏晚"))
    }

    @Test
    fun resolvePieceModelPrefersReadyBoundVoiceAndFallsBackSafely() {
        val routing = HearBookTts.resolveVoiceRouting(
            narrationModel = TtsModels.MALE_YOUNG,
            dialogMaleId = HearBookTts.DIALOG_VOICE_MALE,
            dialogFemaleId = HearBookTts.DIALOG_VOICE_FEMALE,
            isModelReady = { true },
        )
        val boundMap = mapOf("许七安" to TtsModels.MALE_EMOTION)

        val heroPiece = ScriptPiece(0, "“今日我必斩你！”", DialogRole.MALE, speaker = "许七安")
        val otherMalePiece = ScriptPiece(1, "“且慢！”", DialogRole.MALE, speaker = "魏渊")
        val femalePiece = ScriptPiece(2, "“小心！”", DialogRole.FEMALE, speaker = "临安")
        val narrPiece = ScriptPiece(3, "夜风凛冽。", DialogRole.NARRATION, speaker = null)

        // 专属音色已下载：主角走情绪男声，其他男配走沉稳男声，女声走标贝，旁白不变
        assertEquals(
            TtsModels.MALE_EMOTION,
            HearBookTts.resolvePieceModel(heroPiece, routing, { boundMap[it] }, isModelReady = { true }),
        )
        assertEquals(
            TtsModels.MALE_YOUNG,
            HearBookTts.resolvePieceModel(otherMalePiece, routing, { boundMap[it] }, isModelReady = { true }),
        )
        assertEquals(
            TtsModels.FEMALE_YOUNG,
            HearBookTts.resolvePieceModel(femalePiece, routing, { boundMap[it] }, isModelReady = { true }),
        )
        assertEquals(
            TtsModels.MALE_YOUNG,
            HearBookTts.resolvePieceModel(narrPiece, routing, { boundMap[it] }, isModelReady = { true }),
        )

        // 专属音色尚未下载：安全回退到默认男对白音色，不报错不串女声
        assertEquals(
            TtsModels.MALE_YOUNG,
            HearBookTts.resolvePieceModel(
                heroPiece,
                routing,
                { boundMap[it] },
                isModelReady = { it != TtsModels.MALE_EMOTION },
            ),
        )
    }

    @Test
    fun ruleEngineAndJumpBatchingPreserveSpeakerName() {
        val store = BookCharacterGenderStore()
        store.setManualRole("b3", "许七安", DialogRole.MALE)
        store.setManualVoice("b3", "许七安", TtsModels.MALE_EMOTION)
        store.setManualRole("b3", "魏渊", DialogRole.MALE)

        val engine = BookRuleDialogScriptEngine(store, logDecisions = false)
        val sentences = listOf(
            "许七安笑道：“这件事交给我来办，保证办得妥妥当当，绝不让大人失望。”",
            "魏渊点头道：“甚好。”",
        )
        val pieces = engine.parseGroup(
            chapterKey = "b3#0",
            cleanedSentences = sentences,
            maxSegChars = 110,
            multiRoleEnabled = true,
            dualGender = true,
            splitFn = { s, _ -> listOf(s) },
        )
        val heroDialog = pieces.first { "这件事" in it.text }
        val weiDialog = pieces.first { "甚好" in it.text }
        assertEquals("许七安", heroDialog.speaker)
        assertEquals("魏渊", weiDialog.speaker)

        // 极速跳播切分超长对白成首包 + 尾包时必须保留 speaker 与 role
        val batches = GenerationScheduler.packJumpPieceBatches(listOf(heroDialog), leadLimit = 14, tailLimit = 14)
        assertTrue("长对白应被切为多包，实际=${batches.size}", batches.size >= 2)
        for (batch in batches) {
            for (p in batch) {
                assertEquals(DialogRole.MALE, p.role)
                assertEquals("切分后的每个跳播子片都必须保留 speaker", "许七安", p.speaker)
            }
        }
    }

    @Test
    fun speakerV5EnginePropagatesCanonicalSpeakerSkipsPronounsAndHonorsUnknownBoundVoice() {
        val tokenizer = loadRealTokenizer()
        val store = BookCharacterGenderStore()
        store.setManualRole("b4", "许七安", DialogRole.MALE)
        store.setManualVoice("b4", "许七安", TtsModels.MALE_EMOTION)
        // 黑衣人性别待确认（未设男/女），但显式绑定了专属音色
        store.setManualVoice("b4", "黑衣人", TtsModels.MALE_EMOTION)

        val predictor = object : DialogWindowPredictor {
            override fun predictWindow(window: SpeakerV5WindowEncoder.EncodedWindow): OnnxDialogClassifier.WindowOutput =
                buildSingleQuoteWindowOutput(
                    window,
                    spansByIdx = mapOf(
                        0 to ("许七安" to 7.0f),
                        1 to ("他" to 6.5f),
                        2 to ("他" to 6.5f),
                        3 to ("黑衣人" to 7.0f),
                    ),
                    // Q1 与 Q2 同指（pm == 2 满足严格双代词定男声，同时 Fix-2 保证 canonical/speaker 均为 null）
                    corefParents = mapOf(2 to 1),
                )
        }
        val engine = SpeakerV5DialogScriptEngine(tokenizer = tokenizer, predictor = predictor, bookGenderStore = store)
        val sentences = listOf(
            "许七安笑道：“今日阳光真好。”",
            "他沉声道：“先别轻举妄动。”",
            "他又道：“再等片刻再看。”",
            "黑衣人冷声道：“阁下既然来了，何必藏头露尾？”",
        )
        engine.prepareChapter("b4#0", sentences)
        val pieces = engine.parseGroup(
            chapterKey = "b4#0",
            cleanedSentences = sentences,
            maxSegChars = 110,
            multiRoleEnabled = true,
            dualGender = true,
            splitFn = { s, _ -> listOf(s) },
        )

        val q0 = pieces.first { "今日阳光真好" in it.text }
        val q1 = pieces.first { "先别轻举妄动" in it.text }
        val q2 = pieces.first { "再等片刻再看" in it.text }
        val q3 = pieces.first { "何必藏头露尾" in it.text }

        assertEquals(DialogRole.MALE, q0.role)
        assertEquals("许七安", q0.speaker)
        assertEquals(DialogRole.MALE, q1.role)
        assertNull("代词绝不能作为 speaker 传出", q1.speaker)
        assertEquals(DialogRole.MALE, q2.role)
        assertNull("代词绝不能作为 speaker 传出", q2.speaker)
        assertEquals("性别待确认时 role 保守保持 NARRATION", DialogRole.NARRATION, q3.role)
        assertEquals("绑定了专属音色的待确认角色仍应透传 speaker 供专属音色路由", "黑衣人", q3.speaker)
    }
}
