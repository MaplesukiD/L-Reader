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
 * sherpa-onnx 本地合成引擎（方案 A：优先从应用私有下载目录加载模型，支持 VITS / Matcha / Kokoro）。
 *
 * - 同一时间只驻留一个模型，切换时先释放旧的
 * - 所有 native 调用串行在单线程上，sherpa 不是线程安全的
 * - 空闲 5 分钟自动释放
 */
class SherpaTtsEngine(
    private val context: Context,
) : LocalTts {

    companion object {
        private const val IDLE_RELEASE_MS = 5 * 60 * 1000L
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
                // 正常切章/停止触发的协程取消，直接传播让上层走取消分支，不误报成合成错误
                throw e
            } catch (e: Throwable) {
                if (cancelled) Err(TtsError.Cancelled) else Err(TtsError.Generate(e))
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
        val threads = minOf(4, Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)

        val espeakDir = File(dir, "espeak-ng-data").takeIf { it.isDirectory }?.absolutePath ?: ""
        val dictDir = File(dir, "dict").takeIf {
            it.isDirectory && File(it, "jieba.dict.utf8").isFile
        }?.absolutePath ?: ""
        val lexicons = listOf("lexicon-us-en.txt", "lexicon-zh.txt")
            .mapNotNull { File(dir, it).takeIf { f -> f.isFile }?.absolutePath }
            .joinToString(",")
        val modelConfig = OfflineTtsModelConfig(
            kokoro = OfflineTtsKokoroModelConfig(
                model = File(dir, "model.int8.onnx").absolutePath,
                voices = File(dir, "voices.bin").absolutePath,
                tokens = File(dir, "tokens.txt").absolutePath,
                dataDir = espeakDir,
                lexicon = lexicons,
                lang = "zh",
                dictDir = dictDir,
                lengthScale = 1.0f,
            ),
            numThreads = threads,
            debug = false,
            provider = "cpu",
        )
        val ruleFsts = existingFsts(dir, "phone-zh.fst", "date-zh.fst", "number-zh.fst")

        // assetManager = null → sherpa-onnx 走 newFromFile 从应用私有目录绝对路径直读
        // 保持 maxNumSentences = 1 避免多句合并触发 Kokoro 510 音素上限或手机端推理卡死
        return OfflineTts(
            assetManager = null,
            config = OfflineTtsConfig(
                model = modelConfig,
                ruleFsts = ruleFsts,
                maxNumSentences = 1,
                silenceScale = 0.35f,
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
