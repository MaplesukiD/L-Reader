package com.github.maplesukid.lreader.hearbook

import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.DialogRole
import com.github.maplesukid.lreader.hearbook.audio.HearBookTts
import com.github.maplesukid.tts.local.TtsModels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class DialogSplitTest {

    @Test
    fun shortTermQuotesStayNarration() {
        val spans = HearBookTts.splitDialogSpans("他终于突破到了“筑基期”，并激活了“系统”面板。")
        assertEquals(1, spans.size)
        assertEquals(DialogRole.NARRATION, spans[0].role)
    }

    @Test
    fun nonSpeechPrefixQuotesStayNarration() {
        val spans = HearBookTts.splitDialogSpans("石碑上刻着“凡入此门者，须先斩心魔。”")
        assertEquals(1, spans.size)
        assertEquals(DialogRole.NARRATION, spans[0].role)
    }

    @Test
    fun femaleCueAssignsFemaleRole() {
        val spans = HearBookTts.splitDialogSpans("少女轻笑一声：“师兄，我们该出发了。”")
        assertEquals(2, spans.size)
        assertEquals(DialogRole.NARRATION, spans[0].role)
        assertEquals(DialogRole.FEMALE, spans[1].role)
    }

    @Test
    fun maleCueAssignsMaleRole() {
        val spans = HearBookTts.splitDialogSpans("“走吧，再不走就晚了。”他沉声说道。")
        assertEquals(2, spans.size)
        assertEquals(DialogRole.MALE, spans[0].role)
        assertEquals(DialogRole.NARRATION, spans[1].role)
    }

    @Test
    fun prevContextFallbackAssignsFemale() {
        val spans = HearBookTts.splitDialogSpans(
            text = "“你真的决定要一个人去吗？”",
            prevContext = "她微微皱眉，转过头看向窗外。",
        )
        assertEquals(1, spans.size)
        assertEquals(DialogRole.FEMALE, spans[0].role)
    }

    @Test
    fun ambiguousSpeakerFallsBackToDefaultMale() {
        val spans = HearBookTts.splitDialogSpans("林动冷笑一声：“今日便让你见识一下！”")
        assertEquals(2, spans.size)
        assertEquals(DialogRole.NARRATION, spans[0].role)
        assertEquals(DialogRole.MALE, spans[1].role)
    }

    @Test
    fun crossSentenceUnclosedQuotePreservesRole() {
        val pieces = DialogScriptParser.parseGroup(
            cleanedSentences = listOf(
                "她冷冷说道：“从今天起，这笔账我们一笔勾销。",
                "以后桥归桥，路归路，谁也不欠谁。”",
            ),
            maxSegChars = 110,
            multiRoleEnabled = true,
            dualGender = true,
            splitFn = { s, _ -> listOf(s) },
        )
        assertEquals(3, pieces.size)
        assertEquals(DialogRole.NARRATION, pieces[0].role)
        assertEquals(DialogRole.FEMALE, pieces[1].role)
        assertEquals(DialogRole.FEMALE, pieces[2].role)
        assertEquals(1, pieces[2].sentenceIndex)
    }

    @Test
    fun longDialogSplitKeepsRoleOnEveryChunk() {
        val longQuote = "她轻声道：“" + "这是一段非常非常长的对白内容，用来测试超过单次合成字数上限时不会丢失角色。".repeat(3) + "”"
        val pieces = DialogScriptParser.parseGroup(
            cleanedSentences = listOf(longQuote),
            maxSegChars = 40,
            multiRoleEnabled = true,
            dualGender = true,
            splitFn = { s, max -> s.chunked(max) },
        )
        assertEquals(DialogRole.NARRATION, pieces.first().role)
        val dialogPieces = pieces.drop(1)
        assertTrue(dialogPieces.size >= 3)
        assertTrue(dialogPieces.all { it.role == DialogRole.FEMALE })
    }

    @Test
    fun consecutivePureQuotesAlternateWhenBothGendersInScene() {
        val pieces = DialogScriptParser.parseGroup(
            cleanedSentences = listOf(
                "他推门走进屋里，她笑道：“你来啦，等你好久了。”",
                "“嗯，路上有点堵车。”",
                "“那赶紧进来喝口热茶吧。”",
            ),
            maxSegChars = 110,
            multiRoleEnabled = true,
            dualGender = true,
            splitFn = { s, _ -> listOf(s) },
        )
        val dialogRoles = pieces.filter { it.role != DialogRole.NARRATION }.map { it.role }
        assertEquals(listOf(DialogRole.FEMALE, DialogRole.MALE, DialogRole.FEMALE), dialogRoles)
    }

    @Test
    fun twoMalesPureQuotesNeverFlipToFemale() {
        val pieces = DialogScriptParser.parseGroup(
            cleanedSentences = listOf(
                "他冷哼一声：“今日你休想离开！”",
                "“哼，就凭你也敢拦我？”",
                "“少废话，看剑！”",
            ),
            maxSegChars = 110,
            multiRoleEnabled = true,
            dualGender = true,
            splitFn = { s, _ -> listOf(s) },
        )
        val dialogRoles = pieces.filter { it.role != DialogRole.NARRATION }.map { it.role }
        assertEquals(listOf(DialogRole.MALE, DialogRole.MALE, DialogRole.MALE), dialogRoles)
    }

    @Test
    fun chapterNameGenderMemoryResolvesSubsequentDialog() {
        val pieces = DialogScriptParser.parseGroup(
            cleanedSentences = listOf(
                "少女苏婉儿缓步走来，目光清冷。",
                "众人皆不敢出声。",
                "苏婉儿道：“今日之事，到此为止。”",
            ),
            maxSegChars = 110,
            multiRoleEnabled = true,
            dualGender = true,
            splitFn = { s, _ -> listOf(s) },
        )
        val dialogRoles = pieces.filter { it.role != DialogRole.NARRATION }.map { it.role }
        assertEquals(listOf(DialogRole.FEMALE), dialogRoles)
    }

    @Test
    fun sceneResetClearsActiveRolesAfterNarration() {
        val pieces = DialogScriptParser.parseGroup(
            cleanedSentences = listOf(
                "他与她并肩而立，她轻声道：“前面有埋伏。”",
                "夜色渐深，山风呼啸。",
                "远处传来一阵急促的马蹄声。",
                "树林中忽然闪出两道黑影。",
                "一名大汉喝道：“站住，什么人！”",
                "“过路的，别挡道。”",
            ),
            maxSegChars = 110,
            multiRoleEnabled = true,
            dualGender = true,
            splitFn = { s, _ -> listOf(s) },
        )
        val dialogRoles = pieces.filter { it.role != DialogRole.NARRATION }.map { it.role }
        assertEquals(listOf(DialogRole.FEMALE, DialogRole.MALE, DialogRole.MALE), dialogRoles)
    }

    @Test
    fun cleanSegmentForSpeakStripsQuotesAndTrailingColon() {
        assertEquals("今日天气真好。", HearBookTts.cleanSegmentForSpeak("“今日天气真好。”", DialogRole.MALE))
        assertEquals("陈平安笑道", HearBookTts.cleanSegmentForSpeak("陈平安笑道：", DialogRole.NARRATION))
    }

    @Test
    fun resamplePcmConverts16kTo22kAccurately() {
        val src = FloatArray(1600) { i -> kotlin.math.sin(2.0 * kotlin.math.PI * 440.0 * i / 16000.0).toFloat() }
        val dst = HearBookTts.resamplePcm(src, 16000, 22050)
        assertEquals(2205, dst.size)
        assertTrue(dst.maxOf { kotlin.math.abs(it) } in 0.9f..1.01f)
    }

    @Test
    fun rmsNormalizationBalancesQuietAndLoudChunks() {
        val quiet = FloatArray(1000) { 0.04f }
        val loud = FloatArray(1000) { 0.50f }
        HearBookTts.normalizeChunkRms(listOf(quiet), targetRms = 0.13f)
        HearBookTts.normalizeChunkRms(listOf(loud), targetRms = 0.13f)
        val rmsQuiet = sqrt(quiet.map { it * it }.average()).toFloat()
        val rmsLoud = sqrt(loud.map { it * it }.average()).toFloat()
        assertTrue("quiet rms=$rmsQuiet should rise", rmsQuiet > 0.07f)
        assertTrue("loud rms=$rmsLoud should drop", rmsLoud < 0.25f)
    }

    @Test
    fun roleVoiceRoutingNeverFallsBackMaleDialogToFemaleVoiceWhenMaleMatchesNarration() {
        // 复现真机线上场景：旁白=超文男声，男对白=超文男声（同旁白），女对白=标贝女声
        // 既往 Bug 会因为 maleDlgModel == null 而把 DialogRole.MALE 串路由到 femaleDlgModel（标贝女声）！
        val r = HearBookTts.resolveVoiceRouting(
            narrationModel = TtsModels.MALE_YOUNG,
            dialogMaleId = HearBookTts.DIALOG_VOICE_MALE,
            dialogFemaleId = HearBookTts.DIALOG_VOICE_FEMALE,
            isModelReady = { true },
        )
        assertEquals(TtsModels.MALE_YOUNG, r.modelFor(DialogRole.NARRATION))
        assertEquals("男对白与旁白同模型时，MALE 必须走男声旁白模型，绝不能借用标贝女声", TtsModels.MALE_YOUNG, r.modelFor(DialogRole.MALE))
        assertEquals(TtsModels.FEMALE_YOUNG, r.modelFor(DialogRole.FEMALE))
        assertNull(r.extraMaleModel)
        assertEquals(TtsModels.FEMALE_YOUNG, r.extraFemaleModel)
        assertTrue(r.multiRoleEnabled)
        assertTrue("男对白=男声、女对白=女声，dualGender 必须为 true", r.dualGender)

        // 对称场景：旁白=标贝女声，女对白=标贝女声（同旁白），男对白=超文男声
        val rSym = HearBookTts.resolveVoiceRouting(
            narrationModel = TtsModels.FEMALE_YOUNG,
            dialogMaleId = HearBookTts.DIALOG_VOICE_MALE,
            dialogFemaleId = HearBookTts.DIALOG_VOICE_FEMALE,
            isModelReady = { true },
        )
        assertEquals(TtsModels.MALE_YOUNG, rSym.modelFor(DialogRole.MALE))
        assertEquals("女对白与旁白同模型时，FEMALE 必须走女声旁白模型，绝不能借用男声", TtsModels.FEMALE_YOUNG, rSym.modelFor(DialogRole.FEMALE))
        assertTrue(rSym.dualGender)

        // 三音色独立场景：旁白=超文男声，男对白=凡尘男声，女对白=标贝女声
        val rTri = HearBookTts.resolveVoiceRouting(
            narrationModel = TtsModels.MALE_YOUNG,
            dialogMaleId = HearBookTts.DIALOG_VOICE_MALE_EMOTION,
            dialogFemaleId = HearBookTts.DIALOG_VOICE_FEMALE,
            isModelReady = { true },
        )
        assertEquals(TtsModels.MALE_YOUNG, rTri.modelFor(DialogRole.NARRATION))
        assertEquals(TtsModels.MALE_EMOTION, rTri.modelFor(DialogRole.MALE))
        assertEquals(TtsModels.FEMALE_YOUNG, rTri.modelFor(DialogRole.FEMALE))
        assertTrue(rTri.multiRoleEnabled)
        assertTrue(rTri.dualGender)

        // 单音色（对白全同旁白）
        val rOff = HearBookTts.resolveVoiceRouting(
            narrationModel = TtsModels.MALE_YOUNG,
            dialogMaleId = HearBookTts.DIALOG_VOICE_OFF,
            dialogFemaleId = HearBookTts.DIALOG_VOICE_OFF,
            isModelReady = { true },
        )
        assertFalse(rOff.multiRoleEnabled)
        assertFalse(rOff.dualGender)
    }
}
