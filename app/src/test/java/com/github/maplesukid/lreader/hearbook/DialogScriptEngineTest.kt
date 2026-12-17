package com.github.maplesukid.lreader.hearbook

import com.github.maplesukid.lreader.hearbook.audio.DialogQuotePredictor
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.DialogRole
import com.github.maplesukid.lreader.hearbook.audio.OnnxDialogScriptEngine
import com.github.maplesukid.lreader.hearbook.audio.RuleDialogScriptEngine
import com.github.maplesukid.lreader.hearbook.audio.WordPieceTokenizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DialogScriptEngineTest {

    @Test
    fun wordPieceTokenizerEncodesCjkAndAsciiWithSpecialTokens() {
        val vocab = mapOf(
            "[UNK]" to 100,
            "[CLS]" to 101,
            "[SEP]" to 102,
            "她" to 200,
            "笑" to 201,
            "你" to 202,
            "好" to 203,
            "ok" to 204,
            "##ay" to 205,
        )
        val tok = WordPieceTokenizer(vocab)
        val encoded = tok.encode(prevCtx = "她笑", quote = "你好okay", nextCtx = "笑")
        // [CLS] 她 笑 [SEP] 你 好 ok ##ay [SEP] 笑 [SEP]
        assertEquals(
            listOf(101L, 200L, 201L, 102L, 202L, 203L, 204L, 205L, 102L, 201L, 102L),
            encoded.inputIds.toList(),
        )
        assertEquals(encoded.inputIds.size, encoded.attentionMask.size)
        assertEquals(encoded.inputIds.size, encoded.tokenTypeIds.size)
        assertEquals(0L, encoded.tokenTypeIds[0])
        assertEquals(1L, encoded.tokenTypeIds[4])
    }

    @Test
    fun onnxEngineOverridesWhenConfidenceMeetsThresholdAndCachesByChapter() {
        var calls = 0
        val predictor = object : DialogQuotePredictor {
            override fun predict(prevCtx: String, quote: String, nextCtx: String): DialogQuotePredictor.Prediction {
                calls++
                return DialogQuotePredictor.Prediction(DialogRole.FEMALE, 0.92f)
            }
        }
        val engine = OnnxDialogScriptEngine(predictor = predictor, confidenceThreshold = 0.75f)
        val sentences = listOf("林清寒微微一笑：“今日便到此为止吧。”")
        engine.prepareChapter("ch-1", sentences)

        val first = engine.parseGroup("ch-1", sentences, 110, multiRoleEnabled = true, dualGender = true) { s, _ -> listOf(s) }
        val second = engine.parseGroup("ch-1", sentences, 110, multiRoleEnabled = true, dualGender = true) { s, _ -> listOf(s) }

        assertEquals(DialogRole.FEMALE, first.last().role)
        assertEquals(DialogRole.FEMALE, second.last().role)
        assertEquals("同章同句应命中缓存，不重复推理", 1, calls)
    }

    @Test
    fun onnxEngineFallsBackToRuleEngineWhenConfidenceTooLow() {
        val lowConfPredictor = object : DialogQuotePredictor {
            override fun predict(prevCtx: String, quote: String, nextCtx: String): DialogQuotePredictor.Prediction =
                DialogQuotePredictor.Prediction(DialogRole.MALE, 0.52f)
        }
        val engine = OnnxDialogScriptEngine(
            predictor = lowConfPredictor,
            fallback = RuleDialogScriptEngine,
            confidenceThreshold = 0.75f,
        )
        val sentences = listOf("少女轻笑一声：“师兄，我们走吧。”")
        val pieces = engine.parseGroup("ch-2", sentences, 110, multiRoleEnabled = true, dualGender = true) { s, _ -> listOf(s) }
        // 低置信度 0.52 < 0.75，必须保留规则引擎判定的 FEMALE
        assertEquals(DialogRole.FEMALE, pieces.last().role)
    }

    @Test
    fun ruleEngineMatchesExistingBehavior() {
        val pieces = RuleDialogScriptEngine.parseGroup(
            chapterKey = "ch-3",
            cleanedSentences = listOf("他冷哼一声：“休想逃走！”"),
            maxSegChars = 110,
            multiRoleEnabled = true,
            dualGender = true,
        ) { s, _ -> listOf(s) }
        assertTrue(pieces.any { it.role == DialogRole.MALE })
    }
}
