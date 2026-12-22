package com.github.maplesukid.tts.local

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.io.File

/**
 * 端侧叙述句实体性别判断推理器（对应 gender.int8.onnx，`A1-Clean-Drop` 103.0 MB，marker 条件模型，opset 14）：
 * - 输入（int64）：
 *   - input_ids `[1, seqLen]`
 *   - attention_mask `[1, seqLen]`
 *   - marker_positions `[1, 2]`（`[unused3]` 与 `[unused4]` 的 token 下标）
 * - 输出（float32）：
 *   - gender_logits `[1, 3]`（`0=UNKNOWN, 1=MALE, 2=FEMALE`）
 *
 * 与 [OnnxDialogClassifier] / [OnnxNerClassifier] 保持一致的 ORT 1.28.2 轻量配置与互斥关闭锁。
 * `DEFAULT_INTRA_OP_THREADS = 2` 为桌面 ORT 1.28.0 实测提速值（77.4→47.6ms），待真机核验内存与耗时。
 */
class OnnxGenderClassifier(
    private val context: Context,
    private val onInfo: ((String) -> Unit)? = null,
    private val onError: ((String) -> Unit)? = null,
    private val modelFile: File? = null,
    private val intraOpThreads: Int = DEFAULT_INTRA_OP_THREADS,
) {
    private val lock = Any()
    private var session: OrtSession? = null
    @Volatile
    private var lastErrorMsg: String? = null

    private fun reportError(stage: String, e: Throwable) {
        val msg = "$stage: ${e.javaClass.simpleName}: ${e.message ?: "no message"}"
        Log.e("OnnxGenderClassifier", msg, e)
        if (msg != lastErrorMsg) {
            lastErrorMsg = msg
            onError?.invoke(msg)
        }
    }

    private fun ensureSessionLocked(): OrtSession? {
        session?.let { return it }
        val resolvedFile = modelFile ?: DialogClassifierStorage.genderFile(context)
        val ready = if (modelFile != null) {
            resolvedFile.isFile && resolvedFile.length() > 100_000L && DialogClassifierStorage.vocabFile(context).isFile
        } else {
            DialogClassifierStorage.isReady(context)
        }
        if (!ready) {
            reportError("createSession", IllegalStateException("gender model files not ready: ${resolvedFile.name}"))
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

    /**
     * 对单个带 `[unused3] target [unused4]` marker 的叙述句执行性别 logits 推理。
     * @return 长度为 3 的 float 数组（`0=UNKNOWN, 1=MALE, 2=FEMALE`），失败返回 null。
     */
    fun predictGenderLogits(
        inputIds: LongArray,
        attentionMask: LongArray,
        markerPositions: LongArray,
    ): FloatArray? {
        if (inputIds.isEmpty() || attentionMask.size != inputIds.size || markerPositions.size != 2) return null
        val p0 = markerPositions[0]
        val p1 = markerPositions[1]
        if (p0 < 0L || p1 <= p0 || p1 >= inputIds.size.toLong()) return null
        synchronized(lock) {
            val s = ensureSessionLocked() ?: return null
            return runCatching {
                val env = OrtEnvironment.getEnvironment()
                val tIds = OnnxTensor.createTensor(env, arrayOf(inputIds))
                val tMask = OnnxTensor.createTensor(env, arrayOf(attentionMask))
                val tMarkers = OnnxTensor.createTensor(env, arrayOf(markerPositions))
                try {
                    val inputs = mapOf(
                        "input_ids" to tIds,
                        "attention_mask" to tMask,
                        "marker_positions" to tMarkers,
                    )
                    s.run(inputs).use { res ->
                        var logitsRow: FloatArray? = null
                        for (entry in res) {
                            @Suppress("UNCHECKED_CAST")
                            val arr = (entry.value.value as? Array<FloatArray>)?.firstOrNull()
                            if (entry.key == "gender_logits" || logitsRow == null) {
                                logitsRow = arr
                                if (entry.key == "gender_logits") break
                            }
                        }
                        if (logitsRow == null || logitsRow.size < NUM_CLASSES) {
                            reportError(
                                "predictGenderOutput",
                                IllegalStateException("invalid gender_logits size: ${logitsRow?.size}"),
                            )
                            return@runCatching null
                        }
                        logitsRow.copyOf(NUM_CLASSES)
                    }
                } finally {
                    runCatching { tIds.close() }
                    runCatching { tMask.close() }
                    runCatching { tMarkers.close() }
                }
            }.onFailure { e ->
                reportError("predictGender", e)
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
        /** 桌面 ORT 1.28.0 实测提速值（77.4→47.6ms），待真机核验内存与耗时 */
        const val DEFAULT_INTRA_OP_THREADS = 2
        const val NUM_CLASSES = 3
        const val LABEL_UNKNOWN = 0
        const val LABEL_MALE = 1
        const val LABEL_FEMALE = 2
    }
}
