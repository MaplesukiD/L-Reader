package com.github.maplesukid.tts.local

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.nio.LongBuffer
import kotlin.math.exp

/**
 * 端侧 ONNX 多句联合说话人 Span + Coref 推理器（Speaker v5.4 B-Lite 100M，108.26 MiB，opset 14）：
 * - 输入（int64，B=1，动态 seqLen <= 512，动态 K in [1..16]）：
 *   - `input_ids [1, seqLen]`
 *   - `attention_mask [1, seqLen]`
 *   - `token_type_ids [1, seqLen]`
 *   - `quote_start_pos [1, K]`
 *   - `quote_end_pos [1, K]`
 *   - `quote_mask [1, K]`
 *   - `span_mask [1, K, seqLen]`
 * - 输出（float32）：
 *   - `type_logits [1, K, 2]`（`[DIALOG, NARRATION]`）
 *   - `start_logits [1, K, seqLen]`
 *   - `end_logits [1, K, seqLen]`
 *   - `coref_logits [1, K, K]`（下三角历史、对角 NEW_SPEAKER、上三角 `-1e4`）
 */
class OnnxDialogClassifier(
    private val context: Context?,
    private val onInfo: ((String) -> Unit)? = null,
    private val onError: ((String) -> Unit)? = null,
    private val modelFile: File? = null,
    private val intraOpThreads: Int = DEFAULT_INTRA_OP_THREADS,
) {

    /** Speaker v5.4 多句窗口 4 头输出 */
    data class WindowOutput(
        val typeLogits: Array<FloatArray>,
        val narrationProbs: FloatArray,
        val startLogits: Array<FloatArray>,
        val endLogits: Array<FloatArray>,
        val corefLogits: Array<FloatArray>,
    )

    private val lock = Any()
    private var session: OrtSession? = null
    @Volatile
    private var lastErrorMsg: String? = null

    private fun reportError(stage: String, e: Throwable) {
        val msg = "$stage: ${e.javaClass.simpleName}: ${e.message ?: "no message"}"
        runCatching { Log.e("OnnxDialogClassifier", msg, e) }
        if (msg != lastErrorMsg) {
            lastErrorMsg = msg
            onError?.invoke(msg)
        }
    }

    private fun ensureSessionLocked(): OrtSession? {
        session?.let { return it }
        val resolvedFile = modelFile ?: context?.let { DialogClassifierStorage.speakerFile(it) }
        if (resolvedFile == null) {
            reportError("createSession", IllegalStateException("dialog classifier modelFile and context are both null"))
            return null
        }
        val ready = if (modelFile != null) {
            resolvedFile.isFile && resolvedFile.length() > 100_000L
        } else {
            context != null && DialogClassifierStorage.isReady(context)
        }
        if (!ready) {
            reportError("createSession", IllegalStateException("dialog classifier files not ready: ${resolvedFile.name}"))
            return null
        }
        return runCatching {
            val t0 = runCatching { SystemClock.elapsedRealtime() }.getOrElse { System.currentTimeMillis() }
            val env = OrtEnvironment.getEnvironment()
            OrtSession.SessionOptions().use { opts ->
                opts.setIntraOpNumThreads(intraOpThreads.coerceIn(1, 4))
                opts.setInterOpNumThreads(1)
                opts.setCPUArenaAllocator(false)
                opts.setMemoryPatternOptimization(false)
                opts.addConfigEntry("session.intra_op.allow_spinning", "0")
                opts.addConfigEntry("session.inter_op.allow_spinning", "0")
                opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
                env.createSession(resolvedFile.absolutePath, opts).also {
                    session = it
                    val now = runCatching { SystemClock.elapsedRealtime() }.getOrElse { System.currentTimeMillis() }
                    onInfo?.invoke("createSession OK (${resolvedFile.name}, ${resolvedFile.length() / 1024}KB, ${now - t0}ms)")
                }
            }
        }.onFailure { e ->
            reportError("createSession", e)
        }.getOrNull()
    }

    /**
     * 对单个动态 `<=512` token 多句窗口执行 Speaker v5.4 7 输入 / 4 输出推理。
     */
    fun predictWindow(
        inputIds: LongArray,
        attentionMask: LongArray,
        tokenTypeIds: LongArray,
        quoteStartPos: LongArray,
        quoteEndPos: LongArray,
        quoteMask: LongArray,
        spanMask: Array<LongArray>,
    ): WindowOutput? {
        val seqLen = inputIds.size
        val k = quoteStartPos.size
        if (seqLen <= 0 || k <= 0) return null
        if (attentionMask.size != seqLen || tokenTypeIds.size != seqLen) return null
        if (quoteEndPos.size != k || quoteMask.size != k || spanMask.size != k) return null
        for (i in 0 until k) {
            if (spanMask[i].size != seqLen) return null
        }

        // 展平 [1, K, S] 给 LongBuffer.wrap，避免嵌套数组反射开销并严格保形
        val flatSpanMask = LongArray(k * seqLen)
        for (i in 0 until k) {
            System.arraycopy(spanMask[i], 0, flatSpanMask, i * seqLen, seqLen)
        }

        // 全程持锁与 close() 互斥：杜绝推理中途被另一线程释放 native OrtSession* 引发 SIGSEGV
        synchronized(lock) {
            val s = ensureSessionLocked() ?: return null
            return runCatching {
                val env = OrtEnvironment.getEnvironment()
                val tIds = OnnxTensor.createTensor(env, arrayOf(inputIds))
                val tMask = OnnxTensor.createTensor(env, arrayOf(attentionMask))
                val tType = OnnxTensor.createTensor(env, arrayOf(tokenTypeIds))
                val tQStart = OnnxTensor.createTensor(env, arrayOf(quoteStartPos))
                val tQEnd = OnnxTensor.createTensor(env, arrayOf(quoteEndPos))
                val tQMask = OnnxTensor.createTensor(env, arrayOf(quoteMask))
                val tSpanMask = OnnxTensor.createTensor(
                    env,
                    LongBuffer.wrap(flatSpanMask),
                    longArrayOf(1L, k.toLong(), seqLen.toLong()),
                )
                try {
                    val inputs = mapOf(
                        "input_ids" to tIds,
                        "attention_mask" to tMask,
                        "token_type_ids" to tType,
                        "quote_start_pos" to tQStart,
                        "quote_end_pos" to tQEnd,
                        "quote_mask" to tQMask,
                        "span_mask" to tSpanMask,
                    )
                    s.run(inputs).use { res ->
                        var typeMat: Array<FloatArray>? = null
                        var startMat: Array<FloatArray>? = null
                        var endMat: Array<FloatArray>? = null
                        var corefMat: Array<FloatArray>? = null
                        var idx = 0
                        for (entry in res) {
                            @Suppress("UNCHECKED_CAST")
                            val mat = (entry.value.value as? Array<Array<FloatArray>>)?.firstOrNull()
                            when (entry.key) {
                                "type_logits" -> typeMat = mat
                                "start_logits" -> startMat = mat
                                "end_logits" -> endMat = mat
                                "coref_logits" -> corefMat = mat
                                else -> when (idx) {
                                    0 -> if (typeMat == null) typeMat = mat
                                    1 -> if (startMat == null) startMat = mat
                                    2 -> if (endMat == null) endMat = mat
                                    3 -> if (corefMat == null) corefMat = mat
                                }
                            }
                            idx++
                        }
                        if (typeMat == null || startMat == null || endMat == null || corefMat == null ||
                            typeMat.size != k || startMat.size != k || endMat.size != k || corefMat.size != k ||
                            typeMat.any { it.size < 2 } ||
                            startMat.any { it.size != seqLen } ||
                            endMat.any { it.size != seqLen } ||
                            corefMat.any { it.size != k }
                        ) {
                            reportError(
                                "predictWindowOutput",
                                IllegalStateException(
                                    "invalid v5.4 output shapes: K=$k seq=$seqLen type=${typeMat?.size}x${typeMat?.firstOrNull()?.size} " +
                                        "start=${startMat?.size}x${startMat?.firstOrNull()?.size} " +
                                        "end=${endMat?.size}x${endMat?.firstOrNull()?.size} " +
                                        "coref=${corefMat?.size}x${corefMat?.firstOrNull()?.size}"
                                ),
                            )
                            return@runCatching null
                        }
                        val typeCopy = Array(k) { i -> typeMat[i].copyOf(2) }
                        val narrProbs = FloatArray(k) { i -> softmaxNarrationProb(typeCopy[i][0], typeCopy[i][1]) }
                        val startCopy = Array(k) { i -> startMat[i].copyOf() }
                        val endCopy = Array(k) { i -> endMat[i].copyOf() }
                        val corefCopy = Array(k) { i -> corefMat[i].copyOf() }
                        WindowOutput(
                            typeLogits = typeCopy,
                            narrationProbs = narrProbs,
                            startLogits = startCopy,
                            endLogits = endCopy,
                            corefLogits = corefCopy,
                        )
                    }
                } finally {
                    runCatching { tIds.close() }
                    runCatching { tMask.close() }
                    runCatching { tType.close() }
                    runCatching { tQStart.close() }
                    runCatching { tQEnd.close() }
                    runCatching { tQMask.close() }
                    runCatching { tSpanMask.close() }
                }
            }.onFailure { e ->
                reportError("predictWindow", e)
            }.getOrNull()
        }
    }

    fun close() {
        synchronized(lock) {
            runCatching { session?.close() }
            session = null
        }
    }

    companion object {
        /** ORT 1.28.0 2 线程实测 10 章均摊 33.89ms/句、S=512 p95 287.9ms */
        const val DEFAULT_INTRA_OP_THREADS = 2

        fun softmaxNarrationProb(dialogLogit: Float, narrLogit: Float): Float {
            val maxVal = maxOf(dialogLogit, narrLogit)
            val eDialog = exp((dialogLogit - maxVal).toDouble())
            val eNarr = exp((narrLogit - maxVal).toDouble())
            return (eNarr / (eDialog + eNarr)).toFloat()
        }
    }
}
