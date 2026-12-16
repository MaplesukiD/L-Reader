package com.github.maplesukid.lreader.hearbook

import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.DialogRole
import com.github.maplesukid.lreader.hearbook.audio.HearBookTts
import org.junit.Assert.assertEquals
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
    fun consecutivePureQuotesAlternateSpeakers() {
        val pieces = DialogScriptParser.parseGroup(
            cleanedSentences = listOf(
                "她笑道：“你来啦，等你好久了。”",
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
}
