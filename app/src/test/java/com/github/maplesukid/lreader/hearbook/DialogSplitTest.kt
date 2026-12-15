package com.github.maplesukid.lreader.hearbook

import com.github.maplesukid.lreader.hearbook.audio.HearBookTts
import com.github.maplesukid.lreader.hearbook.audio.HearBookTts.Companion.DialogRole
import org.junit.Assert.assertEquals
import org.junit.Test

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
}
