package com.github.maplesukid.tts.local

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.io.File
import kotlin.math.exp

/**
 * 端侧 ONNX 说话人 Span 指针 + 旁白二分类推理器（speaker.int8.onnx，`speaker-100M-NarrBal` 103.0 MB，opset 14）：
 * - 输入（int64，[1, seqLen]）：input_ids / attention_mask / token_type_ids / span_mask
 * - 输出（float32）：
 *   - type_logits（[1, 2]）：[DIALOG, NARRATION]（经 softmax 取 index=1 得 narrationProb）
 *   - start_logits（[1, seqLen]）：说话人 Span 起始 logit（索引 0=[CLS] 代表隐式无说话人）
 *   - end_logits（[1, seqLen]）：说话人 Span 结束 logit
 *
 * `DEFAULT_INTRA_OP_THREADS = 2` 为桌面 ORT 1.28.0 实测提速值（71.9→43.1ms），待真机核验内存与耗时。
 */
class OnnxDialogClassifier(
    private val context: Context,
    private val onInfo: ((String) -> Unit)? = null,
    private val onError: ((String) -> Unit)? = null,
    private val modelFile: File? = null,
    private val intraOpThreads: Int = DEFAULT_INTRA_OP_THREADS,
) {

    data class SpanOutput(
        val narrationProb: Float,
        val startLogits: FloatArray,
        val endLogits: FloatArray,
    )

    private val lock = Any()
    private var session: OrtSession? = null
    @Volatile
    private var lastErrorMsg: String? = null

    private fun reportError(stage: String, e: Throwable) {
        val msg = "$stage: ${e.javaClass.simpleName}: ${e.message ?: "no message"}"
        Log.e("OnnxDialogClassifier", msg, e)
        if (msg != lastErrorMsg) {
            lastErrorMsg = msg
            onError?.invoke(msg)
        }
    }

    private fun ensureSessionLocked(): OrtSession? {
        session?.let { return it }
        val resolvedFile = modelFile ?: DialogClassifierStorage.speakerFile(context)
        val ready = if (modelFile != null) {
            resolvedFile.isFile && resolvedFile.length() > 100_000L && DialogClassifierStorage.vocabFile(context).isFile
        } else {
            DialogClassifierStorage.isReady(context)
        }
        if (!ready) {
            reportError("createSession", IllegalStateException("dialog classifier files not ready: ${resolvedFile.name}"))
            return null
        }
        return runCatching {
            val t0 = SystemClock.elapsedRealtime()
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
                    val costMs = SystemClock.elapsedRealtime() - t0
                    onInfo?.invoke("createSession OK (${resolvedFile.name}, ${resolvedFile.length() / 1024}KB, ${costMs}ms)")
                }
            }
        }.onFailure { e ->
            reportError("createSession", e)
        }.getOrNull()
    }

    fun predictSpan(
        inputIds: LongArray,
        attentionMask: LongArray,
        tokenTypeIds: LongArray,
        spanMask: LongArray,
    ): SpanOutput? {
        if (inputIds.isEmpty() || spanMask.size != inputIds.size) return null
        // 全程持锁与 close() 互斥：杜绝推理中途被另一线程释放 native OrtSession* 引发 SIGSEGV
        synchronized(lock) {
            val s = ensureSessionLocked() ?: return null
            return runCatching {
                val env = OrtEnvironment.getEnvironment()
                val tIds = OnnxTensor.createTensor(env, arrayOf(inputIds))
                val tMask = OnnxTensor.createTensor(env, arrayOf(attentionMask))
                val tType = OnnxTensor.createTensor(env, arrayOf(tokenTypeIds))
                val tSpanMask = OnnxTensor.createTensor(env, arrayOf(spanMask))
                try {
                    val inputs = mapOf(
                        "input_ids" to tIds,
                        "attention_mask" to tMask,
                        "token_type_ids" to tType,
                        "span_mask" to tSpanMask,
                    )
                    s.run(inputs).use { res ->
                        var typeArr: FloatArray? = null
                        var startArr: FloatArray? = null
                        var endArr: FloatArray? = null
                        var idx = 0
                        for (entry in res) {
                            @Suppress("UNCHECKED_CAST")
                            val row = (entry.value.value as? Array<FloatArray>)?.firstOrNull()
                            when (entry.key) {
                                "type_logits", "narr_logits" -> typeArr = row
                                "start_logits" -> startArr = row
                                "end_logits" -> endArr = row
                                else -> when (idx) {
                                    0 -> if (typeArr == null) typeArr = row
                                    1 -> if (startArr == null) startArr = row
                                    2 -> if (endArr == null) endArr = row
                                }
                            }
                            idx++
                        }
                        val narr = typeArr
                        val start = startArr
                        val end = endArr
                        if (narr == null || start == null || end == null ||
                            narr.size < 2 || start.size != inputIds.size || end.size != inputIds.size
                        ) {
                            reportError(
                                "predictSpanOutput",
                                IllegalStateException(
                                    "invalid output shapes: seq=${inputIds.size}, type=${narr?.size}, start=${start?.size}, end=${end?.size}"
                                ),
                            )
                            return@runCatching null
                        }
                        val maxVal = maxOf(narr[0], narr[1])
                        val eDialog = exp((narr[0] - maxVal).toDouble())
                        val eNarr = exp((narr[1] - maxVal).toDouble())
                        val narrProb = (eNarr / (eDialog + eNarr)).toFloat()
                        SpanOutput(
                            narrationProb = narrProb,
                            startLogits = start.copyOf(),
                            endLogits = end.copyOf(),
                        )
                    }
                } finally {
                    runCatching { tIds.close() }
                    runCatching { tMask.close() }
                    runCatching { tType.close() }
                    runCatching { tSpanMask.close() }
                }
            }.onFailure { e ->
                reportError("predictSpan", e)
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
        /** 桌面 ORT 1.28.0 实测提速值（71.9→43.1ms），待真机核验内存与耗时 */
        const val DEFAULT_INTRA_OP_THREADS = 2
    }
}
