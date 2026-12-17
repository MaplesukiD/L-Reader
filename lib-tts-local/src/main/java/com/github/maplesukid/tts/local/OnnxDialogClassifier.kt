package com.github.maplesukid.tts.local

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import kotlin.math.exp

/**
 * 端侧 ONNX 对白性别三分类推理器：
 * - 输入：input_ids / attention_mask / token_type_ids（int64，[1, seqLen]）
 * - 输出：logits（float32，[1, 3]），经 softmax 后返回 (labelIndex, confidence)
 *   - 0 = MALE
 *   - 1 = FEMALE
 *   - 2 = NARRATION
 */
class OnnxDialogClassifier(private val context: Context) {

    data class Output(
        val labelIndex: Int,
        val confidence: Float,
    )

    private val lock = Any()
    private var session: OrtSession? = null

    private fun ensureSession(): OrtSession? {
        synchronized(lock) {
            session?.let { return it }
            if (!DialogClassifierStorage.isReady(context)) return null
            return runCatching {
                val env = OrtEnvironment.getEnvironment()
                val opts = OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(2)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                }
                env.createSession(DialogClassifierStorage.onnxFile(context).absolutePath, opts)
                    .also { session = it }
            }.getOrNull()
        }
    }

    fun classify(
        inputIds: LongArray,
        attentionMask: LongArray,
        tokenTypeIds: LongArray,
    ): Output? {
        if (inputIds.isEmpty()) return null
        val s = ensureSession() ?: return null
        val env = OrtEnvironment.getEnvironment()
        return runCatching {
            val tIds = OnnxTensor.createTensor(env, arrayOf(inputIds))
            val tMask = OnnxTensor.createTensor(env, arrayOf(attentionMask))
            val tType = OnnxTensor.createTensor(env, arrayOf(tokenTypeIds))
            try {
                val inputs = mapOf(
                    "input_ids" to tIds,
                    "attention_mask" to tMask,
                    "token_type_ids" to tType,
                )
                s.run(inputs).use { res ->
                    @Suppress("UNCHECKED_CAST")
                    val raw = res[0].value as? Array<FloatArray> ?: return@runCatching null
                    val logits = raw.firstOrNull() ?: return@runCatching null
                    if (logits.size < 3) return@runCatching null
                    var maxVal = logits[0]
                    for (i in 1 until 3) if (logits[i] > maxVal) maxVal = logits[i]
                    val e0 = exp((logits[0] - maxVal).toDouble())
                    val e1 = exp((logits[1] - maxVal).toDouble())
                    val e2 = exp((logits[2] - maxVal).toDouble())
                    val sum = e0 + e1 + e2
                    val probs = floatArrayOf((e0 / sum).toFloat(), (e1 / sum).toFloat(), (e2 / sum).toFloat())
                    var bestIdx = 0
                    for (i in 1 until 3) if (probs[i] > probs[bestIdx]) bestIdx = i
                    Output(bestIdx, probs[bestIdx])
                }
            } finally {
                runCatching { tIds.close() }
                runCatching { tMask.close() }
                runCatching { tType.close() }
            }
        }.getOrNull()
    }

    fun close() {
        synchronized(lock) {
            runCatching { session?.close() }
            session = null
        }
    }
}
