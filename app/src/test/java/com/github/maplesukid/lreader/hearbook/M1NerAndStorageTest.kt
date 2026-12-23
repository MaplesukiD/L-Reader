package com.github.maplesukid.lreader.hearbook

import com.github.maplesukid.lreader.hearbook.audio.CharacterGender
import com.github.maplesukid.lreader.hearbook.audio.GenderScorer
import com.github.maplesukid.lreader.hearbook.audio.NerChunkTokenizer
import com.github.maplesukid.lreader.hearbook.audio.NerChunkTokenizer.EntityKind
import com.github.maplesukid.lreader.hearbook.audio.OnnxDialogScriptEngine
import com.github.maplesukid.lreader.hearbook.audio.WordPieceTokenizer
import com.github.maplesukid.tts.local.DialogClassifierStorage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.exp

class M1NerAndStorageTest {

    private fun testWordPiece(): WordPieceTokenizer = WordPieceTokenizer(
        mapOf(
            "[unused1]" to 1,
            "[unused2]" to 2,
            "[unused3]" to 3,
            "[unused4]" to 4,
            "[UNK]" to 100,
            "[CLS]" to 101,
            "[SEP]" to 102,
            "“" to 200,
            "”" to 201,
            "林" to 202,
            "清" to 203,
            "寒" to 204,
            "说" to 205,
            "道" to 206,
            "亚" to 207,
            "历" to 208,
            "山" to 209,
            "大" to 210,
            "头" to 211,
            "村" to 212,
            "长" to 213,
            "书" to 214,
            "生" to 215,
            "昂" to 216,
            "霄" to 217,
            "二" to 218,
            "【" to 219,
            "】" to 220,
            "笑" to 221,
            "苏" to 222,
            "曼" to 223,
            "李" to 224,
            "明" to 225,
            "看" to 226,
            "着" to 227,
            "她" to 228,
            "他" to 229,
            "a" to 230,
            "##b" to 231,
            "##c" to 232,
            "z" to 233,
        )
    )

    private fun loadGoldenRoot() =
        Json.parseToJsonElement(
            javaClass.getResourceAsStream("/golden_vectors.json")
                ?.bufferedReader(Charsets.UTF_8)
                ?.use { it.readText() }
                ?: error("missing test resource golden_vectors.json")
        ).jsonObject

    @Test
    fun storageManifestConstantsMatchPublishedPackAndSha256HelperWorks() {
        assertEquals("MaplesukiD/lreader-dialog-gender-onnx", DialogClassifierStorage.MODEL_REPO)
        assertEquals(4, DialogClassifierStorage.PACK_FILES.size)
        assertEquals(59_823_160L, DialogClassifierStorage.NER_BYTES)
        assertEquals("5dfacc6b230380476a22142c4c5f96ed251c9a5458b8f8b8f81de6dfb168a8c8", DialogClassifierStorage.NER_SHA256)
        assertEquals(102_992_402L, DialogClassifierStorage.GENDER_BYTES)
        assertEquals("3a06e567bc9261c6a5da43d648b37e169041e16cb2fdcdf583ea47b6d8f1fdad", DialogClassifierStorage.GENDER_SHA256)
        assertEquals(102_997_517L, DialogClassifierStorage.SPEAKER_BYTES)
        assertEquals("72b89fceb2b85a904b5f24c2ff12169313b9876658c7f2ceda79473f47abf06a", DialogClassifierStorage.SPEAKER_SHA256)
        assertEquals(109_540L, DialogClassifierStorage.VOCAB_BYTES)
        assertEquals("45bbac6b341c319adc98a532532882e91a9cefc0329aa57bac9ae761c27b291c", DialogClassifierStorage.VOCAB_SHA256)
        assertEquals(265_922_619L, DialogClassifierStorage.TOTAL_PACK_BYTES)
        assertEquals("5dfacc6b_3a06e567_72b89fce", DialogClassifierStorage.MODEL_PACK_ID)

        val tmp = File.createTempFile("lreader_sha_test", ".bin")
        try {
            tmp.writeBytes("abc".toByteArray(Charsets.UTF_8))
            val expected = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
            assertEquals(expected, DialogClassifierStorage.sha256Hex(tmp))
            assertTrue(DialogClassifierStorage.verifyFile(tmp, 3L, expected))
            assertFalse(DialogClassifierStorage.verifyFile(tmp, 4L, expected))
            assertFalse(DialogClassifierStorage.verifyFile(tmp, 3L, "0".repeat(64)))
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun preprocessMatchesGoldenPreprocessCasesAndSplitsByTokenBoundary() {
        val root = loadGoldenRoot()
        val cases = root["preprocess_cases"]!!.jsonArray
        assertEquals(3, cases.size)
        for (elem in cases) {
            val obj = elem.jsonObject
            val name = obj["name"]!!.jsonPrimitive.content
            val input = obj["input"]!!.jsonPrimitive.content
            // 第 3 条 long_line_no_tail_loss 只含超长行分块字段，预处理字段见前两条
            if ("sanitized" !in obj) continue
            val expectedSan = obj["sanitized"]!!.jsonPrimitive.content
            val expectedNorm = obj["normalized_quotes"]!!.jsonPrimitive.content
            val expectedComp = obj["compressed"]!!.jsonPrimitive.content
            assertEquals("$name sanitized", expectedSan, WordPieceTokenizer.sanitize(input))
            assertEquals("$name normalized_quotes", expectedNorm, WordPieceTokenizer.normalizeQuotes(expectedSan))
            assertEquals("$name compressed", expectedComp, NerChunkTokenizer.compressQuotes(input))
        }

        // 专门验证非纯中文多子词超长无标点行：按 token 边界切分绝不丢尾 token
        val tok = NerChunkTokenizer(testWordPiece())
        val longMultiSubword = "abc ".repeat(110) + "z" // 110*3 + 1 = 331 tokens (> 222)
        val chunks = tok.packChapterChunks(longMultiSubword)
        assertTrue("应切分为 >=2 个 chunk，实际=${chunks.size}", chunks.size >= 2)
        for (c in chunks) {
            assertTrue("chunk 长度不得超过 224，实际=${c.inputIds.size}", c.inputIds.size <= NerChunkTokenizer.MAX_SEQ_LEN)
            assertEquals(101L, c.inputIds.first())
            assertEquals(102L, c.inputIds.last())
        }
        val allBodyIds = chunks.flatMap { it.inputIds.slice(1 until it.inputIds.size - 1) }
        assertEquals("尾部标记 token z(233) 绝对不能丢失", 233L, allBodyIds.last())
        assertEquals("总 body token 数应完整无损", 331, allBodyIds.size)
    }

    @Test
    fun decodeBio5ClassHandlesPerAndRoleAndMatchesGoldenDecodeCases() {
        val root = loadGoldenRoot()
        val decodeCases = root["ner_decode_cases"]!!.jsonArray
        assertEquals(3, decodeCases.size)
        for (elem in decodeCases) {
            val obj = elem.jsonObject
            val name = obj["name"]!!.jsonPrimitive.content
            val rows = obj["logits"]!!.jsonArray
            val logits = Array(rows.size) { i -> FloatArray(5) { c -> rows[i].jsonArray[c].jsonPrimitive.float } }
            val tags = NerChunkTokenizer.decodeLegalTagSequence(logits).toList()
            when (name) {
                "isolated_I_PER_blocked" -> assertEquals(listOf(0, 0), tags)
                "PER_then_ROLE_allowed" -> assertEquals(listOf(1, 2, 3, 4), tags)
                "ROLE_I_blocked_after_PER_I" -> assertEquals(listOf(3, 0), tags)
            }
        }

        val tok = NerChunkTokenizer(testWordPiece())
        val chunk = tok.encodeChunk("亚历山大大头村长【昂霄】")
        val logits = Array(chunk.inputIds.size) { floatArrayOf(6f, -3f, -3f, -3f, -3f) }
        // 亚历山大 -> B-PER I-PER I-PER I-PER
        logits[1] = floatArrayOf(-3f, 6f, -3f, -3f, -3f)
        logits[2] = floatArrayOf(-3f, -3f, 6f, -3f, -3f)
        logits[3] = floatArrayOf(-3f, -3f, 6f, -3f, -3f)
        logits[4] = floatArrayOf(-3f, -3f, 6f, -3f, -3f)
        // 大头村长 -> B-ROLE I-ROLE I-ROLE I-ROLE
        logits[5] = floatArrayOf(-3f, -3f, -3f, 6f, -3f)
        logits[6] = floatArrayOf(-3f, -3f, -3f, -3f, 6f)
        logits[7] = floatArrayOf(-3f, -3f, -3f, -3f, 6f)
        logits[8] = floatArrayOf(-3f, -3f, -3f, -3f, 6f)
        // 【昂霄】 -> 去括号后保留 PER 昂霄
        logits[9] = floatArrayOf(-3f, 6f, -3f, -3f, -3f)
        logits[10] = floatArrayOf(-3f, -3f, 6f, -3f, -3f)
        logits[11] = floatArrayOf(-3f, -3f, 6f, -3f, -3f)
        logits[12] = floatArrayOf(-3f, -3f, 6f, -3f, -3f)

        val entities = NerChunkTokenizer.decodeBioEntities(chunk, logits, minAvgProb = 0.85f)
        assertEquals(
            listOf("亚历山大" to EntityKind.PER, "大头村长" to EntityKind.ROLE, "昂霄" to EntityKind.PER),
            entities.map { it.text to it.kind },
        )
        assertEquals("阿·斯", NerChunkTokenizer.cleanEntityName("阿·斯", EntityKind.PER))
        assertNull(NerChunkTokenizer.cleanEntityName("二", EntityKind.PER))
        assertNull(NerChunkTokenizer.cleanEntityName("书生", EntityKind.PER))
        assertEquals("族长夫人", NerChunkTokenizer.cleanEntityName("族长夫人", EntityKind.ROLE))
    }

    @Test
    fun goldenVectorsNerGenderSpeakerRound2AlignCleanly() {
        val root = loadGoldenRoot()

        // 1. NER 5 类黄金向量：无非法转移，且解码实体数等于合法 B-PER + B-ROLE 数
        val nerArr = root["ner_cases"]!!.jsonArray
        assertEquals(2, nerArr.size)
        for (elem in nerArr) {
            val obj = elem.jsonObject
            val ids = obj["input_ids"]!!.jsonArray.map { it.jsonPrimitive.int.toLong() }.toLongArray()
            val mask = obj["attention_mask"]!!.jsonArray.map { it.jsonPrimitive.int.toLong() }.toLongArray()
            val logitsJson = obj["bio_logits"]!!.jsonArray
            assertEquals(ids.size, mask.size)
            assertEquals(ids.size, logitsJson.size)
            assertEquals(101L, ids.first())
            assertEquals(102L, ids.last())
            val logits = Array(logitsJson.size) { i ->
                FloatArray(5) { c -> logitsJson[i].jsonArray[c].jsonPrimitive.float }
            }
            val legal = NerChunkTokenizer.decodeLegalTagSequence(logits)
            for (i in 1 until legal.size) {
                when (legal[i]) {
                    NerChunkTokenizer.LABEL_I_PER -> assertTrue(
                        legal[i - 1] == NerChunkTokenizer.LABEL_B_PER || legal[i - 1] == NerChunkTokenizer.LABEL_I_PER
                    )
                    NerChunkTokenizer.LABEL_I_ROLE -> assertTrue(
                        legal[i - 1] == NerChunkTokenizer.LABEL_B_ROLE || legal[i - 1] == NerChunkTokenizer.LABEL_I_ROLE
                    )
                }
            }
            val dummyText = "人".repeat((ids.size - 2).coerceAtLeast(0))
            val starts = IntArray(ids.size) { if (it == 0 || it == ids.size - 1) -1 else it - 1 }
            val ends = IntArray(ids.size) { if (it == 0 || it == ids.size - 1) -1 else it }
            val chunk = NerChunkTokenizer.EncodedChunk(ids, mask, starts, ends, dummyText)
            val spans = NerChunkTokenizer.decodeBioEntities(chunk, logits, minAvgProb = 0f, applyMinimalFilter = false)
            var expectedStarts = 0
            for (i in 1 until ids.size - 1) {
                if (legal[i] == NerChunkTokenizer.LABEL_B_PER || legal[i] == NerChunkTokenizer.LABEL_B_ROLE) expectedStarts++
            }
            assertEquals(expectedStarts, spans.size)
        }

        // 2. Gender 黄金向量：marker 位置指向 [unused3]/[unused4]，A1-Clean-Drop T=1.2f 校准打分与期望男女一致
        assertEquals("A1-Clean-Drop 校准温度必须对齐 1.2f", 1.2f, GenderScorer.TEMPERATURE, 1e-6f)
        val genderArr = root["gender_cases"]!!.jsonArray
        assertEquals(2, genderArr.size)
        for ((idx, elem) in genderArr.withIndex()) {
            val obj = elem.jsonObject
            val ids = obj["input_ids"]!!.jsonArray.map { it.jsonPrimitive.int.toLong() }
            val mask = obj["attention_mask"]!!.jsonArray.map { it.jsonPrimitive.int.toLong() }
            val markers = obj["marker_positions"]!!.jsonArray.map { it.jsonPrimitive.int }
            val logits = obj["gender_logits"]!!.jsonArray.map { it.jsonPrimitive.float }.toFloatArray()
            assertEquals(ids.size, mask.size)
            assertEquals(101L, ids.first())
            assertEquals(102L, ids.last())
            assertEquals(3L, ids[markers[0]])
            assertEquals(4L, ids[markers[1]])
            val delta = GenderScorer.scoreLogits(logits)
            assertFalse("黄金样本 #$idx 不应被跳过", delta.skipped)
            val g = GenderScorer.decideGender(delta.scoreDelta, delta.effWeight)
            if (idx == 0) {
                assertEquals("苏曼（李明看着她）应判 FEMALE", CharacterGender.FEMALE, g)
                assertTrue(delta.scoreDelta > 0f)
            } else {
                assertEquals("大头村长（他点了点头）应判 MALE", CharacterGender.MALE, g)
                assertTrue(delta.scoreDelta < 0f)
            }
        }

        // 3. Speaker 黄金向量：4 输入对齐，softmax(type_logits)[1] 口径核对
        val speakerArr = root["speaker_cases"]!!.jsonArray
        assertEquals(2, speakerArr.size)
        for ((idx, elem) in speakerArr.withIndex()) {
            val obj = elem.jsonObject
            val ids = obj["input_ids"]!!.jsonArray.map { it.jsonPrimitive.int.toLong() }
            val mask = obj["attention_mask"]!!.jsonArray.map { it.jsonPrimitive.int.toLong() }
            val types = obj["token_type_ids"]!!.jsonArray.map { it.jsonPrimitive.int.toLong() }
            val spanMask = obj["span_mask"]!!.jsonArray.map { it.jsonPrimitive.int.toLong() }
            val typeLogits = obj["type_logits"]!!.jsonArray.map { it.jsonPrimitive.float }
            val startLogits = obj["start_logits"]!!.jsonArray.map { it.jsonPrimitive.float }
            val endLogits = obj["end_logits"]!!.jsonArray.map { it.jsonPrimitive.float }
            assertEquals(ids.size, mask.size)
            assertEquals(ids.size, types.size)
            assertEquals(ids.size, spanMask.size)
            assertEquals(ids.size, startLogits.size)
            assertEquals(ids.size, endLogits.size)
            assertEquals(101L, ids.first())
            assertEquals(102L, ids.last())
            val u1 = ids.indexOf(1L)
            val u2 = ids.indexOf(2L)
            assertTrue(u1 in 1 until u2)
            for (i in ids.indices) {
                assertEquals("仅 [unused1]..[unused2] token_type_ids 为 1", if (i in u1..u2) 1L else 0L, types[i])
            }
            val maxV = maxOf(typeLogits[0], typeLogits[1])
            val e0 = exp((typeLogits[0] - maxV).toDouble())
            val e1 = exp((typeLogits[1] - maxV).toDouble())
            val narrProb = (e1 / (e0 + e1)).toFloat()
            assertTrue("样本 #$idx 旁白概率应在 [0,1]", narrProb in 0f..1f)
            val clsLogit = startLogits[0] + endLogits[0]
            var bestSpanScore = Float.NEGATIVE_INFINITY
            for (s in 1 until ids.size) {
                if (spanMask[s] != 1L) continue
                val maxE = minOf(ids.size - 1, s + OnnxDialogScriptEngine.MAX_SPAN_TOKENS - 1)
                for (e in s..maxE) {
                    if (spanMask[e] != 1L) break
                    val sc = startLogits[s] + endLogits[e]
                    if (sc > bestSpanScore) bestSpanScore = sc
                }
            }
            val margin = bestSpanScore - clsLogit
            if (idx == 0) {
                assertTrue("第 0 条显式对话旁白概率应低于 0.30f，实际=$narrProb", narrProb < OnnxDialogScriptEngine.DEFAULT_NARRATION_THRESHOLD)
                assertTrue("第 0 条显式对话 margin 应 >= 4.0f，实际=$margin", margin >= OnnxDialogScriptEngine.DEFAULT_MARGIN_THRESHOLD)
            } else {
                assertTrue("第 1 条旁白引语旁白概率应 >= 0.30f，实际=$narrProb", narrProb >= OnnxDialogScriptEngine.DEFAULT_NARRATION_THRESHOLD)
            }
        }
    }

    @Test
    fun genderScorerEncodesClosestContextAppliesSkipRulesAndPriorClamp() {
        val wp = testWordPiece()
        val enc = GenderScorer.encodeMention(wp, "李明看着她", "苏曼", "他笑")
        assertEquals(3L, enc.inputIds[enc.markerPositions[0].toInt()])
        assertEquals(4L, enc.inputIds[enc.markerPositions[1].toInt()])
        assertEquals(101L, enc.inputIds.first())
        assertEquals(102L, enc.inputIds.last())

        // 超长上下文裁剪后 <= 224 且保留紧邻目标的末端/首端
        val longPrev = "林".repeat(200) + "李"
        val longNext = "他" + "笑".repeat(200)
        val trimmed = GenderScorer.encodeMention(wp, longPrev, "苏曼", longNext)
        assertEquals(GenderScorer.MAX_SEQ_LEN, trimmed.inputIds.size)
        assertEquals("应保留最靠近 target 的 prev 尾 token 李(224)", 224L, trimmed.inputIds[trimmed.markerPositions[0].toInt() - 1])
        assertEquals("应保留最靠近 target 的 next 首 token 他(229)", 229L, trimmed.inputIds[trimmed.markerPositions[1].toInt() + 1])

        // 高 pU (>=0.65) 与低证据 (<0.35) 必须跳过
        val skipU = GenderScorer.scoreLogits(floatArrayOf(5f, 0f, 0f))
        assertTrue(skipU.skipped)
        assertEquals(0f, skipU.effWeight, 1e-6f)

        val fPrior = GenderScorer.priorScoreText("本小姐妾身姑娘")
        val mPrior = GenderScorer.priorScoreText("老子本王老夫")
        assertEquals(2f, fPrior, 1e-6f)
        assertEquals(-2f, mPrior, 1e-6f)
    }

    @Test
    fun packChapterChunksWithOriginMapsBackToUncompressedQuoteContext() {
        val tok = NerChunkTokenizer(testWordPiece())
        val raw = "苏曼看着她，说道：“她看着苏曼笑。”\n  李明笑道：“她看着苏曼。”苏曼点头。"
        val (normalized, chunks) = tok.packChapterChunksWithOrigin(raw)
        assertEquals(1, chunks.size)
        val c = chunks[0]
        assertTrue("NER 块内引号必须保持压缩", "“”" in c.chunk.text)

        // 1. 首行开头实体（紧跟压缩引号前）
        val firstStart = c.chunk.text.indexOf("苏曼")
        val firstEnd = firstStart + 2
        val rFirstStart = c.rawCharStarts[firstStart]
        val rFirstEnd = c.rawCharEnds[firstEnd - 1]
        assertEquals("苏曼", normalized.substring(rFirstStart, rFirstEnd))
        val firstNext = normalized.substring(rFirstEnd, minOf(normalized.length, rFirstEnd + 20))
        assertTrue("原文 nextCtx 必须保留完整未压缩引号内容", firstNext.contains("她看着苏曼笑"))

        // 2. 第二行引号后实体（紧跟压缩引号及前导空格之后）
        val lastStart = c.chunk.text.lastIndexOf("苏曼")
        val lastEnd = lastStart + 2
        val rLastStart = c.rawCharStarts[lastStart]
        val rLastEnd = c.rawCharEnds[lastEnd - 1]
        assertEquals("苏曼", normalized.substring(rLastStart, rLastEnd))
        val lastPrev = normalized.substring(maxOf(0, rLastStart - 20), rLastStart)
        assertTrue("原文 prevCtx 必须保留前句完整未压缩引号内容", lastPrev.contains("她看着苏曼"))
    }
}
