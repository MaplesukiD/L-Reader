package com.github.maplesukid.lreader.hearbook.audio

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class LexiconAssetsTest {

    private fun readAssetFile(assetName: String): Set<String> {
        val file = listOf(
            File("src/main/assets/$assetName"),
            File("app/src/main/assets/$assetName"),
        ).firstOrNull { it.isFile }
            ?: error("missing asset file in test fixture: $assetName (cwd=${System.getProperty("user.dir")})")
        return file.inputStream().use { BundledLexiconLoader.loadWordsFromStream(it) }
    }

    @Before
    fun injectTestLexicons() {
        OnnxDialogScriptEngine.setSfxWordsForTest(readAssetFile("sfx_words.txt"))
        GenderScorer.setStrictTitlesForTest(
            female = readAssetFile("gender_titles_female.txt"),
            male = readAssetFile("gender_titles_male.txt"),
        )
    }

    @After
    fun resetTestLexicons() {
        OnnxDialogScriptEngine.setSfxWordsForTest(null)
        GenderScorer.setStrictTitlesForTest(null, null)
    }

    @Test
    fun bundledLexiconAssetsLoadWithRuntimeGuards() {
        val sfx = OnnxDialogScriptEngine.loadedSfxWords()
        val female = GenderScorer.runtimeFemaleTitles
        val male = GenderScorer.runtimeMaleTitles

        assertEquals("sfx_words.txt 应完整加载 173 个核心词", 173, sfx.size)
        assertTrue("叮叮当当" in sfx)
        assertTrue("咕咚咕咚" in sfx)
        assertTrue("噗噜噜" in sfx)

        assertEquals("女性严格表 71 词剔除 6 个集合/抽象词后应剩 65 个", 65, female.size)
        assertEquals("男性严格表 31 词剔除 1 个集合词后应剩 30 个", 30, male.size)
        assertTrue("贵妇" in female)
        assertTrue("大爷" in male)
        assertTrue((female intersect male).isEmpty())

        for (w in listOf("娘子军", "妻妾", "娘儿们", "妇女", "女性", "家庭妇女", "男人家")) {
            assertFalse("$w 不得作为单人角色名进入运行时词表", w in female || w in male)
        }
    }

    @Test
    fun sfxThreeLayersReportDistinctLogReasonsWithoutSwallowingShortDialogue() {
        assertEquals("sfx_punct", OnnxDialogScriptEngine.classifySfxOrPunctReason("", "……", ""))
        for (quote in listOf("叮叮当当——", "咕咚咕咚！", "“噗噜噜……”")) {
            assertEquals("jieba 核心词表命中应标 sfx_dict：$quote", "sfx_dict", OnnxDialogScriptEngine.classifySfxOrPunctReason("", quote, ""))
            assertTrue(OnnxDialogScriptEngine.isPurePunctOrSfxQuote(quote))
        }
        assertEquals("sfx_frame", OnnxDialogScriptEngine.classifySfxOrPunctReason("门口传来“", "滋啦", "”的响声。"))
        // 原有最小正则兜底仍保留：呼、呸等不在核心词表，应标 sfx_fallback
        assertEquals("sfx_fallback", OnnxDialogScriptEngine.classifySfxOrPunctReason("", "呼——", ""))
        assertEquals("sfx_fallback", OnnxDialogScriptEngine.classifySfxOrPunctReason("", "呸！", ""))

        for (shortLine in listOf("嗯", "嗯。", "好", "好。", "哦", "哦！")) {
            assertFalse("真实短对白不得误杀：$shortLine", OnnxDialogScriptEngine.isPurePunctOrSfxQuote(shortLine))
        }
        assertFalse("夹在真实对白里的拟声词不得整句判旁白", OnnxDialogScriptEngine.isPurePunctOrSfxQuote("好，砰！"))
    }

    @Test
    fun strictTitleLexiconsOnlyMatchExactWholeNamesAndNeverPolluteStrongClues() {
        // 完整词条精确匹配可给先验
        assertEquals(1f, GenderScorer.priorScoreText("贵妇"), 1e-6f)
        assertEquals(1f, GenderScorer.priorScoreText(" 贵妇 "), 1e-6f)
        assertEquals(-1f, GenderScorer.priorScoreText("大爷"), 1e-6f)
        // 内置词与严格词表重叠不重复计分
        assertEquals(1f, GenderScorer.priorScoreText("姑娘"), 1e-6f)
        assertEquals(2f, GenderScorer.priorScoreText("本小姐妾身姑娘"), 1e-6f)
        assertEquals(-2f, GenderScorer.priorScoreText("老子本王老夫"), 1e-6f)

        // 严禁在句子中做无边界子串匹配（防止污染句中另一位说话人性别）
        for (sent in listOf(
            "一名贵妇缓缓走了过来。",
            "他问老婆今天吃什么。",
            "你大爷的别乱跑。",
            "他把女儿送回了家。",
            "老公和太太在门口聊天。",
            "那个男人站在丈夫旁边。",
        )) {
            assertEquals("句子不得命中严格词表先验：$sent", 0f, GenderScorer.priorScoreText(sent), 1e-6f)
        }
        for (sent in listOf(
            "贵妇缓缓走了过来。",
            "大爷缓缓走了过来。",
            "老婆在客厅看电视。",
            "女儿背着书包出门。",
            "老公、丈夫、男人、太太在说话。",
        )) {
            assertFalse("严格词表不得污染 STRONG_CLUE_WORDS：$sent", GenderScorer.hasStrongClue(sent, "林某"))
        }

        // 精调 12 强线索词与单/复数上下文逻辑保持原口径
        assertTrue(GenderScorer.hasStrongClue("周晓晓低下头，她轻轻点头。", "周晓晓"))
        assertFalse(GenderScorer.hasStrongClue("他们和其他人看着周晓晓。", "周晓晓"))

        for (w in listOf("娘子军", "妻妾", "娘儿们", "妇女", "女性", "家庭妇女", "男人家")) {
            assertEquals("集合/抽象词不得贡献性别先验：$w", 0f, GenderScorer.priorScoreText(w), 1e-6f)
            assertFalse(
                "集合/抽象词不得触发强线索：$w",
                GenderScorer.hasStrongClue("一名${w}走了过来。", "林某"),
            )
        }
    }
}
