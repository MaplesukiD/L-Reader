package com.github.maplesukid.lreader.hearbook

import com.github.maplesukid.lreader.hearbook.audio.BookCharacterGenderStore
import com.github.maplesukid.lreader.hearbook.audio.CharacterGender
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.DialogRole
import com.github.maplesukid.lreader.hearbook.audio.DialogWindowPredictor
import com.github.maplesukid.lreader.hearbook.audio.SpeakerV5ClusterDecoder
import com.github.maplesukid.lreader.hearbook.audio.SpeakerV5ClusterDecoder.AnchorRecord
import com.github.maplesukid.lreader.hearbook.audio.SpeakerV5ClusterDecoder.BackAnchorMode
import com.github.maplesukid.lreader.hearbook.audio.SpeakerV5ClusterDecoder.Config
import com.github.maplesukid.lreader.hearbook.audio.SpeakerV5ClusterDecoder.RawQuotePrediction
import com.github.maplesukid.lreader.hearbook.audio.SpeakerV5ClusterDecoder.SceneTableSpanResolver
import com.github.maplesukid.lreader.hearbook.audio.SpeakerV5ClusterDecoder.WindowPredictionInput
import com.github.maplesukid.lreader.hearbook.audio.SpeakerV5DialogScriptEngine
import com.github.maplesukid.lreader.hearbook.audio.SpeakerV5WindowEncoder
import com.github.maplesukid.lreader.hearbook.audio.SpeakerV5WindowEncoder.QuoteSpan
import com.github.maplesukid.lreader.hearbook.audio.WordPieceTokenizer
import com.github.maplesukid.tts.local.DialogClassifierStorage
import com.github.maplesukid.tts.local.OnnxDialogClassifier
import java.io.File
import java.security.MessageDigest
import kotlin.math.abs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Speaker v5.4 B-Lite 100M 端侧 Kotlin 全链路真实金标验收测试：
 * 直接基于冻结验收夹具（`vocab.txt`、`manifest.json`、`speaker_v5_4_golden_cases.json`、
 * `eval_full_chapters_v5.jsonl`、`eval_full_chapters_v5_4_predictions.jsonl`）验证：
 * 1. 词表 / 清单 / 存储哈希与阈值配置契约；
 * 2. 4 个真实章节金标窗 `input_ids` / `token_type_ids` / `quote_start_pos` / `quote_end_pos` / `span_mask [K,S]` 零差异 bit-exact 对齐；
 * 3. 10 章 515 句动态 `<=512` 滑窗打包 72/72 窗口零差异对齐 + 引号抽取 515/515 对齐；
 * 4. 编码器 `CUT-1` / `CUT-2` / `[NL]` / 长引号压缩 / 长间隔压缩 / 颜色后缀保护边界单测；
 * 5. 10 章 515 句 `Strict92` 决策与 138 簇 `gender/canonical/display/votes` 零差异对齐 + 整章指标核对；
 * 6. 4 个金标窗真实 logits 经 `decodeBestSpan` + `SpeakerV5ClusterDecoder` 端到端解码验证（含 `dfdg_ch045` 防多米诺瀑布回归）；
 * 7. Fix-1..5 与 `compMargin`（禁止退选 C2）定向硬回归；
 * 8. `SpeakerV5DialogScriptEngine` 真实懒推理、BookCharacterGenderStore 防代词入表、唯一 2 字 `tail2`、括号清洗、缓存失效与空推理兜底；
 * 9. 可选真机/桌面 ONNX Runtime 5 案数值 parity（通过 `-Dlreader.speaker.onnx=<path>` 启用）。
 */
class SpeakerV54AcceptanceTest {

    private companion object {
        val JSON = Json { ignoreUnknownKeys = true; isLenient = true }
    }

    private data class GoldQuote(
        val qIdx: Int,
        val charStart: Int,
        val charEnd: Int,
        val quoteText: String,
        val isNarration: Boolean,
        val speakerCanonical: String?,
    )

    private data class GoldScene(
        val sceneId: String,
        val text: String,
        val quotes: List<GoldQuote>,
        val characterGenders: Map<String, CharacterGender>,
        val speakerAliases: Map<String, List<String>>,
    ) {
        fun quoteSpans(): List<QuoteSpan> = quotes.map {
            QuoteSpan(it.qIdx, it.charStart, it.charEnd, it.quoteText)
        }

        fun resolver(): SceneTableSpanResolver =
            SceneTableSpanResolver(characterGenders, speakerAliases)
    }

    private fun readResourceBytes(path: String): ByteArray =
        javaClass.getResourceAsStream(path)?.use { it.readBytes() }
            ?: error("missing test resource: $path")

    private fun readResourceText(path: String): String =
        readResourceBytes(path).toString(Charsets.UTF_8)

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun loadRealTokenizer(): WordPieceTokenizer {
        val vocab = HashMap<String, Int>(25_000)
        readResourceText("/vocab.txt").lineSequence().forEachIndexed { idx, line ->
            val tok = line.trimEnd('\r', '\n')
            if (tok.isNotEmpty()) vocab[tok] = idx
        }
        return WordPieceTokenizer(vocab)
    }

    private fun parseGender(raw: String?): CharacterGender = when (raw) {
        "FEMALE" -> CharacterGender.FEMALE
        "MALE" -> CharacterGender.MALE
        else -> CharacterGender.UNKNOWN
    }

    private fun loadGoldScenes(): Map<String, GoldScene> {
        val out = LinkedHashMap<String, GoldScene>()
        for (line in readResourceText("/speaker_v5_4/eval_full_chapters_v5.jsonl").lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val obj = JSON.parseToJsonElement(trimmed).jsonObject
            val sid = obj.getValue("scene_id").jsonPrimitive.content
            val text = obj.getValue("text").jsonPrimitive.content
            val quotes = obj.getValue("quotes").jsonArray.map { el ->
                val qo = el.jsonObject
                val spkEl = qo["speaker_canonical"]
                val spk = if (spkEl == null || spkEl is JsonNull) null else spkEl.jsonPrimitive.contentOrNull
                GoldQuote(
                    qIdx = qo.getValue("q_idx").jsonPrimitive.int,
                    charStart = qo.getValue("char_start").jsonPrimitive.int,
                    charEnd = qo.getValue("char_end").jsonPrimitive.int,
                    quoteText = qo.getValue("quote_text").jsonPrimitive.content,
                    isNarration = qo["is_narration"]?.jsonPrimitive?.boolean ?: false,
                    speakerCanonical = spk,
                )
            }
            val genders = LinkedHashMap<String, CharacterGender>()
            obj["character_genders"]?.jsonObject?.forEach { (k, v) ->
                genders[k] = parseGender(v.jsonPrimitive.contentOrNull)
            }
            val aliases = LinkedHashMap<String, List<String>>()
            obj["speaker_aliases"]?.jsonObject?.forEach { (k, v) ->
                aliases[k] = when (v) {
                    is JsonArray -> v.mapNotNull { it.jsonPrimitive.contentOrNull }
                    else -> listOfNotNull(v.jsonPrimitive.contentOrNull)
                }
            }
            out[sid] = GoldScene(sid, text, quotes, genders, aliases)
        }
        return out
    }

    private fun loadPredictionsByScene(): Map<String, JsonObject> {
        val out = LinkedHashMap<String, JsonObject>()
        for (line in readResourceText("/speaker_v5_4/eval_full_chapters_v5_4_predictions.jsonl").lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val obj = JSON.parseToJsonElement(trimmed).jsonObject
            out[obj.getValue("scene_id").jsonPrimitive.content] = obj
        }
        return out
    }

    private fun loadGoldenCases(): List<JsonObject> {
        val root = JSON.parseToJsonElement(readResourceText("/speaker_v5_4/speaker_v5_4_golden_cases.json")).jsonObject
        return root.getValue("cases").jsonArray.map { it.jsonObject }
    }

    private fun jsonToFloatMatrix(arr: JsonArray): Array<FloatArray> =
        Array(arr.size) { r ->
            val row = arr[r].jsonArray
            FloatArray(row.size) { c -> row[c].jsonPrimitive.float }
        }

    // -------------------------------------------------------------------------
    // 1. 词表 / 清单 / 存储哈希与 4 档阈值配置契约核验
    // -------------------------------------------------------------------------
    @Test
    fun test01_vocabAndManifestIntegrityMatchStorageAndAcceptancePack() {
        val vocabBytes = readResourceBytes("/vocab.txt")
        assertEquals(DialogClassifierStorage.VOCAB_BYTES, vocabBytes.size.toLong())
        assertEquals(DialogClassifierStorage.VOCAB_SHA256, sha256Hex(vocabBytes))

        val manifest = JSON.parseToJsonElement(readResourceText("/speaker_v5_4/manifest.json")).jsonObject
        val modelObj = manifest.getValue("model").jsonObject
        assertEquals(DialogClassifierStorage.SPEAKER_BYTES, modelObj.getValue("bytes").jsonPrimitive.long)
        assertEquals(DialogClassifierStorage.SPEAKER_SHA256, modelObj.getValue("sha256").jsonPrimitive.content)
        assertEquals(72, modelObj.getValue("quantized_nodes").jsonPrimitive.int)
        assertEquals(14, modelObj.getValue("opset").jsonPrimitive.int)

        val axes = modelObj.getValue("span_mask_dynamic_axes").jsonObject
        assertEquals("batch", axes.getValue("0").jsonPrimitive.content)
        assertEquals("K", axes.getValue("1").jsonPrimitive.content)
        assertEquals("seq", axes.getValue("2").jsonPrimitive.content)

        val thresholds = manifest.getValue("thresholds").jsonObject
        fun assertPresetMatches(key: String, cfg: Config) {
            val o = thresholds.getValue(key).jsonObject
            assertEquals("$key narr_th", o.getValue("narr_th").jsonPrimitive.float, cfg.narrTh, 1e-6f)
            assertEquals("$key margin_th", o.getValue("margin_th").jsonPrimitive.float, cfg.marginTh, 1e-6f)
            assertEquals("$key coref_th", o.getValue("coref_th").jsonPrimitive.float, cfg.corefTh, 1e-6f)
            assertEquals("$key coref_margin", o.getValue("coref_margin").jsonPrimitive.float, cfg.corefMargin, 1e-6f)
            val compEl = o["comp_margin"]
            val expectedComp = if (compEl == null || compEl is JsonNull) null else compEl.jsonPrimitive.float
            if (expectedComp == null) {
                assertNull("$key comp_margin should be null", cfg.compMargin)
            } else {
                assertNotNull("$key comp_margin should not be null", cfg.compMargin)
                assertEquals("$key comp_margin", expectedComp, cfg.compMargin!!, 1e-6f)
            }
            assertEquals("$key T", o.getValue("T").jsonPrimitive.float, cfg.temperature, 1e-6f)
            assertEquals(
                "$key back_anchor",
                if (o.getValue("back_anchor").jsonPrimitive.content == "strict") BackAnchorMode.STRICT else BackAnchorMode.OFF,
                cfg.backAnchor,
            )
        }
        assertPresetMatches("strict93", Config.STRICT_93)
        assertPresetMatches("strict92_primary", Config.STRICT_92)
        assertPresetMatches("balanced91", Config.BALANCED_91)
        assertPresetMatches("s0_baseline", Config.S0_BASELINE)
        assertEquals(SpeakerV5ClusterDecoder.Preset.STRICT_93, SpeakerV5ClusterDecoder.Preset.fromId("strict93"))
        assertEquals(SpeakerV5ClusterDecoder.Preset.STRICT_92, SpeakerV5ClusterDecoder.Preset.fromId("strict92"))
        assertEquals(SpeakerV5ClusterDecoder.Preset.BALANCED_91, SpeakerV5ClusterDecoder.Preset.fromId("balanced91"))
        assertEquals(SpeakerV5ClusterDecoder.Preset.DEFAULT, SpeakerV5ClusterDecoder.Preset.fromId(null))
        assertEquals(3, SpeakerV5ClusterDecoder.Preset.values().size)
        for (preset in SpeakerV5ClusterDecoder.Preset.values()) {
            assertTrue(preset.label.isNotBlank())
            assertTrue(preset.summary.isNotBlank())
        }
    }

    // -------------------------------------------------------------------------
    // 2. 4 个真实金标窗 7 路输入张量（含 span_mask [K,S] 每 1 bit）零差异对齐 + K=1 合成案检验
    // -------------------------------------------------------------------------
    @Test
    fun test02_goldenCasesEncoderAndSpanMaskBitExactParity() {
        val tokenizer = loadRealTokenizer()
        val scenes = loadGoldScenes()
        val cases = loadGoldenCases()
        assertEquals(5, cases.size)

        var totalSpanMaskBitsChecked = 0
        for (ci in 0 until 4) {
            val gc = cases[ci]
            val sid = gc.getValue("scene_id").jsonPrimitive.content
            val scene = scenes.getValue(sid)
            val qIdxs = gc.getValue("quote_q_idx").jsonArray.map { it.jsonPrimitive.int }
            val expectedIds = gc.getValue("input_ids").jsonArray.map { it.jsonPrimitive.long }
            val expectedAttn = gc.getValue("attention_mask").jsonArray.map { it.jsonPrimitive.long }
            val expectedTypes = gc.getValue("token_type_ids").jsonArray.map { it.jsonPrimitive.long }
            val expectedQs = gc.getValue("quote_start_pos").jsonArray.map { it.jsonPrimitive.long }
            val expectedQe = gc.getValue("quote_end_pos").jsonArray.map { it.jsonPrimitive.long }
            val expectedQMask = gc.getValue("quote_mask").jsonArray.map { it.jsonPrimitive.long }
            val expectedSpanMask = gc.getValue("span_mask").jsonArray.map { row ->
                row.jsonArray.map { it.jsonPrimitive.long }
            }

            val encoded = SpeakerV5WindowEncoder.encodeWindow(
                text = scene.text,
                quotes = scene.quoteSpans(),
                start = qIdxs.first(),
                end = qIdxs.last() + 1,
                tokenizer = tokenizer,
                windowIndex = gc.getValue("window_index").jsonPrimitive.int,
                actualOverlap = gc.getValue("actual_overlap").jsonPrimitive.int,
            )

            assertEquals("$sid seqLen", expectedIds.size, encoded.seqLen)
            assertEquals("$sid K", qIdxs.size, encoded.k)
            assertEquals("$sid input_ids", expectedIds, encoded.inputIds.toList())
            assertEquals("$sid attention_mask", expectedAttn, encoded.attentionMask.toList())
            assertEquals("$sid token_type_ids", expectedTypes, encoded.tokenTypeIds.toList())
            assertEquals("$sid quote_start_pos", expectedQs, encoded.quoteStartPos.toList())
            assertEquals("$sid quote_end_pos", expectedQe, encoded.quoteEndPos.toList())
            assertEquals("$sid quote_mask", expectedQMask, encoded.quoteMask.toList())

            for (k in 0 until encoded.k) {
                assertEquals(
                    "$sid span_mask row k=$k (q${qIdxs[k]})",
                    expectedSpanMask[k],
                    encoded.spanMask[k].toList(),
                )
                totalSpanMaskBitsChecked += encoded.seqLen
            }
        }
        assertTrue("应校验超过 20,000 个 span_mask bit，实际=$totalSpanMaskBitsChecked", totalSpanMaskBitsChecked > 20_000)

        // 第 5 个合成单句 K=1 案（防 K=1 squeeze / 形状退化）
        val k1 = cases[4]
        assertEquals("synthetic_single_quote", k1.getValue("scene_id").jsonPrimitive.content)
        assertEquals(1, k1.getValue("K").jsonPrimitive.int)
        assertEquals(22, k1.getValue("seq_len").jsonPrimitive.int)
        val typeLogits = jsonToFloatMatrix(k1.getValue("type_logits").jsonArray)
        val startLogits = jsonToFloatMatrix(k1.getValue("start_logits").jsonArray)
        val endLogits = jsonToFloatMatrix(k1.getValue("end_logits").jsonArray)
        val corefLogits = jsonToFloatMatrix(k1.getValue("coref_logits").jsonArray)
        assertEquals(1, typeLogits.size)
        assertEquals(2, typeLogits[0].size)
        assertEquals(22, startLogits[0].size)
        assertEquals(22, endLogits[0].size)
        assertEquals(1, corefLogits.size)
        assertEquals(1, corefLogits[0].size)
        assertTrue(typeLogits[0].all { it.isFinite() })
        assertTrue(startLogits[0].all { it.isFinite() })
        assertTrue(endLogits[0].all { it.isFinite() })
        assertTrue(corefLogits[0].all { it.isFinite() })
        val narrProb = OnnxDialogClassifier.softmaxNarrationProb(typeLogits[0][0], typeLogits[0][1])
        assertTrue("K=1 合成案旁白概率应在 (0, 0.30)，实际=$narrProb", narrProb > 0f && narrProb < Config.STRICT_93.narrTh)
    }

    // -------------------------------------------------------------------------
    // 3. 10 章全量引号抽取 (515/515) 与动态 <=512 滑窗打包 (72/72) 零差异核验
    // -------------------------------------------------------------------------
    @Test
    fun test03_allTenChaptersDynamicWindowPackingMatches72WindowsExact() {
        val tokenizer = loadRealTokenizer()
        val scenes = loadGoldScenes()
        val preds = loadPredictionsByScene()
        assertEquals(10, scenes.size)
        assertEquals(10, preds.size)

        var totalQuotes = 0
        var totalWindows = 0
        for ((sid, scene) in scenes) {
            // 1) 正则引号抽取与金标 515 句完全一致
            val extracted = SpeakerV5WindowEncoder.extractQuotes(scene.text)
            assertEquals("$sid quote count", scene.quotes.size, extracted.size)
            for (i in extracted.indices) {
                val g = scene.quotes[i]
                val e = extracted[i]
                assertEquals("$sid q$i charStart", g.charStart, e.charStart)
                assertEquals("$sid q$i charEnd", g.charEnd, e.charEnd)
                assertEquals("$sid q$i quoteText", g.quoteText, e.quoteText)
            }
            totalQuotes += extracted.size

            // 2) 动态 <=512 滑窗打包与离线预测 72 窗完全一致
            val packed = SpeakerV5WindowEncoder.packWindows(scene.text, extracted, tokenizer)
            val goldWins = preds.getValue(sid).getValue("windows").jsonArray
            assertEquals("$sid window count", goldWins.size, packed.size)
            for (wi in packed.indices) {
                val gw = goldWins[wi].jsonObject
                val pw = packed[wi]
                assertEquals("$sid w$wi start", gw.getValue("start").jsonPrimitive.int, pw.start)
                assertEquals("$sid w$wi end", gw.getValue("end").jsonPrimitive.int, pw.end)
                assertEquals("$sid w$wi actualOverlap", gw.getValue("actual_overlap").jsonPrimitive.int, pw.actualOverlap)
                assertEquals("$sid w$wi K", gw.getValue("K").jsonPrimitive.int, pw.k)
                assertEquals(
                    "$sid w$wi quote_q_idx",
                    gw.getValue("quote_q_idx").jsonArray.map { it.jsonPrimitive.int },
                    pw.quoteQIdx.toList(),
                )
                assertTrue("$sid w$wi seqLen <= 512", pw.seqLen <= SpeakerV5WindowEncoder.MAX_SEQ_LEN)
                assertTrue("$sid w$wi K in 1..16", pw.k in 1..SpeakerV5WindowEncoder.MAX_K)
                assertEquals(101L, pw.inputIds.first())
                assertEquals(102L, pw.inputIds.last())
            }
            totalWindows += packed.size
        }
        assertEquals(515, totalQuotes)
        assertEquals(72, totalWindows)
    }

    // -------------------------------------------------------------------------
    // 4. 编码器 CUT-1 / CUT-2 / [NL] / 长引号压缩 / 长间隔压缩 / 颜色后缀保护边界测试
    // -------------------------------------------------------------------------
    @Test
    fun test04_encoderCut1Cut2CompressionAndK1BoundaryTests() {
        val tokenizer = loadRealTokenizer()

        // 4a. 长引号 (>36字) 压缩为 24 + [unused8](8) + 12，且 [NL] 多换行折叠为单个 id=5
        val longInner = "师父，这件事真的非常复杂，我必须先从头到尾给你讲清楚才行，绝对不能有任何遗漏呀！"
        assertTrue(longInner.length > SpeakerV5WindowEncoder.MAX_QUOTE_CHARS)
        val textComp = "林清寒道：\n\n  \t\u3000\n“$longInner”"
        val qComp = SpeakerV5WindowEncoder.extractQuotes(textComp)
        assertEquals(1, qComp.size)
        val winComp = SpeakerV5WindowEncoder.encodeWindow(textComp, qComp, 0, 1, tokenizer)
        assertEquals("连续多换行+全角空格应折叠为 1 个 [NL](5)", 1, winComp.inputIds.count { it == 5L })
        assertEquals("超 36 字引号应插入 1 个 [unused8](8)", 1, winComp.inputIds.count { it == 8L })
        val u1 = winComp.quoteStartPos[0].toInt()
        val u2 = winComp.quoteEndPos[0].toInt()
        assertEquals("压缩引号内部 token 数应为 24 + 1 + 12 = 37", 37, u2 - u1 - 1)
        assertEquals(1L, winComp.spanMask[0][u1])

        // 4b. 长间隔 (>100字) 压缩为 36 + [unused9](9) + 64，且 CUT-1 遇 [unused9] 阻断前文串入
        val longGap = "前面叙述一段很长的话，这里记录了林清寒的动作。" + "山风吹过树梢落叶纷飞夜色渐浓虫鸣四起月影婆娑。".repeat(4) + "后面另一段叙述开始。"
        assertTrue(longGap.length > SpeakerV5WindowEncoder.MAX_GAP_CHARS)
        val textGap = "林清寒说：“第一句。”${longGap}“第二句。”"
        val qGap = SpeakerV5WindowEncoder.extractQuotes(textGap)
        assertEquals(2, qGap.size)
        val winGap = SpeakerV5WindowEncoder.encodeWindow(textGap, qGap, 0, 2, tokenizer)
        val gapEllPos = winGap.inputIds.indexOf(9L)
        assertTrue("超 100 字叙述间隔应插入 [unused9](9)", gapEllPos > 0)
        for (p in 1 until gapEllPos) {
            assertEquals("q1 的 CUT-1 绝不能越过 [unused9] 开放前文 token p=$p", 0L, winGap.spanMask[1][p])
        }

        // 4c. CUT-1：同行无句末标点强调短引号允许穿透，带句末标点“。”必须截断
        val textEmphasis = "林清寒摇头道：“不会”又说：“真的吗？”"
        val qEmph = SpeakerV5WindowEncoder.extractQuotes(textEmphasis)
        val winEmph = SpeakerV5WindowEncoder.encodeWindow(textEmphasis, qEmph, 0, 2, tokenizer)
        val linPosEmph = winEmph.absCharStarts.indexOf(0)
        assertEquals("同行无句末标点短引号应允许 q1 穿透看到主语“林”", 1L, winEmph.spanMask[1][linPosEmph])

        val textSentEnd = "林清寒摇头道：“不会。”又说：“真的吗？”"
        val qSentEnd = SpeakerV5WindowEncoder.extractQuotes(textSentEnd)
        val winSentEnd = SpeakerV5WindowEncoder.encodeWindow(textSentEnd, qSentEnd, 0, 2, tokenizer)
        val linPosSent = winSentEnd.absCharStarts.indexOf(0)
        assertEquals("前引号以句末标点结尾时 CUT-1 必须阻断 q1 看到前主语“林”", 0L, winSentEnd.spanMask[1][linPosSent])

        // 4d. CUT-2：跨换行紧贴下句且冒号结尾无句末标点的前置主语段必须物理封零（防 Q1 抢主语）；
        //     但正常换行后置归属段（含句号）与同行后置段必须保持开放！
        val textCut2Block = "“你好。”\n李明笑道：“再见。”"
        val qCut2Block = SpeakerV5WindowEncoder.extractQuotes(textCut2Block)
        val winCut2Block = SpeakerV5WindowEncoder.encodeWindow(textCut2Block, qCut2Block, 0, 2, tokenizer)
        val liPosBlock = winCut2Block.absCharStarts.indexOf(textCut2Block.indexOf("李"))
        assertEquals("CUT-2 必须封零换行后紧贴 q1 的“李明笑道：”", 0L, winCut2Block.spanMask[0][liPosBlock])
        assertEquals("q1 自己必须正常看到前文“李”", 1L, winCut2Block.spanMask[1][liPosBlock])

        val textCut2Open = "“你好。”\n李明笑着点了点头。\n“再见。”"
        val qCut2Open = SpeakerV5WindowEncoder.extractQuotes(textCut2Open)
        val winCut2Open = SpeakerV5WindowEncoder.encodeWindow(textCut2Open, qCut2Open, 0, 2, tokenizer)
        val liPosOpen = winCut2Open.absCharStarts.indexOf(textCut2Open.indexOf("李"))
        assertEquals("合法换行后置归属段（含句号）必须对 q0 保持开放", 1L, winCut2Open.spanMask[0][liPosOpen])

        val textSameLineOpen = "“你好。”李明笑道：“再见。”"
        val qSameLine = SpeakerV5WindowEncoder.extractQuotes(textSameLineOpen)
        val winSameLine = SpeakerV5WindowEncoder.encodeWindow(textSameLineOpen, qSameLine, 0, 2, tokenizer)
        val liPosSame = winSameLine.absCharStarts.indexOf(textSameLineOpen.indexOf("李"))
        assertEquals("同行后置段未跨换行，不应被 CUT-2 封零", 1L, winSameLine.spanMask[0][liPosSame])

        // 4e. decodeBestSpan 颜色/服饰后缀保护：魏青衣中的“魏青”紧邻“衣”必须跳过
        val textColor = "魏青衣说道：“走吧。”"
        val qColor = SpeakerV5WindowEncoder.extractQuotes(textColor)
        val winColor = SpeakerV5WindowEncoder.encodeWindow(textColor, qColor, 0, 1, tokenizer)
        val startL = FloatArray(winColor.seqLen) { -10f }
        val endL = FloatArray(winColor.seqLen) { -10f }
        val u1Color = winColor.quoteStartPos[0].toInt()
        startL[u1Color] = 0f
        endL[u1Color] = 0f
        val pWei = winColor.absCharStarts.indexOf(0)
        val pQing = winColor.absCharStarts.indexOf(1)
        val pYi = winColor.absCharStarts.indexOf(2)
        // 给“魏青”和“魏青衣”极高分，但两者都被“衣”后缀保护拦截，退回“青衣”(衣不在其后) 或 魏
        startL[pWei] = 10f
        endL[pQing] = 10f // 魏青 -> 后继是“衣”，应拦截
        endL[pYi] = 12f   // 魏青衣 -> 穿过“魏青”遇 blockedSuffix break，应拦截
        startL[pQing] = 3f
        endL[pYi] = 3f    // 青衣 -> 后继是“说”，合法候选（分=6）
        val decoded = SpeakerV5WindowEncoder.decodeBestSpan(winColor, 0, startL, endL)
        assertFalse("魏青/魏青衣被服饰后缀拦截，绝不能解出 魏青 或 魏青衣", decoded.text == "魏青" || decoded.text == "魏青衣")
        assertNotNull(decoded.text)
    }

    // -------------------------------------------------------------------------
    // 5. 10 章 515 句 Strict92 接收决策 + 138 簇统计零差异对齐 + manifest 指标精确核验
    // -------------------------------------------------------------------------
    @Test
    fun test05_tenChapter515QuotesAnd138ClustersStrict92ParityAndMetrics() {
        val scenes = loadGoldScenes()
        val preds = loadPredictionsByScene()
        val manifest = JSON.parseToJsonElement(readResourceText("/speaker_v5_4/manifest.json")).jsonObject
        val m10 = manifest.getValue("metrics_strict92").jsonObject.getValue("10ch").jsonObject

        var totalQuotes = 0
        var totalClusters = 0
        var goldDialog = 0
        var goldNarr = 0
        var wrongVoice = 0
        var dialogWrongGender = 0
        var narrAsVoice = 0
        var fallbackNarr = 0
        var sameGenderVoiced = 0
        var sameGenderWrongSpeaker = 0
        var recordedSpans = 0
        var poisonSpans = 0

        for ((sid, predObj) in preds) {
            val scene = scenes.getValue(sid)
            val resolver = scene.resolver()
            val qMap = scene.quotes.associateBy { it.qIdx }
            val pqArr = predObj.getValue("quotes").jsonArray
            val pqMap = LinkedHashMap<Int, JsonObject>(pqArr.size)

            // 5a. 逐句核验 Strict92 (narr_th=0.30, margin_th=1.5 + Fix-1 isSelfVocativeMismatch) 515/515 零差异
            for (el in pqArr) {
                val pq = el.jsonObject
                val qi = pq.getValue("q_idx").jsonPrimitive.int
                pqMap[qi] = pq
                val gq = qMap.getValue(qi)
                totalQuotes++

                val sfxPunct = pq.getValue("sfx_punct").jsonPrimitive.boolean
                val narrProb = pq.getValue("narration_prob").jsonPrimitive.float
                val rawBestEl = pq["raw_best_span"]
                val rawBest = if (rawBestEl == null || rawBestEl is JsonNull) null else rawBestEl.jsonPrimitive.contentOrNull
                val margin = pq.getValue("margin").jsonPrimitive.float

                val isNarr = sfxPunct || narrProb >= Config.STRICT_92.narrTh
                val accepted = !isNarr &&
                    rawBest != null &&
                    margin >= Config.STRICT_92.marginTh &&
                    !SpeakerV5ClusterDecoder.isSelfVocativeMismatch(gq.quoteText, rawBest)

                assertEquals("$sid q$qi type", pq.getValue("type").jsonPrimitive.int, if (isNarr) 1 else 0)
                assertEquals("$sid q$qi accepted_explicit", pq.getValue("accepted_explicit").jsonPrimitive.boolean, accepted)

                // 累计 10 章真实听书指标
                val predVoice = pq.getValue("pred_voice").jsonPrimitive.content
                if (gq.isNarration) {
                    goldNarr++
                    if (predVoice != "NARRATION") {
                        narrAsVoice++
                        wrongVoice++
                    }
                    continue
                }
                val goldSpk = gq.speakerCanonical ?: continue
                goldDialog++
                val goldGender = scene.characterGenders[goldSpk] ?: CharacterGender.UNKNOWN
                if (goldGender != CharacterGender.UNKNOWN) {
                    if (predVoice == "NARRATION") {
                        fallbackNarr++
                    } else if (predVoice == goldGender.name) {
                        sameGenderVoiced++
                        val pcEl = pq["cluster_canonical"]
                        val predCanon = if (pcEl == null || pcEl is JsonNull) null else pcEl.jsonPrimitive.contentOrNull
                        if (predCanon != null && predCanon != goldSpk) {
                            sameGenderWrongSpeaker++
                        }
                    } else {
                        dialogWrongGender++
                        wrongVoice++
                    }
                }
                if (accepted && rawBest != null) {
                    val res = resolver.resolve(rawBest)
                    if (res.isConcrete && !res.isPronoun && !res.isGeneric) {
                        recordedSpans++
                        if (res.canonical != goldSpk) {
                            poisonSpans++
                        }
                    }
                }
            }

            // 5b. 逐簇核验 138/138 簇的 gender / canonical / display / votes (Fix-2 & Fix-3) 零差异
            for (clEl in predObj.getValue("clusters").jsonArray) {
                val cl = clEl.jsonObject
                totalClusters++
                val cid = cl.getValue("id").jsonPrimitive.int
                val members = cl.getValue("members").jsonArray.map { it.jsonPrimitive.int }
                val anchors = ArrayList<AnchorRecord>()
                for (m in members) {
                    val pq = pqMap.getValue(m)
                    val acc = pq.getValue("accepted_explicit").jsonPrimitive.boolean
                    val spEl = pq["raw_span"]
                    val sp = if (spEl == null || spEl is JsonNull) null else spEl.jsonPrimitive.contentOrNull
                    if (acc && sp != null) {
                        anchors.add(AnchorRecord(m, sp, -1, -1, resolver.resolve(sp)))
                    }
                }
                val sum = SpeakerV5ClusterDecoder.computeClusterSummary(cid, members, anchors)
                assertEquals("$sid cl#$cid gender", parseGender(cl.getValue("gender").jsonPrimitive.content), sum.gender)
                val goldCanon = cl["canonical"]?.let { if (it is JsonNull) null else it.jsonPrimitive.contentOrNull }
                val goldDisp = cl["display"]?.let { if (it is JsonNull) null else it.jsonPrimitive.contentOrNull }
                assertEquals("$sid cl#$cid canonical", goldCanon, sum.canonical)
                assertEquals("$sid cl#$cid display", goldDisp, sum.display)
                val gv = cl.getValue("votes").jsonObject
                assertEquals("$sid cl#$cid tf", gv.getValue("tf").jsonPrimitive.int, sum.votes.tf)
                assertEquals("$sid cl#$cid tm", gv.getValue("tm").jsonPrimitive.int, sum.votes.tm)
                assertEquals("$sid cl#$cid pf", gv.getValue("pf").jsonPrimitive.int, sum.votes.pf)
                assertEquals("$sid cl#$cid pm", gv.getValue("pm").jsonPrimitive.int, sum.votes.pm)
            }
        }

        assertEquals(515, totalQuotes)
        assertEquals(138, totalClusters)
        assertEquals(m10.getValue("gold_dialog").jsonPrimitive.int, goldDialog)
        assertEquals(m10.getValue("gold_narr").jsonPrimitive.int, goldNarr)
        assertEquals(m10.getValue("wrong_voice_n").jsonPrimitive.int, wrongVoice)
        assertEquals(m10.getValue("dialog_wrong_gender_n").jsonPrimitive.int, dialogWrongGender)
        assertEquals(m10.getValue("narr_as_voice_n").jsonPrimitive.int, narrAsVoice)
        assertEquals(m10.getValue("fallback_narration_n").jsonPrimitive.int, fallbackNarr)
        assertEquals(m10.getValue("same_gender_voiced_n").jsonPrimitive.int, sameGenderVoiced)
        assertEquals(m10.getValue("same_gender_wrong_speaker_n").jsonPrimitive.int, sameGenderWrongSpeaker)
        assertEquals(m10.getValue("poison_spans_n").jsonPrimitive.int, poisonSpans)
        assertTrue("recorded_spans 应为 297~298，实际=$recordedSpans", recordedSpans in 297..298)
    }

    // -------------------------------------------------------------------------
    // 6. 4 个金标窗真实 logits 经完整生产管道端到端解码（Strict93 + Strict92）
    // -------------------------------------------------------------------------
    @Test
    fun test06_goldenWindowsEndToEndDecodeBestSpanAndClusterDecode() {
        val tokenizer = loadRealTokenizer()
        val scenes = loadGoldScenes()
        val cases = loadGoldenCases()

        for (cfg in listOf(Config.STRICT_93, Config.STRICT_92)) {
            var totalGoldDialog = 0
            var totalCorrect = 0
            var totalFallback = 0
            var totalWrongVoice = 0
            var totalGoldNarr = 0
            var totalNarrCorrect = 0

            for (ci in 0 until 4) {
                val gc = cases[ci]
                val sid = gc.getValue("scene_id").jsonPrimitive.content
                val scene = scenes.getValue(sid)
                val qIdxs = gc.getValue("quote_q_idx").jsonArray.map { it.jsonPrimitive.int }

                val encoded = SpeakerV5WindowEncoder.encodeWindow(
                    text = scene.text,
                    quotes = scene.quoteSpans(),
                    start = qIdxs.first(),
                    end = qIdxs.last() + 1,
                    tokenizer = tokenizer,
                    windowIndex = 0,
                    actualOverlap = 0,
                )
                val typeLogits = jsonToFloatMatrix(gc.getValue("type_logits").jsonArray)
                val startLogits = jsonToFloatMatrix(gc.getValue("start_logits").jsonArray)
                val endLogits = jsonToFloatMatrix(gc.getValue("end_logits").jsonArray)
                val corefLogits = jsonToFloatMatrix(gc.getValue("coref_logits").jsonArray)
                val narrProbs = FloatArray(encoded.k) { k ->
                    OnnxDialogClassifier.softmaxNarrationProb(typeLogits[k][0], typeLogits[k][1])
                }
                val winOut = OnnxDialogClassifier.WindowOutput(
                    typeLogits = typeLogits,
                    narrationProbs = narrProbs,
                    startLogits = startLogits,
                    endLogits = endLogits,
                    corefLogits = corefLogits,
                )

                val quoteTexts = scene.quotes.associate { it.qIdx to it.quoteText }
                val session = SpeakerV5ClusterDecoder.IncrementalSession(
                    quoteTexts = quoteTexts,
                    sourceText = scene.text,
                    resolver = scene.resolver(),
                    config = cfg,
                    mergeCrossWindowPerWindow = false,
                )
                session.consumeEncodedWindow(encoded, winOut, BooleanArray(encoded.k) { false })
                session.finalizeCrossWindowMerges()
                val decoded = session.snapshot()

                val qById = scene.quotes.associateBy { it.qIdx }
                var winWrong = 0
                for (qi in qIdxs) {
                    val gq = qById.getValue(qi)
                    val dec = decoded.quotes.getValue(qi)
                    if (gq.isNarration) {
                        totalGoldNarr++
                        if (dec.predVoice == DialogRole.NARRATION) totalNarrCorrect++
                        continue
                    }
                    val spk = gq.speakerCanonical ?: continue
                    totalGoldDialog++
                    val goldGender = scene.characterGenders[spk] ?: CharacterGender.UNKNOWN
                    val expectedRole = when (goldGender) {
                        CharacterGender.FEMALE -> DialogRole.FEMALE
                        CharacterGender.MALE -> DialogRole.MALE
                        CharacterGender.UNKNOWN -> DialogRole.NARRATION
                    }
                    when {
                        dec.predVoice == DialogRole.NARRATION -> totalFallback++
                        dec.predVoice == expectedRole -> totalCorrect++
                        goldGender != CharacterGender.UNKNOWN -> {
                            totalWrongVoice++
                            winWrong++
                        }
                    }
                    // 所有发声句必须属于有锚点且性别无冲突的合法簇
                    if (dec.predVoice != DialogRole.NARRATION) {
                        val cid = dec.clusterId
                        assertNotNull("$sid q$qi 发声句必须挂靠有效簇", cid)
                        val cl = decoded.clusters.getValue(cid!!)
                        assertTrue("$sid q$qi 所属簇必须有显式锚点", cl.hasAnchor)
                        assertEquals("$sid q$qi 发声角色应与簇性别一致", dec.predVoice.name, cl.gender.name)
                    }
                }
                assertTrue("$sid 单窗播错男女声应 <= 1（防多米诺瀑布），实际=$winWrong", winWrong <= 1)
            }

            assertEquals(44, totalGoldDialog)
            assertEquals("4 窗全部旁白引语(2/2)必须准确判为旁白", totalGoldNarr, totalNarrCorrect)
            assertEquals("4 窗合计精确命中应为 40/44", 40, totalCorrect)
            assertEquals("4 窗合计保守回退应为 3/44", 3, totalFallback)
            assertEquals("4 窗合计播错男女声应仅 1/44", 1, totalWrongVoice)
        }
    }

    // -------------------------------------------------------------------------
    // 7. Fix-1..5 与 compMargin（严禁退选 C2）定向硬回归
    // -------------------------------------------------------------------------
    @Test
    fun test07_fix1ToFix5AndCompMarginTargetedRegressions() {
        // 7.1 Fix-1 呼语提取与防自呼匹配
        assertTrue(SpeakerV5ClusterDecoder.isSelfVocativeMismatch("没事的，晓晓姐，别担心。", "周晓晓"))
        assertTrue(SpeakerV5ClusterDecoder.isSelfVocativeMismatch("嗯，谢谢晓晓姐！", "晓晓"))
        assertTrue(SpeakerV5ClusterDecoder.isSelfVocativeMismatch("好的，晓晓姐。", "周晓晓"))
        assertTrue(SpeakerV5ClusterDecoder.isSelfVocativeMismatch("明白了，熏姐。", "古熏"))
        assertTrue(SpeakerV5ClusterDecoder.isSelfVocativeMismatch("谢谢林师兄帮忙！", "林师兄"))
        assertFalse(SpeakerV5ClusterDecoder.isSelfVocativeMismatch("今天风很大，快走吧。", "林清寒"))

        // 7.2 Fix-1 双向簇合并守卫（窗内 Coref + 跨窗同名）
        run {
            val resolver = SceneTableSpanResolver(
                characterGenders = mapOf("周晓晓" to CharacterGender.FEMALE, "孙茜茜" to CharacterGender.FEMALE),
            )
            // q0 由周晓晓说，q1 为隐式句且在句首喊了“没事的，晓晓姐”，即使 Coref 强烈指回 q0 也必须被 Fix-1 拦截！
            val qTexts = mapOf(0 to "你们快跟上。", 1 to "没事的，晓晓姐，我马上来。")
            val win = WindowPredictionInput(
                windowIndex = 0,
                start = 0,
                end = 2,
                actualOverlap = 0,
                quoteQIdx = intArrayOf(0, 1),
                quotes = listOf(
                    RawQuotePrediction(0, 0.01f, false, "周晓晓", 0, 3, 12.0f),
                    RawQuotePrediction(1, 0.01f, false, null, -1, -1, Float.NEGATIVE_INFINITY),
                ),
                corefLogits = arrayOf(
                    floatArrayOf(2.0f, -1e4f),
                    floatArrayOf(8.0f, -2.0f),
                ),
            )
            val res = SpeakerV5ClusterDecoder.decodeScene(qTexts, "", listOf(win), resolver, Config.STRICT_93)
            assertEquals("Fix-1 必须拦截喊“晓晓姐”的 q1 并入周晓晓簇", 2, res.clusters.size)
            assertEquals(DialogRole.NARRATION, res.quotes.getValue(1).predVoice)
        }

        // 7.3 Fix-2 复数人称代词（仅计 pronVote，永不为 canonical；单票 UNKNOWN，双票生效）
        run {
            val resolver = SceneTableSpanResolver(emptyMap())
            for ((pron, expGender) in listOf(
                "他们" to CharacterGender.MALE,
                "她们" to CharacterGender.FEMALE,
                "它们" to CharacterGender.UNKNOWN,
            )) {
                val r = resolver.resolve(pron)
                assertTrue("$pron 必须是 isPronoun", r.isPronoun)
                assertFalse("$pron 绝不能是 isConcrete", r.isConcrete)
                assertNull("$pron 绝不能作为 canonical", r.canonical)
                assertEquals(expGender, r.gender)
            }
            val singlePron = SpeakerV5ClusterDecoder.computeClusterSummary(
                id = 0,
                members = listOf(0),
                anchors = listOf(AnchorRecord(0, "她们", -1, -1, resolver.resolve("她们"))),
            )
            assertEquals("单条代词票 pf=1 必须诚实保持 UNKNOWN", CharacterGender.UNKNOWN, singlePron.gender)
            assertNull(singlePron.canonical)

            val doublePron = SpeakerV5ClusterDecoder.computeClusterSummary(
                id = 0,
                members = listOf(0, 1),
                anchors = listOf(
                    AnchorRecord(0, "她们", -1, -1, resolver.resolve("她们")),
                    AnchorRecord(1, "她", -1, -1, resolver.resolve("她")),
                ),
            )
            assertEquals("两条同性代词票 pf=2 应解析为 FEMALE", CharacterGender.FEMALE, doublePron.gender)
            assertNull(doublePron.canonical)
        }

        // 7.4 Fix-3 原始性别票跨性守卫（阻断单条“她”毒化男性实名簇）+ logsumexp 边际打分
        run {
            val resolver = SceneTableSpanResolver(mapOf("许七安" to CharacterGender.MALE))
            val qTexts = mapOf(0 to "此事不简单。", 1 to "我也觉得奇怪。")
            val win = WindowPredictionInput(
                windowIndex = 0,
                start = 0,
                end = 2,
                actualOverlap = 0,
                quoteQIdx = intArrayOf(0, 1),
                quotes = listOf(
                    RawQuotePrediction(0, 0.01f, false, "许七安", 0, 3, 12.0f),
                    RawQuotePrediction(1, 0.01f, false, "她", 10, 11, 8.0f), // pf=1 -> gender=UNKNOWN，但原始票有 female!
                ),
                corefLogits = arrayOf(
                    floatArrayOf(2.0f, -1e4f),
                    floatArrayOf(9.0f, -2.0f),
                ),
            )
            val res = SpeakerV5ClusterDecoder.decodeScene(qTexts, "", listOf(win), resolver, Config.STRICT_93)
            assertEquals("Fix-3 原始票守卫必须阻断 pf=1 的“她”并入男性“许七安”簇", 2, res.clusters.size)
            assertEquals("许七安簇不应被毒化，保持 MALE", DialogRole.MALE, res.quotes.getValue(0).predVoice)
            assertEquals("单条她保持单簇 UNKNOWN -> NARRATION", DialogRole.NARRATION, res.quotes.getValue(1).predVoice)
        }

        // 7.5 Fix-4 窗内同名显式实名即时预合并（即使 Coref 偏向对角线 NEW_SPEAKER 也依然合并）
        run {
            val resolver = SceneTableSpanResolver(emptyMap()) // 粉毛少女通过称谓正则判 FEMALE 且 isConcrete=true
            val qTexts = mapOf(0 to "前面有光！", 1 to "慢点走。", 2 to "快看那边！")
            val win = WindowPredictionInput(
                windowIndex = 0,
                start = 0,
                end = 3,
                actualOverlap = 0,
                quoteQIdx = intArrayOf(0, 1, 2),
                quotes = listOf(
                    RawQuotePrediction(0, 0.01f, false, "粉毛少女", 0, 4, 10.0f),
                    RawQuotePrediction(1, 0.01f, false, "少年", 10, 12, 10.0f),
                    RawQuotePrediction(2, 0.01f, false, "粉毛少女", 20, 24, 10.0f),
                ),
                corefLogits = arrayOf(
                    floatArrayOf(3.0f, -1e4f, -1e4f),
                    floatArrayOf(-5.0f, 3.0f, -1e4f),
                    floatArrayOf(-5.0f, -5.0f, 5.0f), // Coref 强烈指自己 NEW_SPEAKER
                ),
            )
            val withFix4 = SpeakerV5ClusterDecoder.decodeScene(qTexts, "", listOf(win), resolver, Config.STRICT_93)
            assertEquals(
                "Fix-4 开启时窗内同名“粉毛少女”应在 Coref 之前合并进同一簇",
                withFix4.quotes.getValue(0).clusterId,
                withFix4.quotes.getValue(2).clusterId,
            )
            // 跨窗合并在 decodeScene 结尾也会把同名簇并起来，故单独检验单窗 session 关闭 Fix-4 且不跑跨窗合并时保持分裂
            val noFix4Session = SpeakerV5ClusterDecoder.IncrementalSession(
                quoteTexts = qTexts,
                sourceText = "",
                resolver = resolver,
                config = Config.STRICT_93.copy(useFix4 = false),
                mergeCrossWindowPerWindow = false,
            )
            noFix4Session.consumeWindow(win)
            val snapNoFix4 = noFix4Session.snapshot()
            assertFalse(
                "关闭 Fix-4 时 q0 与 q2 在窗内阶段应保持分裂",
                snapNoFix4.quotes.getValue(0).clusterId == snapNoFix4.quotes.getValue(2).clusterId,
            )
        }

        // 7.6 Fix-5 backAnchor (OFF vs STRICT) 与 compMargin（Top-1/Top-2 竞争不过线保持单簇，绝不退选 C2）
        run {
            val resolver = SceneTableSpanResolver(
                characterGenders = mapOf("周晓晓" to CharacterGender.FEMALE, "陈野" to CharacterGender.MALE),
            )
            // 场景 A：q0 为无锚点纯隐式簇，q1 为显式“周晓晓”回并 q0
            val qTextsA = mapOf(0 to "等等我。", 1 to "这就来。")
            val winWeakBack = WindowPredictionInput(
                windowIndex = 0,
                start = 0,
                end = 2,
                actualOverlap = 0,
                quoteQIdx = intArrayOf(0, 1),
                quotes = listOf(
                    RawQuotePrediction(0, 0.01f, false, null, -1, -1, Float.NEGATIVE_INFINITY),
                    RawQuotePrediction(1, 0.01f, false, "周晓晓", 5, 8, 12.0f),
                ),
                corefLogits = arrayOf(
                    floatArrayOf(2.0f, -1e4f),
                    // P1 = exp(1.6)/(exp(1.6)+exp(0)) = 0.832, 但 margin = 1.6 < 2.5 (STRICT 拦截)
                    floatArrayOf(1.6f, 0.0f),
                ),
            )
            val offRes = SpeakerV5ClusterDecoder.decodeScene(
                qTextsA, "", listOf(winWeakBack), resolver, Config.STRICT_92.copy(backAnchor = BackAnchorMode.OFF)
            )
            assertEquals("backAnchor=OFF 必拦截显式句回并纯隐式簇", 2, offRes.clusters.size)
            val strictWeakRes = SpeakerV5ClusterDecoder.decodeScene(
                qTextsA, "", listOf(winWeakBack), resolver, Config.STRICT_92.copy(backAnchor = BackAnchorMode.STRICT)
            )
            assertEquals("backAnchor=STRICT 在 margin=1.6 < 2.5 时必须拦截", 2, strictWeakRes.clusters.size)

            val winStrongBack = winWeakBack.copy(
                corefLogits = arrayOf(
                    floatArrayOf(2.0f, -1e4f),
                    floatArrayOf(3.5f, 0.0f), // P1=0.971 >= 0.70, margin=3.5 >= 2.5, 无竞争者 -> STRICT 放行
                )
            )
            val strictStrongRes = SpeakerV5ClusterDecoder.decodeScene(
                qTextsA, "", listOf(winStrongBack), resolver, Config.STRICT_92.copy(backAnchor = BackAnchorMode.STRICT)
            )
            assertEquals("backAnchor=STRICT 达标时允许回锚救回纯隐式前句", 1, strictStrongRes.clusters.size)
            assertEquals(DialogRole.FEMALE, strictStrongRes.quotes.getValue(0).predVoice)

            // 场景 B：compMargin 竞争测试 —— C1(score=4.0) 与 C2(score=3.5) 仅差 0.5 < 1.0，必须保持单簇，绝不能退选 C2！
            val qTextsB = mapOf(0 to "甲说。", 1 to "乙说。", 2 to "不知谁说。")
            val winCompTie = WindowPredictionInput(
                windowIndex = 0,
                start = 0,
                end = 3,
                actualOverlap = 0,
                quoteQIdx = intArrayOf(0, 1, 2),
                quotes = listOf(
                    RawQuotePrediction(0, 0.01f, false, "周晓晓", 0, 3, 12.0f),
                    RawQuotePrediction(1, 0.01f, false, "陈野", 8, 10, 12.0f),
                    RawQuotePrediction(2, 0.01f, false, null, -1, -1, Float.NEGATIVE_INFINITY),
                ),
                corefLogits = arrayOf(
                    floatArrayOf(2.0f, -1e4f, -1e4f),
                    floatArrayOf(-5.0f, 2.0f, -1e4f),
                    // C1=q0 (4.0, P=0.619), C2=q1 (3.5, P=0.376), diag=0.0 -> gap = 0.5 < compMargin(1.0)
                    floatArrayOf(4.0f, 3.5f, 0.0f),
                ),
            )
            val tieRes = SpeakerV5ClusterDecoder.decodeScene(qTextsB, "", listOf(winCompTie), resolver, Config.STRICT_92)
            assertEquals("compMargin 不过线时 q2 必须保持单簇，绝不能退选 C2", 3, tieRes.clusters.size)
            assertEquals(DialogRole.NARRATION, tieRes.quotes.getValue(2).predVoice)

            // 同组 logits 拉开差距到 1.5 >= compMargin(1.0) 时顺利并入 C1（周晓晓 FEMALE）
            val winCompClear = winCompTie.copy(
                corefLogits = arrayOf(
                    floatArrayOf(2.0f, -1e4f, -1e4f),
                    floatArrayOf(-5.0f, 2.0f, -1e4f),
                    floatArrayOf(4.0f, 2.5f, 0.0f),
                )
            )
            val clearRes = SpeakerV5ClusterDecoder.decodeScene(qTextsB, "", listOf(winCompClear), resolver, Config.STRICT_92)
            assertEquals(2, clearRes.clusters.size)
            assertEquals(DialogRole.FEMALE, clearRes.quotes.getValue(2).predVoice)
        }

        // 7.7 compMargin 防孤岛雪崩分裂回归（复现真实 xlgl_ch126 Q23 / Ch42 Q12 + 反向异人安全守卫 dfdg_ch045 Q18）
        run {
            val resolver = SceneTableSpanResolver(
                characterGenders = mapOf("铁狮" to CharacterGender.MALE, "周晓晓" to CharacterGender.FEMALE),
            )
            // 场景 C1（xlgl_ch126 Q23 真例）：q0 为无锚点残留孤岛，q1/q2 为显式“铁狮”同簇，
            // q3 对铁狮簇单句最高 logit(2.68) 严格高于无锚点孤岛 q0(2.44)，虽 LSE 差 0.85 < 1.20，
            // 但弱无锚点孤岛不得卡死有锚点主簇，q3 必须顺利并入“铁狮”男声簇！
            val qTextsC1 = mapOf(0 to "家里人多。", 1 to "后来我爸生病了。", 2 to "很多人都得了这病。", 3 to "矿上给了一笔钱。")
            val winC1 = WindowPredictionInput(
                windowIndex = 0,
                start = 0,
                end = 4,
                actualOverlap = 0,
                quoteQIdx = intArrayOf(0, 1, 2, 3),
                quotes = listOf(
                    RawQuotePrediction(0, 0.01f, false, null, -1, -1, Float.NEGATIVE_INFINITY),
                    RawQuotePrediction(1, 0.01f, false, "铁狮", 0, 2, 12.0f),
                    RawQuotePrediction(2, 0.01f, false, "铁狮", 10, 12, 12.0f),
                    RawQuotePrediction(3, 0.01f, false, null, -1, -1, Float.NEGATIVE_INFINITY),
                ),
                corefLogits = arrayOf(
                    floatArrayOf(2.0f, -1e4f, -1e4f, -1e4f),
                    floatArrayOf(-5.0f, 2.0f, -1e4f, -1e4f),
                    floatArrayOf(-5.0f, 3.0f, 0.0f, -1e4f),
                    floatArrayOf(2.44f, 2.68f, 2.51f, 0.0f),
                ),
            )
            val resC1 = SpeakerV5ClusterDecoder.decodeScene(qTextsC1, "", listOf(winC1), resolver, Config.STRICT_93)
            assertEquals("弱无锚点孤岛不得卡死显式铁狮簇", resC1.quotes.getValue(1).clusterId, resC1.quotes.getValue(3).clusterId)
            assertEquals(DialogRole.MALE, resC1.quotes.getValue(3).predVoice)

            // 场景 C2（反向安全守卫，复现 dfdg_ch045 Q18）：q0/q1 为“周晓晓”(FEMALE)，q2 为无锚点真异人（男），
            // q3 对无锚点异人 q2 的单句最高 logit(4.32) >= 周晓晓簇最高单句 logit(4.31)，
            // 说明模型真心怀疑 q3 是无锚点异人说的话，compMargin 必须严格拦截防播错男女声！
            val qTextsC2 = mapOf(0 to "怎么老往那边看。", 1 to "你说吧。", 2 to "我有些遗憾。", 3 to "怎么不会禁言术呢。")
            val winC2 = WindowPredictionInput(
                windowIndex = 0,
                start = 0,
                end = 4,
                actualOverlap = 0,
                quoteQIdx = intArrayOf(0, 1, 2, 3),
                quotes = listOf(
                    RawQuotePrediction(0, 0.01f, false, "周晓晓", 0, 3, 12.0f),
                    RawQuotePrediction(1, 0.01f, false, "周晓晓", 10, 13, 12.0f),
                    RawQuotePrediction(2, 0.01f, false, null, -1, -1, Float.NEGATIVE_INFINITY),
                    RawQuotePrediction(3, 0.01f, false, null, -1, -1, Float.NEGATIVE_INFINITY),
                ),
                corefLogits = arrayOf(
                    floatArrayOf(2.0f, -1e4f, -1e4f, -1e4f),
                    floatArrayOf(3.0f, 0.0f, -1e4f, -1e4f),
                    floatArrayOf(-5.0f, -5.0f, 2.0f, -1e4f),
                    floatArrayOf(4.31f, 4.08f, 4.32f, 0.0f),
                ),
            )
            val resC2 = SpeakerV5ClusterDecoder.decodeScene(qTextsC2, "", listOf(winC2), resolver, Config.STRICT_93)
            assertEquals("无锚点异人单句 logit >= c1 时 compMargin 必须严格拦截防错播女声", 3, resC2.clusters.size)
            assertEquals(DialogRole.NARRATION, resC2.quotes.getValue(3).predVoice)

            // 场景 C3（Ch42 Q10/Q11/Q12 连段独白）：两个无锚点孤岛 q0/q1 存在时，q2(3.64 vs 3.46) 不再被弱孤岛 q1 互卡裂成 3 簇
            val qTextsC3 = mapOf(0 to "算了，物资分了吧。", 1 to "铁狮还没醒。", 2 to "就由老李代替。")
            val winC3 = WindowPredictionInput(
                windowIndex = 0,
                start = 0,
                end = 3,
                actualOverlap = 0,
                quoteQIdx = intArrayOf(0, 1, 2),
                quotes = listOf(
                    RawQuotePrediction(0, 0.01f, false, null, -1, -1, Float.NEGATIVE_INFINITY),
                    RawQuotePrediction(1, 0.01f, false, null, -1, -1, Float.NEGATIVE_INFINITY),
                    RawQuotePrediction(2, 0.01f, false, null, -1, -1, Float.NEGATIVE_INFINITY),
                ),
                corefLogits = arrayOf(
                    floatArrayOf(2.0f, -1e4f, -1e4f),
                    floatArrayOf(-5.0f, 2.0f, -1e4f),
                    floatArrayOf(3.64f, 3.46f, 0.0f),
                ),
            )
            val resC3 = SpeakerV5ClusterDecoder.decodeScene(qTextsC3, "", listOf(winC3), resolver, Config.STRICT_93)
            assertEquals("连段无锚点独白 q2 应并入主簇 q0 而非雪崩分裂", resC3.quotes.getValue(0).clusterId, resC3.quotes.getValue(2).clusterId)
            assertEquals(2, resC3.clusters.size)
        }
    }

    // -------------------------------------------------------------------------
    // 8. SpeakerV5DialogScriptEngine 端侧集成：懒推理 / Fix-2 防代词入表 / tail2 / 括号 / 缓存失效 / 空兜底
    // -------------------------------------------------------------------------
    @Test
    fun test08_speakerV5DialogScriptEngineLazyWindowBookStoreCacheAndTail2() {
        val tokenizer = loadRealTokenizer()
        val store = BookCharacterGenderStore()
        val bookId = "bookV5"
        store.setManualRole(bookId, "周晓晓", DialogRole.FEMALE)
        store.setManualRole(bookId, "陈野", DialogRole.MALE)

        // 8a. 唯一 2 字尾名 tail2 查表 + 多候选歧义拒判
        val tail2Unique = store.resolveSpeakerWithTrace(bookId, "晓晓")
        assertEquals(DialogRole.FEMALE, tail2Unique.role)
        assertEquals("tail2", tail2Unique.source)
        assertEquals("周晓晓", tail2Unique.canonicalKey)

        // 再加入另一位以“晓晓”结尾的 3 字角色“林晓晓” -> 立即拒判为 unknown，绝不乱猜
        val ambigBook = "bookTail2Ambig"
        store.setManualRole(ambigBook, "周晓晓", DialogRole.FEMALE)
        store.setManualRole(ambigBook, "林晓晓", DialogRole.MALE)
        val tail2Ambig = store.resolveSpeakerWithTrace(ambigBook, "晓晓")
        assertNull("存在两个 3 字角色同尾名时 tail2 必须拒判", tail2Ambig.role)

        // 8b. 复数代词解析且 recordOnnxSpeaker 拒绝全部 5 个代词
        assertEquals(DialogRole.FEMALE, store.resolveSpeakerWithTrace(bookId, "她们").role)
        assertEquals(DialogRole.MALE, store.resolveSpeakerWithTrace(bookId, "他们").role)
        assertNull(store.resolveSpeakerWithTrace(bookId, "它们").role)
        for (p in listOf("他", "她", "他们", "她们", "它们")) {
            assertNull("Fix-2: 代词 $p 绝不能写入 BookCharacterGenderStore", store.recordOnnxSpeaker(bookId, p))
        }

        // 8c. 构造超过 16 句对白（保证打包为 >= 2 个动态窗口）验证懒推理、Fix-2 保护、括号匹配与缓存失效
        val sb = StringBuilder()
        sb.appendLine("周晓晓轻声道：“第一组开篇（压低声音）马上出发。”")
        sb.appendLine("她们齐声道：“好的，这就来！”")
        sb.appendLine("“第三句隐式应答，跟着前面继续说。”")
        for (i in 4..20) {
            sb.appendLine("陈野沉声道：“第${i}句长对白内容，确保整章至少拆成两个五百一十二词元窗口。”")
        }
        val rawChapter = sb.toString().trim()
        val allSentences = rawChapter.lines()

        var predictCalls = 0
        val predictor = object : DialogWindowPredictor {
            override fun predictWindow(window: SpeakerV5WindowEncoder.EncodedWindow): OnnxDialogClassifier.WindowOutput {
                predictCalls++
                val k = window.k
                val s = window.seqLen
                val typeLogits = Array(k) { floatArrayOf(4.0f, -4.0f) }
                val narrProbs = FloatArray(k) { OnnxDialogClassifier.softmaxNarrationProb(4.0f, -4.0f) }
                val startLogits = Array(k) { FloatArray(s) { -10f } }
                val endLogits = Array(k) { FloatArray(s) { -10f } }
                val corefLogits = Array(k) { r -> FloatArray(k) { c -> if (c > r) -1e4f else if (c == r) 2.0f else -5.0f } }

                for (i in 0 until k) {
                    val u1 = window.quoteStartPos[i].toInt()
                    startLogits[i][u1] = 0f
                    endLogits[i][u1] = 0f
                    val qi = window.quoteQIdx[i]
                    val targetWord = when (qi) {
                        0 -> "周晓晓"
                        1 -> "她们"
                        2 -> null // 隐式句，靠 Coref 连回 q0(周晓晓)
                        else -> "陈野"
                    }
                    if (targetWord != null) {
                        // 在本句合法 spanMask 范围内找 targetWord 的起始与结束 token
                        for (pos in 1 until s - 1) {
                            if (window.spanMask[i][pos] != 1L || pos == u1) continue
                            val cs = window.absCharStarts[pos]
                            if (cs < 0 || cs + targetWord.length > window.sourceText.length) continue
                            if (window.sourceText.regionMatches(cs, targetWord, 0, targetWord.length)) {
                                val endPos = (pos until minOf(s - 1, pos + 6)).firstOrNull { ep ->
                                    window.spanMask[i][ep] == 1L && window.absCharEnds[ep] == cs + targetWord.length
                                }
                                if (endPos != null) {
                                    startLogits[i][pos] = 6.0f
                                    endLogits[i][endPos] = 6.0f
                                    break
                                }
                            }
                        }
                    } else if (i >= 2) {
                        // q2 隐式强连回 q0（周晓晓）
                        corefLogits[i][0] = 6.0f
                        corefLogits[i][i] = 0.0f
                    }
                }
                return OnnxDialogClassifier.WindowOutput(typeLogits, narrProbs, startLogits, endLogits, corefLogits)
            }
        }

        val engine = SpeakerV5DialogScriptEngine(
            tokenizer = tokenizer,
            predictor = predictor,
            bookGenderStore = store,
            config = Config.STRICT_93,
        )

        // prepareChapter 零推理！
        engine.prepareChapter("$bookId#1", allSentences, rawChapterText = rawChapter)
        assertEquals("prepareChapter 绝不能同步阻塞执行 ONNX 推理", 0, predictCalls)
        assertTrue("20 句章节应拆成 >= 2 个窗口，实际=${engine.totalWindowCount("$bookId#1")}", engine.totalWindowCount("$bookId#1") >= 2)
        assertEquals(0, engine.decodedWindowCount("$bookId#1"))

        // 首组仅含前 3 句（含括号清洗后的第 0 句）：应仅触发窗口 0（1 次推理），不提前推窗口 1！
        val group0Cleaned = listOf(
            "周晓晓轻声道：“第一组开篇马上出发。”",
            "她们齐声道：“好的，这就来！”",
            "“第三句隐式应答，跟着前面继续说。”",
        )
        val p0 = engine.parseGroup("$bookId#1", group0Cleaned, 110, multiRoleEnabled = true, dualGender = true) { s, _ -> listOf(s) }
        assertEquals("首组仅命中窗口 0，应仅推理 1 次", 1, predictCalls)
        assertEquals(1, engine.decodedWindowCount("$bookId#1"))

        val q0Piece = p0.first { "第一组开篇" in it.text }
        val q1Piece = p0.first { "好的，这就来" in it.text }
        val q2Piece = p0.first { "第三句隐式应答" in it.text }
        assertEquals("跳过括号后第 0 句仍命中槽位并由周晓晓判 FEMALE", DialogRole.FEMALE, q0Piece.role)
        assertEquals("单条复数代词“她们”pf=1 应保守回退 NARRATION", DialogRole.NARRATION, q1Piece.role)
        assertEquals("第 2 句隐式对白经 Coref 并入周晓晓簇应判 FEMALE", DialogRole.FEMALE, q2Piece.role)

        // 核验“她们”绝对没有被写入 BookCharacterGenderStore
        val listedNames = store.listCharacters(bookId).map { it.name }.toSet()
        assertFalse("Fix-2: “她们”绝不能进入角色表", "她们" in listedNames)
        assertTrue("显式实名“周晓晓”应在角色表中", "周晓晓" in listedNames)

        // 重复解析首组完全命中缓存，不增加推理次数
        engine.parseGroup("$bookId#1", group0Cleaned, 110, multiRoleEnabled = true, dualGender = true) { s, _ -> listOf(s) }
        assertEquals(1, predictCalls)

        // 播到末尾第 20 句（位于窗口 1）：按需推窗口 1，陈野判 MALE
        val tailGroup = listOf(allSentences.last())
        val pTail = engine.parseGroup("$bookId#1", tailGroup, 110, multiRoleEnabled = true, dualGender = true) { s, _ -> listOf(s) }
        assertEquals(2, predictCalls)
        assertEquals(DialogRole.MALE, pTail.last().role)

        // 手动修改“陈野”为女声并 invalidateBookCache 后：
        // 1. 立刻按最新角色表重算为 FEMALE（即使不重调 prepareChapter 也能直接生效）；
        // 2. 复用已缓存的原始 WindowOutput，绝不重复触发 ONNX 推理，也不重复累加 speakerCount！
        val chenSpeakerCountBefore = store.listCharacters(bookId).first { it.name == "陈野" }.speakerCount
        store.setManualRole(bookId, "陈野", DialogRole.FEMALE)
        engine.invalidateBookCache(bookId)
        val pTailAfter = engine.parseGroup("$bookId#1", tailGroup, 110, multiRoleEnabled = true, dualGender = true) { s, _ -> listOf(s) }
        assertEquals("手动更正并刷新缓存后，陈野对白应立刻变为 FEMALE", DialogRole.FEMALE, pTailAfter.last().role)
        assertEquals("invalidateBookCache 仅重置 CPU 解码器，绝不应重复触发 ONNX 推理", 2, predictCalls)
        assertEquals(
            "重解缓存窗口时绝不应重复累加陈野的 speakerCount",
            chenSpeakerCountBefore,
            store.listCharacters(bookId).first { it.name == "陈野" }.speakerCount,
        )

        // 热切换档位（Strict93 -> Strict92）应复用缓存 WindowOutput，零额外 ONNX 推理，重复切同档位返回 false
        assertTrue(engine.updateConfig(Config.STRICT_92))
        assertFalse(engine.updateConfig(Config.STRICT_92))
        val pAfterPresetSwitch = engine.parseGroup("$bookId#1", tailGroup, 110, multiRoleEnabled = true, dualGender = true) { s, _ -> listOf(s) }
        assertEquals(DialogRole.FEMALE, pAfterPresetSwitch.last().role)
        assertEquals("热切换档位应复用原始模型输出，绝不重跑 ONNX", 2, predictCalls)

        // 8d. 预测器返回 null 时平滑回退规则引擎不崩溃
        val failingEngine = SpeakerV5DialogScriptEngine(
            tokenizer = tokenizer,
            predictor = object : DialogWindowPredictor {
                override fun predictWindow(window: SpeakerV5WindowEncoder.EncodedWindow): OnnxDialogClassifier.WindowOutput? = null
            },
            bookGenderStore = store,
        )
        val fallbackSent = listOf("他冷哼一声：“休想逃走！”")
        failingEngine.prepareChapter("bookFail#0", fallbackSent)
        val fbPieces = failingEngine.parseGroup("bookFail#0", fallbackSent, 110, multiRoleEnabled = true, dualGender = true) { s, _ -> listOf(s) }
        assertTrue("ONNX 返回空时应平滑回退规则引擎判 MALE", fbPieces.any { it.role == DialogRole.MALE })
    }

    // -------------------------------------------------------------------------
    // 9. 可选真机/桌面 ONNX Runtime 5 案数值 Parity（传入 -Dlreader.speaker.onnx=<path> 即激活）
    // -------------------------------------------------------------------------
    @Test
    fun test09_optionalRealOnnxRuntimeParityAcrossAll5GoldenCases() {
        val modelPath = System.getProperty("lreader.speaker.onnx")
        val modelFile = modelPath?.let { File(it) }
        assumeTrue(
            "跳过实机 ORT 数值核对（传入 -Dlreader.speaker.onnx=<speaker.int8.onnx路径> 可开启）",
            modelFile != null && modelFile.isFile,
        )

        val cases = loadGoldenCases()
        val clf = OnnxDialogClassifier(context = null, modelFile = modelFile)
        try {
            for (gc in cases) {
                val sid = gc.getValue("scene_id").jsonPrimitive.content
                val ids = gc.getValue("input_ids").jsonArray.map { it.jsonPrimitive.long }.toLongArray()
                val attn = gc.getValue("attention_mask").jsonArray.map { it.jsonPrimitive.long }.toLongArray()
                val types = gc.getValue("token_type_ids").jsonArray.map { it.jsonPrimitive.long }.toLongArray()
                val qs = gc.getValue("quote_start_pos").jsonArray.map { it.jsonPrimitive.long }.toLongArray()
                val qe = gc.getValue("quote_end_pos").jsonArray.map { it.jsonPrimitive.long }.toLongArray()
                val qm = gc.getValue("quote_mask").jsonArray.map { it.jsonPrimitive.long }.toLongArray()
                val smArr = gc.getValue("span_mask").jsonArray
                val sm = Array(smArr.size) { r ->
                    smArr[r].jsonArray.map { it.jsonPrimitive.long }.toLongArray()
                }

                val out = clf.predictWindow(ids, attn, types, qs, qe, qm, sm)
                assertNotNull("$sid predictWindow returned null", out)
                out!!

                val goldType = jsonToFloatMatrix(gc.getValue("type_logits").jsonArray)
                val goldStart = jsonToFloatMatrix(gc.getValue("start_logits").jsonArray)
                val goldEnd = jsonToFloatMatrix(gc.getValue("end_logits").jsonArray)
                val goldCoref = jsonToFloatMatrix(gc.getValue("coref_logits").jsonArray)

                fun assertMatrixClose(label: String, expected: Array<FloatArray>, actual: Array<FloatArray>, tol: Float) {
                    assertEquals("$label rows", expected.size, actual.size)
                    var maxDiff = 0f
                    for (r in expected.indices) {
                        assertEquals("$label cols@$r", expected[r].size, actual[r].size)
                        for (c in expected[r].indices) {
                            assertTrue("$label[$r,$c] finite", actual[r][c].isFinite())
                            val d = abs(expected[r][c] - actual[r][c])
                            if (d > maxDiff) maxDiff = d
                        }
                    }
                    assertTrue("$label maxAbsDiff=$maxDiff exceeded tol=$tol", maxDiff <= tol)
                }

                // 不同小版本 ORT INT8 GEMM 允许轻微舍入差异，严格禁止 NaN/错轴/大幅漂移
                assertMatrixClose("$sid type_logits", goldType, out.typeLogits, tol = 0.25f)
                assertMatrixClose("$sid start_logits", goldStart, out.startLogits, tol = 0.60f)
                assertMatrixClose("$sid end_logits", goldEnd, out.endLogits, tol = 0.60f)
                assertMatrixClose("$sid coref_logits", goldCoref, out.corefLogits, tol = 0.60f)
            }
        } finally {
            clf.close()
        }
    }
}
