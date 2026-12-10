package com.github.maplesukid.lreader.hearbook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.github.maplesukid.lreader.hearbook.data.ChapterLoader
import com.github.maplesukid.lreader.hearbook.data.HearBookRepository
import com.github.maplesukid.lreader.hearbook.data.ReplaceRule
import com.github.maplesukid.lreader.hearbook.data.TxtParser
import com.github.maplesukid.lreader.hearbook.ui.highlightTitle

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
    fun parseAppliesRulesBeforeSplitting() {
        val content = "第一句。\n广告行删掉\n第二句。"
        val dropAd = ReplaceRule(name = "删广告", pattern = "广告行删掉\n?", replacement = "", sort = 0)
        val ruled = ChapterLoader.parse("第一章", content, 120, 400, listOf(dropAd))
        assertEquals(listOf("第一句。", "第二句。"), ruled.sentences)
        // 无规则时原文保留
        val plain = ChapterLoader.parse("第一章", content, 120, 400)
        assertEquals(3, plain.sentences.size)
    }

    @Test
    fun rulesVersionSeparatesBuckets() {
        val base = HearBookRepository.signature(
            modelId = "melo", voiceId = 0, dialogVoiceId = -1,
            firstSize = 120, restSize = 400, skipBrackets = true,
        )
        val other = HearBookRepository.signature(
            modelId = "melo", voiceId = 0, dialogVoiceId = -1,
            firstSize = 120, restSize = 400, skipBrackets = true,
            rulesV = "ab12cd34",
        )
        // 无规则默认 "0"，规则一变就换桶，旧音频不串味
        assertTrue(HearBookRepository.bucketFor(base).endsWith("_wr0"))
        assertTrue(HearBookRepository.bucketFor(other).endsWith("_wrab12cd34"))
        assertTrue(HearBookRepository.bucketFor(base) != HearBookRepository.bucketFor(other))
    }

    @Test
    fun highlightTitleMarksFirstMatch() {
        val span = androidx.compose.ui.text.SpanStyle()
        // 空查询/无命中：原样返回
        assertEquals("第一章 启程", highlightTitle("第一章 启程", "", span).text)
        assertEquals("第一章 启程", highlightTitle("第一章 启程", "第二", span).text)
        // 命中第一处：文本不变（样式由调用方画）
        val hit = highlightTitle("第一章 启程再出发", "启程", span)
        assertEquals("第一章 启程再出发", hit.text)
        assertEquals(1, hit.spanStyles.size)
        assertEquals(4, hit.spanStyles[0].start)
        assertEquals(6, hit.spanStyles[0].end)
    }

    @Test
    fun parseVolumeFindsVolumeHeaders() {
        val v = TxtParser.parseVolume("第一卷 星辰大海")
        assertEquals("第一卷", v?.name)
        assertEquals("星辰大海", v?.rest)
        val pure = TxtParser.parseVolume("第十二部")
        assertEquals("第十二部", pure?.name)
        assertEquals("", pure?.rest)
        // 超长行不认（正文误伤）：调用方还要看 rest 是不是章节标题才认卷
        assertEquals(null, TxtParser.parseVolume("第一卷烟抽完了真的很呛人啊今天的天气也不太好而且后面还有很长很长很长很长很长很长很长很长很长"))
        assertEquals(null, TxtParser.parseVolume("第一章 启程"))
        assertEquals(null, TxtParser.parseVolume(""))
        // 短行即使像正文也只做字面拆分，认不认卷由调用方按 rest 决定
        val fuzzy = TxtParser.parseVolume("第一卷烟")
        assertEquals("第一卷", fuzzy?.name)
        assertEquals("烟", fuzzy?.rest)
        // 英文卷
        val en = TxtParser.parseVolume("Volume III The Return")
        assertEquals("Volume III", en?.name)
        assertEquals("The Return", en?.rest)
    }

    @Test
    fun splitChaptersGroupsByVolume() {
        val text = "第一卷 星尘\n\n第一章 启程\n内容一\n\n第二章 再会\n内容二\n\n第二卷 月海\n\n第三章 归来\n内容三\n"
        val chapters = TxtParser.splitChapters(text)
        assertEquals(3, chapters.size)
        assertEquals("第一卷", chapters[0].volume)
        assertEquals("第一卷", chapters[1].volume)
        assertEquals("第二卷", chapters[2].volume)
        assertEquals("第一章 启程", chapters[0].title)
    }

    @Test
    fun bucketNameSeparatesVoices() {
        fun sig(voice: Int, dialog: Int): String = HearBookRepository.signature(
            modelId = "kokoro", voiceId = voice, dialogVoiceId = dialog,
            firstSize = 120, restSize = 400, skipBrackets = true,
        )
        val a = HearBookRepository.bucketFor(sig(0, -1))
        val b = HearBookRepository.bucketFor(sig(1, -1))
        val c = HearBookRepository.bucketFor(sig(0, 5))
        // 同一配置稳定，不同音色/对白音色分桶
        assertEquals(a, HearBookRepository.bucketFor(sig(0, -1)))
        assertTrue(a != b)
        assertTrue(a != c)
        assertTrue(a.startsWith("Mp"))
    }

    @Test
    fun bucketNameRejectsGarbage() {
        assertEquals("MpUnknown", HearBookRepository.bucketFor(""))
        assertEquals("MpUnknown", HearBookRepository.bucketFor("not-a-signature"))
        // 只有一个字段不一样（组大小）也要分桶，否则旧组号对不上新文本
        val base = HearBookRepository.signature(
            modelId = "melo", voiceId = 0, dialogVoiceId = -1,
            firstSize = 120, restSize = 400, skipBrackets = true,
        )
        val other = HearBookRepository.signature(
            modelId = "melo", voiceId = 0, dialogVoiceId = -1,
            firstSize = 200, restSize = 400, skipBrackets = true,
        )
        assertTrue(HearBookRepository.bucketFor(base) != HearBookRepository.bucketFor(other))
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
