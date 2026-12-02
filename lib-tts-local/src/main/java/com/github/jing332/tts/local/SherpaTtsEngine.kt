package com.github.jing332.tts.local

import android.content.res.AssetManager
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
 * sherpa-onnx + MeloTTS（zh_en, int8）本地合成引擎。
 *
 * - 模型直接放 assets：`tts/melo/{model.int8.onnx, lexicon.txt, tokens.txt, *.fst, dict/}`，
 *   用 AssetManager 直读，不复制到 filesDir（`aaptOptions noCompress` 已在 app 侧配置）。
 * - 所有 native 调用串行在单线程上，sherpa 不是线程安全的。
 * - 空闲 5 分钟自动释放，避免常驻 200MB。
 */
class SherpaTtsEngine(
    private val assets: AssetManager,
) : LocalTts {

    companion object {
        const val MODEL_ID = "melo"
        const val SAMPLE_RATE = 24000

        private const val DIR = "tts/melo"
        private const val IDLE_RELEASE_MS = 5 * 60 * 1000L
    }

    private val _state = MutableStateFlow(EngineState.Idle)
    override val state: StateFlow<EngineState> = _state.asStateFlow()

    /** 单线程：所有 native 调用都在这里串行执行 */
    private val dispatcher =
        Executors.newSingleThreadExecutor { r -> Thread(r, "sherpa-tts") }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutex = Mutex()

    @Volatile
    private var tts: OfflineTts? = null

    @Volatile
    private var lastError: Throwable? = null

    /** cancel() 置位，回调看到后返回 0 让 native 停止；每次 speak 前复位 */
    @Volatile
    private var cancelled = false

    private var idleJob: Job? = null

    override suspend fun prepare(): Boolean = mutex.withLock {
        idleJob?.cancel()
        if (tts != null) return true

        _state.value = EngineState.Loading
        return try {
            tts = withContext(dispatcher) { createEngine() }
            lastError = null
            _state.value = EngineState.Ready
            true
        } catch (e: Throwable) {
            lastError = e
            tts = null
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
        if (!prepare()) return Err(TtsError.Load(lastError))

        cancelled = false
        return mutex.withLock {
            val engine = tts ?: return@withLock Err(TtsError.Load(lastError))
            try {
                withContext(dispatcher) {
                    engine.generateWithCallback(text, voice.voiceId, 1.0f) { samples ->
                        if (cancelled) {
                            0
                        } else {
                            onPcm(samples)
                            1
                        }
                    }
                }
                scheduleIdleRelease()
                if (cancelled) Err(TtsError.Cancelled) else Ok(Unit)
            } catch (e: Throwable) {
                Err(TtsError.Generate(e))
            }
        }
    }

    override fun cancel() {
        cancelled = true
    }

    override fun release() {
        idleJob?.cancel()
        idleJob = null
        val old = tts
        tts = null
        _state.value = EngineState.Idle
        runCatching { old?.release() }
    }

    // ------------------------------------------------------------------

    private fun createEngine(): OfflineTts {
        val threads = minOf(4, Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)
        val config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = "$DIR/model.int8.onnx",
                    lexicon = "$DIR/lexicon.txt",
                    tokens = "$DIR/tokens.txt",
                    dictDir = "$DIR/dict",
                ),
                numThreads = threads,
                debug = false,
                provider = "cpu",
            ),
            // 数字/日期读法：Melo 官方用法只挂这两个
            ruleFsts = "$DIR/date.fst,$DIR/number.fst",
            maxNumSentences = 1,
        )
        return OfflineTts(assets, config)
    }

    /** 合成结束后重置空闲计时；5 分钟没人再合成才释放 */
    private fun scheduleIdleRelease() {
        idleJob?.cancel()
        idleJob = scope.launch {
            delay(IDLE_RELEASE_MS)
            if (mutex.tryLock()) {
                try {
                    if (tts != null) release()
                } finally {
                    mutex.unlock()
                }
            }
        }
    }
}
