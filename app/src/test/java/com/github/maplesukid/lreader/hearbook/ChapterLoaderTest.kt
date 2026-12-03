package com.github.maplesukid.lreader.hearbook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChapterLoaderTest {

    @Test
    fun sentenceStartsPointAtRealOffsetsAndRoundTrip() {
        val content = "第一句。第二句。\n\n第三句。"
        val parsed = ChapterLoader.parse("第一章", content, 120, 400)

        assertEquals(parsed.sentences.size, parsed.sentenceStarts.size)
        for (i in 1 until parsed.sentenceStarts.size) {
            assertTrue("句首偏移必须递增", parsed.sentenceStarts[i - 1] <= parsed.sentenceStarts[i])
        }
        // 每个偏移都能在原文里找到对应句子的开头
        for (i in parsed.sentences.indices) {
            assertTrue(
                "第 $i 句偏移越界",
                parsed.sentenceStarts[i] in 0..content.length
            )
            assertTrue(
                "第 $i 句偏移没有落在句首",
                content.startsWith(parsed.sentences[i], parsed.sentenceStarts[i])
            )
        }
    }

    @Test
    fun sentenceIndexAtMapsOffsetBackToSentence() {
        val parsed = ChapterLoader.parse("", "甲。乙。丙。", 120, 400)
        assertEquals(0, ChapterLoader.sentenceIndexAt(parsed.sentenceStarts, 0))
        assertEquals(1, ChapterLoader.sentenceIndexAt(parsed.sentenceStarts, parsed.sentenceStarts[1]))
        assertEquals(2, ChapterLoader.sentenceIndexAt(parsed.sentenceStarts, parsed.sentenceStarts[2] + 1))
        // 越界夹到首/末句，不能抛
        assertEquals(0, ChapterLoader.sentenceIndexAt(parsed.sentenceStarts, -10))
        assertEquals(2, ChapterLoader.sentenceIndexAt(parsed.sentenceStarts, 99999))
        assertEquals(0, ChapterLoader.sentenceIndexAt(IntArray(0), 5))
    }

    @Test
    fun signatureChangesWithSampleRate() {
        val base = HearBookRepository.signature(
            modelId = "melo", voiceId = 0, dialogVoiceId = -1,
            sampleRate = 24000, firstSize = 120, restSize = 400, skipBrackets = true,
        )
        val other = HearBookRepository.signature(
            modelId = "melo", voiceId = 0, dialogVoiceId = -1,
            sampleRate = 44100, firstSize = 120, restSize = 400, skipBrackets = true,
        )
        assertNotEquals("采样率必须进签名，否则换引擎会放出错误音高的旧缓存", base, other)
        // 同样输入必须稳定，缓存才能命中
        assertEquals(
            base,
            HearBookRepository.signature(
                modelId = "melo", voiceId = 0, dialogVoiceId = -1,
                sampleRate = 24000, firstSize = 120, restSize = 400, skipBrackets = true,
            )
        )
    }
}
