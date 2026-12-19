package com.github.maplesukid.lreader.hearbook

import com.github.maplesukid.lreader.hearbook.audio.NerChunkTokenizer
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
            "书" to 211,
            "生" to 212,
            "昂" to 213,
            "霄" to 214,
            "二" to 215,
            "【" to 216,
            "】" to 217,
            "笑" to 218,
        )
    )

    @Test
    fun storageManifestConstantsAndSha256HelperWork() {
        assertEquals(10_619_211L, DialogClassifierStorage.M1_NER_BYTES)
        assertEquals(64, DialogClassifierStorage.M1_NER_SHA256.length)
        assertEquals(10_626_603L, DialogClassifierStorage.STAGE1_V2_BYTES)
        assertEquals(64, DialogClassifierStorage.STAGE1_V2_SHA256.length)
        assertEquals(109_540L, DialogClassifierStorage.VOCAB_BYTES)
        assertEquals(64, DialogClassifierStorage.VOCAB_SHA256.length)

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
    fun compressQuotesPreservesBoundariesAndDoesNotSwallowUnclosedLongQuote() {
        val raw = "“你好世界，这是一句台词。”林清寒说道。\n「另一句直角引号」他笑。\n“未闭合异常" + "甲".repeat(500)
        val compressed = NerChunkTokenizer.compressQuotes(raw)
        assertTrue(compressed.startsWith("“”林清寒说道。"))
        assertTrue(compressed.contains("\n“”他笑。"))
        assertTrue(compressed.contains("“未闭合异常"))
    }

    @Test
    fun packChapterChunksRespectsMaxSeqLen224AndSplitsLongParagraph() {
        val tok = NerChunkTokenizer(testWordPiece())
        val longLine = "林清寒说道。".repeat(60)
        val chunks = tok.packChapterChunks("“台词”林清寒笑。\n\n$longLine")
        assertTrue("应切分为多个 chunk", chunks.size >= 2)
        for (c in chunks) {
            assertTrue("chunk 长度不得超过 224，实际=${c.inputIds.size}", c.inputIds.size <= NerChunkTokenizer.MAX_SEQ_LEN)
            assertEquals(101L, c.inputIds.first())
            assertEquals(102L, c.inputIds.last())
            assertEquals(c.inputIds.size, c.attentionMask.size)
        }
    }

    @Test
    fun decodeBioBlocksOrphanIPerAndAppliesMinimalPostFilter() {
        val tok = NerChunkTokenizer(testWordPiece())
        val chunk = tok.encodeChunk("亚历山大，二书生【昂霄】")
        val n = chunk.inputIds.size
        val logits = Array(n) { floatArrayOf(6f, -3f, -3f) }
        // 亚历山大 -> 合法 B I I I
        logits[1] = floatArrayOf(-3f, 6f, -3f)
        logits[2] = floatArrayOf(-3f, -3f, 6f)
        logits[3] = floatArrayOf(-3f, -3f, 6f)
        logits[4] = floatArrayOf(-3f, -3f, 6f)
        // 逗号 -> O，隔断实体
        logits[5] = floatArrayOf(6f, -3f, -3f)
        // 二 -> 孤立 I-PER（前一个 token 为 O，应被合法转移拦截）
        logits[6] = floatArrayOf(-3f, -3f, 6f)
        // 书生 -> 泛称（应被最小后处理过滤）
        logits[7] = floatArrayOf(-3f, 6f, -3f)
        logits[8] = floatArrayOf(-3f, -3f, 6f)
        // 【昂霄】 -> 去括号后保留 昂霄
        logits[9] = floatArrayOf(-3f, 6f, -3f)
        logits[10] = floatArrayOf(-3f, -3f, 6f)
        logits[11] = floatArrayOf(-3f, -3f, 6f)
        logits[12] = floatArrayOf(-3f, -3f, 6f)

        val legalTags = NerChunkTokenizer.decodeLegalTagSequence(logits)
        assertEquals(NerChunkTokenizer.LABEL_O, legalTags[6])

        val entities = NerChunkTokenizer.decodeBioEntities(chunk, logits, minAvgProb = 0.85f)
        assertEquals(listOf("亚历山大", "昂霄"), entities.map { it.text })
        assertTrue(entities.all { it.avgProb > 0.99f })

        // 验证无姓氏白名单：冷门姓、冲突姓、外文名均允许，单字与泛称过滤
        assertEquals("方冷", NerChunkTokenizer.cleanEntityName("方冷"))
        assertEquals("安明", NerChunkTokenizer.cleanEntityName("安明"))
        assertEquals("克里斯蒂娜", NerChunkTokenizer.cleanEntityName("克里斯蒂娜"))
        assertNull(NerChunkTokenizer.cleanEntityName("二"))
        assertNull(NerChunkTokenizer.cleanEntityName("先"))
        assertNull(NerChunkTokenizer.cleanEntityName("书生"))
        assertNull(NerChunkTokenizer.cleanEntityName("先生"))
    }

    @Test
    fun goldenVectorsM1AndStage1V2AlignCleanly() {
        val raw = javaClass.getResourceAsStream("/golden_vectors_m1_s1v2.json")
            ?.bufferedReader(Charsets.UTF_8)
            ?.use { it.readText() }
            ?: error("missing test resource golden_vectors_m1_s1v2.json")
        val root = Json.parseToJsonElement(raw).jsonObject

        // 1. 验证 M1 黄金向量：无非法孤立 I-PER 转移，且高置信 span 可正常解码
        val m1Arr = root["m1_ner.int8"]!!.jsonArray
        assertEquals(3, m1Arr.size)
        for (elem in m1Arr) {
            val obj = elem.jsonObject
            val ids = obj["input_ids"]!!.jsonArray.map { it.jsonPrimitive.int.toLong() }.toLongArray()
            val mask = obj["attention_mask"]!!.jsonArray.map { it.jsonPrimitive.int.toLong() }.toLongArray()
            val logitsJson = obj["logits"]!!.jsonArray
            assertEquals(ids.size, mask.size)
            assertEquals(ids.size, logitsJson.size)
            assertEquals(101L, ids.first())
            assertEquals(102L, ids.last())
            val logits = Array(logitsJson.size) { i ->
                val row = logitsJson[i].jsonArray
                FloatArray(3) { c -> row[c].jsonPrimitive.float }
            }
            val legalTags = NerChunkTokenizer.decodeLegalTagSequence(logits)
            // 不得出现 O 后直接跟 I-PER 的非法序列
            for (i in 1 until legalTags.size) {
                if (legalTags[i] == NerChunkTokenizer.LABEL_I_PER) {
                    assertTrue(legalTags[i - 1] != NerChunkTokenizer.LABEL_O)
                }
            }
            // 用合成字符构造等长 chunk 验证 decodeBioEntities 提取数量与合法 B-PER 一致
            val dummyText = "人".repeat((ids.size - 2).coerceAtLeast(0))
            val starts = IntArray(ids.size) { if (it == 0 || it == ids.size - 1) -1 else it - 1 }
            val ends = IntArray(ids.size) { if (it == 0 || it == ids.size - 1) -1 else it }
            val chunk = NerChunkTokenizer.EncodedChunk(ids, mask, starts, ends, dummyText)
            val spans = NerChunkTokenizer.decodeBioEntities(chunk, logits, minAvgProb = 0.0f, applyMinimalFilter = false)
            val bCount = legalTags.countIndexed { idx, tag -> idx > 0 && idx < ids.size - 1 && tag == NerChunkTokenizer.LABEL_B_PER }
            assertEquals(bCount, spans.size)
            assertTrue("黄金样本应至少检出 1 个实体", spans.isNotEmpty())
        }

        // 2. 验证 Stage 1 v2 黄金向量：shape / 特殊 token / 旁白 softmax 概率对齐
        val s1Arr = root["stage1_span_v2b.int8"]!!.jsonArray
        assertEquals(3, s1Arr.size)
        for ((idx, elem) in s1Arr.withIndex()) {
            val obj = elem.jsonObject
            val ids = obj["input_ids"]!!.jsonArray.map { it.jsonPrimitive.int.toLong() }
            val types = obj["token_type_ids"]!!.jsonArray.map { it.jsonPrimitive.int.toLong() }
            val spanMask = obj["span_mask"]!!.jsonArray.map { it.jsonPrimitive.int.toLong() }
            val typeLogits = obj["type_logits"]!!.jsonArray.map { it.jsonPrimitive.float }
            val startLogits = obj["start_logits"]!!.jsonArray.map { it.jsonPrimitive.float }
            val endLogits = obj["end_logits"]!!.jsonArray.map { it.jsonPrimitive.float }
            assertEquals(ids.size, types.size)
            assertEquals(ids.size, spanMask.size)
            assertEquals(ids.size, startLogits.size)
            assertEquals(ids.size, endLogits.size)
            assertEquals(101L, ids.first())
            assertEquals(102L, ids.last())
            val maxV = maxOf(typeLogits[0], typeLogits[1])
            val e0 = exp((typeLogits[0] - maxV).toDouble())
            val e1 = exp((typeLogits[1] - maxV).toDouble())
            val narrProb = (e1 / (e0 + e1)).toFloat()
            if (idx == 0) {
                assertTrue("第 0 条“山海战役”应判为高旁白概率", narrProb >= 0.40f)
            } else {
                assertTrue("第 $idx 条真对白应低于 0.40f 灰度阈值", narrProb < 0.40f)
            }
        }
    }

    private inline fun IntArray.countIndexed(predicate: (Int, Int) -> Boolean): Int {
        var c = 0
        for (i in indices) if (predicate(i, this[i])) c++
        return c
    }
}
