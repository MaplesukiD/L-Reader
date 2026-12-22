package com.github.maplesukid.tts.local

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.io.File

/**
 * 端侧角色与称谓 BIO NER 推理器（对应 ner.int8.onnx，`ner-6L` 59.8 MB，opset 14）：
 * - 输入（int64，[1, seqLen]）：input_ids / attention_mask
 * - 输出（float32，[1, seqLen, 5]）：bio_logits（0=O, 1=B-PER, 2=I-PER, 3=B-ROLE, 4=I-ROLE）
 *
 * 与 [OnnxDialogClassifier] / [OnnxGenderClassifier] 保持一致的 ORT 1.28.2 轻量配置
 * （无自旋、BASIC_OPT），且推理全程持锁与 [close] 互斥。
 * `DEFAULT_INTRA_OP_THREADS = 2` 为桌面 ORT 1.28.0 实测提速值（36.1→21.7ms），待真机核验内存与耗时。
 */
class OnnxNerClassifier(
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
        Log.e("OnnxNerClassifier", msg, e)
        if (msg != lastErrorMsg) {
            lastErrorMsg = msg
            onError?.invoke(msg)
        }
    }

    private fun ensureSessionLocked(): OrtSession? {
        session?.let { return it }
        val resolvedFile = modelFile ?: DialogClassifierStorage.nerFile(context)
        val ready = if (modelFile != null) {
            resolvedFile.isFile && resolvedFile.length() > 100_000L && DialogClassifierStorage.vocabFile(context).isFile
        } else {
            DialogClassifierStorage.isReady(context)
        }
        if (!ready) {
            reportError("createSession", IllegalStateException("NER model files not ready: ${resolvedFile.name}"))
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
     * 对单个叙述段 chunk 执行 5 类 BIO logits 推理。
     * @return 长度为 `inputIds.size` 的 `[seqLen][5]` 数组（`0=O, 1=B-PER, 2=I-PER, 3=B-ROLE, 4=I-ROLE`），失败返回 null。
     */
    fun predictBio(
        inputIds: LongArray,
        attentionMask: LongArray,
    ): Array<FloatArray>? {
        if (inputIds.isEmpty() || attentionMask.size != inputIds.size) return null
        synchronized(lock) {
            val s = ensureSessionLocked() ?: return null
            return runCatching {
                val env = OrtEnvironment.getEnvironment()
                val tIds = OnnxTensor.createTensor(env, arrayOf(inputIds))
                val tMask = OnnxTensor.createTensor(env, arrayOf(attentionMask))
                try {
                    val inputs = mapOf(
                        "input_ids" to tIds,
                        "attention_mask" to tMask,
                    )
                    s.run(inputs).use { res ->
                        var logits3d: Array<Array<FloatArray>>? = null
                        for (entry in res) {
                            @Suppress("UNCHECKED_CAST")
                            val arr = entry.value.value as? Array<Array<FloatArray>>
                            if (entry.key == "bio_logits" || logits3d == null) {
                                logits3d = arr
                                if (entry.key == "bio_logits") break
                            }
                        }
                        val row = logits3d?.firstOrNull()
                        if (row == null || row.size != inputIds.size || row.any { it.size < NUM_CLASSES }) {
                            reportError(
                                "predictBioOutput",
                                IllegalStateException(
                                    "invalid bio_logits shape: seq=${inputIds.size}, out=${row?.size}, classes=${row?.firstOrNull()?.size}"
                                ),
                            )
                            return@runCatching null
                        }
                        Array(row.size) { i -> row[i].copyOf(NUM_CLASSES) }
                    }
                } finally {
                    runCatching { tIds.close() }
                    runCatching { tMask.close() }
                }
            }.onFailure { e ->
                reportError("predictBio", e)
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
        /** 桌面 ORT 1.28.0 实测提速值（36.1→21.7ms），待真机核验内存与耗时 */
        const val DEFAULT_INTRA_OP_THREADS = 2
        const val NUM_CLASSES = 5
    }
}
