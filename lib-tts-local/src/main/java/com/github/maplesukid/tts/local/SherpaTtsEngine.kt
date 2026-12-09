package com.github.maplesukid.tts.local

import android.content.res.AssetManager
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/**
 * sherpa-onnx 本地合成引擎，支持 Melo(VITS) 与 Kokoro 两种模型。
 *
 * - 模型都在 assets：`tts/<modelId>/...`，AssetManager 直读，不复制到 filesDir
 * - 同一时间只驻留一个模型，切换时先释放旧的（Kokoro 常驻约 300MB，不并存）
 * - 所有 native 调用串行在单线程上，sherpa 不是线程安全的
 * - 空闲 5 分钟自动释放
 */
class SherpaTtsEngine(
    private val assets: AssetManager,
) : LocalTts {

    companion object {
        private const val IDLE_RELEASE_MS = 5 * 60 * 1000L
    }

    private val _state = MutableStateFlow(EngineState.Idle)
    override val state: StateFlow<EngineState> = _state.asStateFlow()

    private val dispatcher =
        Executors.newSingleThreadExecutor { r -> Thread(r, "sherpa-tts") }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutex = Mutex()

    @Volatile
    private var tts: OfflineTts? = null

    @Volatile
    private var loadedModel: String? = null

    @Volatile
    private var lastError: Throwable? = null

    @Volatile
    private var cancelled = false

    private var idleJob: Job? = null

    /** sherpa 运行期暴露的真实采样率；Melo 与 Kokoro 并不都是 24k */
    override val sampleRate: Int
        get() = tts?.sampleRate() ?: 0

    override suspend fun prepare(modelId: String): Boolean = mutex.withLock {
        idleJob?.cancel()
        if (tts != null && loadedModel == modelId) return true

        _state.value = EngineState.Loading
        return try {
            withContext(dispatcher) {
                releaseLoaded()
                createEngine(modelId)
            }.also { tts = it }
            loadedModel = modelId
            lastError = null
            _state.value = EngineState.Ready
            true
        } catch (e: Throwable) {
            lastError = e
            tts = null
            loadedModel = null
            _state.value = EngineState.Error
            false
        }
    }

    override suspend fun speak(
        text: String,
        voice: VoiceRef,
        onPcm: (FloatArray) -> Unit,
    ): Result<Unit, TtsError> {
        if (text.isBlank()) return Ok(Unit)
        if (!prepare(voice.modelId)) return Err(TtsError.Load(lastError))

        return mutex.withLock {
            cancelled = false
            val engine = tts ?: return@withLock Err(TtsError.Load(lastError))
            try {
                val callback = PcmCallback(onPcm) { cancelled }
                withContext(dispatcher) {
                    engine.generateWithCallback(text, voice.voiceId, 1.0f, callback)
                }
                scheduleIdleRelease()
                if (cancelled) Err(TtsError.Cancelled) else Ok(Unit)
            } catch (e: Throwable) {
                Err(TtsError.Generate(e))
            }
        }
    }

    /**
     * 显式具名回调类：避免 Kotlin 2.1 invokedynamic Lambda 缺少 invoke([F)Ljava/lang/Integer;
     * 导致 libsherpa-onnx-jni.so GetMethodID 失败触发 SIGABRT，并防止 R8 内联/合并匿名类。
     */
    private class PcmCallback(
        private val onPcm: (FloatArray) -> Unit,
        private val isCancelled: () -> Boolean,
    ) : Function1<FloatArray, Int> {
        override fun invoke(samples: FloatArray): Int {
            return if (isCancelled()) {
                0
            } else {
                onPcm(samples)
                1
            }
        }
    }

    override fun cancel() {
        cancelled = true
    }

    override suspend fun release() {
        idleJob?.cancel()
        idleJob = null
        // 等正在跑的 generate 结束再在单线程上释放 native，避免 use-after-free 与跨线程析构
        mutex.withLock {
            withContext(dispatcher) { releaseLoaded() }
        }
        _state.value = EngineState.Idle
    }

    // ------------------------------------------------------------------

    private fun releaseLoaded() {
        val old = tts
        tts = null
        loadedModel = null
        runCatching { old?.release() }
    }

    private fun createEngine(modelId: String): OfflineTts {
        val threads = minOf(4, Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)
        val dir = "tts/$modelId"

        val model = when (modelId) {
            TtsModels.KOKORO -> OfflineTtsModelConfig(
                kokoro = OfflineTtsKokoroModelConfig(
                    model = "$dir/model.int8.onnx",
                    voices = "$dir/voices.bin",
                    tokens = "$dir/tokens.txt",
                    lexicon = "$dir/lexicon-us-en.txt,$dir/lexicon-zh.txt",
                ),
                numThreads = threads,
                debug = false,
                provider = "cpu",
            )

            else -> OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = "$dir/model.int8.onnx",
                    lexicon = "$dir/lexicon.txt",
                    tokens = "$dir/tokens.txt",
                ),
                numThreads = threads,
                debug = false,
                provider = "cpu",
            )
        }

        val ruleFsts = when (modelId) {
            TtsModels.KOKORO -> "$dir/date-zh.fst,$dir/number-zh.fst"
            else -> "$dir/date.fst,$dir/number.fst"
        }

        return OfflineTts(
            assets,
            OfflineTtsConfig(
                model = model,
                ruleFsts = ruleFsts,
                maxNumSentences = 1,
            ),
        )
    }

    /** 合成结束后重置空闲计时；5 分钟没人再合成才释放 */
    private fun scheduleIdleRelease() {
        idleJob?.cancel()
        idleJob = scope.launch {
            delay(IDLE_RELEASE_MS)
            if (mutex.tryLock()) {
                try {
                    if (tts != null) {
                        releaseLoaded()
                        _state.value = EngineState.Idle
                    }
                } finally {
                    mutex.unlock()
                }
            }
        }
    }
}
