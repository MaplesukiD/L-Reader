package com.github.maplesukid.tts.local

import android.content.Context
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsMatchaModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.CancellationException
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
import java.io.File
import java.util.concurrent.Executors

/**
 * sherpa-onnx 本地合成引擎（方案 A：从应用私有下载目录加载 Matcha-Baker / Piper-Chaowen）。
 *
 * - 女青全文走 Matcha + Vocos 22kHz（`matcha-icefall-zh-baker` 标贝纯中文录音棚女声 + 结巴词典）
 * - 男青全文走 Piper VITS（22.05kHz `zh_CN-chaowen-medium` 清朗男声）
 * - 保持 `silenceScale = 1.08f` 与低随机时长波动，避免一句内出现多余停顿与变调
 * - 固定 2 线程只打大核避免手机大小核同步拖慢，15 分钟空闲才释放模型
 */
class SherpaTtsEngine(
    private val context: Context,
) : LocalTts {

    companion object {
        private const val IDLE_RELEASE_MS = 15 * 60 * 1000L
    }

    private val appContext = context.applicationContext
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

    override val sampleRate: Int
        get() = tts?.sampleRate() ?: 0

    override suspend fun prepare(modelId: String): Boolean = mutex.withLock {
        val pack = TtsModels.sharedPackId(modelId)
        idleJob?.cancel()
        if (tts != null && loadedModel == pack) return true

        _state.value = EngineState.Loading
        return try {
            withContext(dispatcher) {
                releaseLoaded()
                createEngine(pack)
            }.also { tts = it }
            loadedModel = pack
            lastError = null
            _state.value = EngineState.Ready
            true
        } catch (e: CancellationException) {
            throw e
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
        val norm = TtsModels.normalizeId(voice.modelId)
        if (!prepare(norm)) return Err(TtsError.Load(lastError))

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
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (cancelled) Err(TtsError.Cancelled) else Err(TtsError.Generate(e))
            }
        }
    }

    /**
     * 显式具名回调类：避免 Kotlin 2.1 invokedynamic Lambda 缺少 invoke([F)Ljava/lang/Integer;
     * 导致 libsherpa-onnx-jni.so GetMethodID 失败触发 SIGABRT。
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

    private fun existingFsts(dir: File, vararg names: String): String =
        names.mapNotNull { n -> File(dir, n).takeIf { it.isFile }?.absolutePath }
            .joinToString(",")

    private fun createEngine(packId: String): OfflineTts {
        val dir = TtsModelStorage.modelDir(appContext, packId)
        require(TtsModelStorage.isModelReady(appContext, packId)) {
            "离线语音包尚未下载完成"
        }
        // 移动端大小核架构：2 线程优先吃大核，避开 4 线程跨核屏障拖慢 CPU 推理
        val threads = minOf(2, Runtime.getRuntime().availableProcessors().coerceAtLeast(1))
        val modelConfig = when (packId) {
            TtsModels.MULTI_ROLE -> {
                val lexicons = listOf("lexicon-us-en.txt", "lexicon-zh.txt")
                    .mapNotNull { File(dir, it).takeIf { f -> f.isFile }?.absolutePath }
                    .joinToString(",")
                OfflineTtsModelConfig(
                    kokoro = OfflineTtsKokoroModelConfig(
                        model = File(dir, "model.int8.onnx").absolutePath,
                        voices = File(dir, "voices.bin").absolutePath,
                        tokens = File(dir, "tokens.txt").absolutePath,
                        dataDir = "",
                        lexicon = lexicons,
                        lang = "zh",
                    ),
                    numThreads = threads,
                    debug = false,
                    provider = "cpu",
                )
            }

            TtsModels.MALE_YOUNG -> OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = File(dir, "zh_CN-chaowen-medium.onnx").absolutePath,
                    lexicon = File(dir, "lexicon.txt").absolutePath,
                    tokens = File(dir, "tokens.txt").absolutePath,
                    dataDir = "",
                    dictDir = "",
                    noiseScale = 0.55f,
                    noiseScaleW = 0.45f,
                    lengthScale = 1.0f,
                ),
                numThreads = threads,
                debug = false,
                provider = "cpu",
            )

            else -> {
                val dictDir = File(dir, "dict").takeIf { it.isDirectory }?.absolutePath ?: ""
                OfflineTtsModelConfig(
                    matcha = OfflineTtsMatchaModelConfig(
                        acousticModel = File(dir, "model-steps-3.onnx").absolutePath,
                        vocoder = File(dir, "vocos-22khz-univ.onnx").absolutePath,
                        lexicon = File(dir, "lexicon.txt").absolutePath,
                        tokens = File(dir, "tokens.txt").absolutePath,
                        dataDir = "",
                        dictDir = dictDir,
                        noiseScale = 0.667f,
                        lengthScale = 1.0f,
                    ),
                    numThreads = threads,
                    debug = false,
                    provider = "cpu",
                )
            }
        }
        val ruleFsts = if (packId == TtsModels.MULTI_ROLE) {
            existingFsts(dir, "date-zh.fst", "number-zh.fst", "phone-zh.fst")
        } else {
            existingFsts(dir, "phone.fst", "date.fst", "number.fst")
        }
        return OfflineTts(
            assetManager = null,
            config = OfflineTtsConfig(
                model = modelConfig,
                ruleFsts = ruleFsts,
                maxNumSentences = 1,
                // 保持模型原生韵律节奏，不再过度拉长句中偶然微顿
                silenceScale = 1.08f,
            ),
        )
    }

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
