package com.github.maplesukid.tts.local

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 系统 TTS 引擎（android.speech.tts）：模型文件缺失时的退路。
 *
 * - 按 80 字片段 synthesizeToFile 到临时 wav，再读成单声道 float PCM，
 *   下游（拼接/落盘/播放列表）和本地引擎走同一条管线；
 * - 语速恒 1.0，倍速在播放端调，缓存不会因变速失效；
 * - voiceId = 系统语音列表按名排序后的下标（设备相关，不跨设备）；
 * - 采样率以每次合成出的 wav 头为准（各家 ROM 不一样，16k/24k 都有）。
 */
class SystemTtsEngine(
    private val appContext: Context,
) : LocalTts {

    companion object {
        /** 单次合成上限：引擎卡住也别无限等 */
        private const val SYNTH_TIMEOUT_MS = 120_000L

        /** 暖机上限：1 个字很快，超时就放弃（不影响可用性） */
        private const val PROBE_TIMEOUT_MS = 20_000L

        /** wav 头：按 chunk 走，data 不一定紧跟 fmt（部分 ROM 会塞多余块） */
        private data class WavHead(
            val dataOffset: Int,
            val dataLen: Long,
            val channels: Int,
            val rate: Int,
        )

        /**
         * 找 data 块：RIFF/WAVE → 逐 chunk 跳过（奇数长度补齐到偶数）。
         * 只认 PCM16、1~2 声道、8k~96k；fmt 必须在 data 之前。
         */
        private fun parseWavHead(bytes: ByteArray): WavHead? {
            if (bytes.size < 12) return null
            if (String(bytes, 0, 4) != "RIFF" || String(bytes, 8, 4) != "WAVE") return null
            var pos = 12
            var rate = 0
            var channels = 0
            var fmtOk = false
            repeat(16) {
                if (pos + 8 > bytes.size) return null
                val id = String(bytes, pos, 4)
                val size = (ByteBuffer.wrap(bytes, pos + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong()
                    and 0xFFFFFFFFL)
                if (size < 0 || pos + 8 + size > bytes.size) return null
                when (id) {
                    "fmt " -> {
                        if (size < 16) return null
                        val b = ByteBuffer.wrap(bytes, pos + 8, 16).order(ByteOrder.LITTLE_ENDIAN)
                        val format = b.short.toInt() and 0xFFFF
                        channels = b.short.toInt() and 0xFFFF
                        rate = b.int
                        b.int
                        b.short
                        val bits = b.short.toInt() and 0xFFFF
                        if (format != 1 || channels !in 1..2) return null
                        if (rate !in 8000..96000 || bits != 16) return null
                        fmtOk = true
                    }
                    "data" -> {
                        if (!fmtOk || size <= 0) return null
                        return WavHead(pos + 8, size, channels, rate)
                    }
                }
                pos += (8 + size + (size and 1L)).toInt()
            }
            return null
        }

        /** 单次读盘同时提取采样率与单声道 float（-1..1） */
        fun readWavMonoFloat(file: File): Pair<Int, FloatArray>? {
            if (!file.isFile || file.length() < 44) return null
            return try {
                val bytes = file.readBytes()
                val head = parseWavHead(bytes) ?: return null
                val o0 = head.dataOffset
                if (o0 + head.dataLen > bytes.size) return null
                val frames = (head.dataLen / (2 * head.channels)).toInt()
                if (frames <= 0) return null
                val pcm = FloatArray(frames) { f ->
                    var acc = 0
                    for (c in 0 until head.channels) {
                        val o = o0 + (f * head.channels + c) * 2
                        val lo = bytes[o].toInt() and 0xFF
                        val hi = bytes[o + 1].toInt()
                        acc += (hi shl 8) or lo
                    }
                    (acc.toFloat() / head.channels / 32768f).coerceIn(-1f, 1f)
                }
                head.rate to pcm
            } catch (_: Exception) {
                null
            }
        }

        /** 系统 TTS 落盘的 wav 读成单声道 float（-1..1）；采样率以文件头为准 */
        fun readMonoFloat(file: File): FloatArray? = readWavMonoFloat(file)?.second
    }

    data class SysVoice(
        val id: Int,
        val name: String,
        val locale: String,
        val label: String,
    )

    private val _state = MutableStateFlow(EngineState.Idle)
    override val state: StateFlow<EngineState> = _state.asStateFlow()

    private val mutex = Mutex()

    @Volatile
    private var tts: TextToSpeech? = null

    @Volatile
    private var cancelled = false

    @Volatile
    private var cachedRate: Int = 0

    @Volatile
    private var activeCont: CancellableContinuation<Int>? = null

    @Volatile
    private var probeCont: CancellableContinuation<Boolean>? = null

    override val sampleRate: Int get() = cachedRate

    /** 系统语音列表（按名排序，id 即下标）：设置页语音选择用，未初始化返回空 */
    suspend fun voices(): List<SysVoice> {
        val t = tts ?: return emptyList()
        return withContext(Dispatchers.IO) {
            runCatching {
                t.voices.orEmpty()
                    .filter { !it.isNetworkConnectionRequired }
                    .sortedBy { it.name }
                    .mapIndexed { i, v ->
                        SysVoice(
                            id = i,
                            name = v.name,
                            locale = v.locale.toString(),
                            label = "${v.name}（${v.locale.displayName}）",
                        )
                    }
            }.getOrDefault(emptyList())
        }
    }

    fun voiceName(id: Int): String = runCatching {
        tts?.voices.orEmpty()
            .filter { !it.isNetworkConnectionRequired }
            .sortedBy { it.name }
            .getOrNull(id)?.name ?: "默认"
    }.getOrDefault("默认")

    override suspend fun prepare(modelId: String): Boolean = mutex.withLock {
        tts?.let { return true }
        _state.value = EngineState.Loading
        val ok = withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                var t: TextToSpeech? = null
                t = TextToSpeech(appContext) { status ->
                    if (cont.isActive) {
                        if (status == TextToSpeech.SUCCESS) cont.resume(true) else cont.resume(false)
                    }
                }
                tts = t
                cont.invokeOnCancellation {
                    if (tts === t) tts = null
                    runCatching { t?.shutdown() }
                }
            }
        }
        if (!ok) {
            runCatching { tts?.shutdown() }
            tts = null
            _state.value = EngineState.Error
            return false
        }
        _state.value = EngineState.Ready
        // 预热拿真实采样率：各家 ROM 默认不同（16k/24k），签名按它算；
        // 不预热的话首次签名用 16000 常量，下次开书变 24k 就换桶整本重合成。
        // 预热失败不影响可用性：首次成功合成后 updateRateFrom 会纠正。
        try {
            warmUpSampleRate()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // 忽略：不影响引擎可用
        }
        true
    }

    /**
     * 1 字暖机：synthesizeToFile 到临时文件，读头拿采样率后删掉。
     * prepare 持有 mutex：和 speak 串行，不会和并发合成撞车。
     */
    private suspend fun warmUpSampleRate() {
        val t = tts ?: return
        if (cachedRate > 0) return
        val probe = File.createTempFile("sys-probe", ".wav", appContext.cacheDir)
        try {
            val mark = "probe-" + System.nanoTime()
            val done = withTimeoutOrNull(PROBE_TIMEOUT_MS) {
                suspendCancellableCoroutine { cont ->
                    probeCont = cont
                    t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String) = Unit
                        override fun onDone(utteranceId: String) {
                            if (utteranceId == mark && cont.isActive) cont.resume(true)
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String) {
                            if (utteranceId == mark && cont.isActive) cont.resume(false)
                        }

                        override fun onError(utteranceId: String, errorCode: Int) {
                            if (utteranceId == mark && cont.isActive) cont.resume(false)
                        }
                    })
                    val r = t.synthesizeToFile("啊", Bundle(), probe, mark)
                    if (r != TextToSpeech.SUCCESS && cont.isActive) cont.resume(false)
                    cont.invokeOnCancellation { runCatching { t.stop() } }
                }
            } ?: false
            probeCont = null
            if (done) updateRateFrom(probe)
        } finally {
            runCatching { probe.delete() }
        }
    }

    /**
     * 整台引擎一次只进一个合成：和 sherpa 同一并发语义。
     * Worker 复用前台引擎后两路会撞到同一台：不串行的话，
     * 后调的 setOnUtteranceProgressListener 会覆盖前一路的，
     * 被覆盖的那路等不到 onDone，只能卡到 120s 超时。
     */
    override suspend fun speak(
        text: String,
        voice: VoiceRef,
        onPcm: (FloatArray) -> Unit,
    ): Result<Unit, TtsError> = mutex.withLock {
        speakLocked(text, voice, onPcm)
    }

    private suspend fun speakLocked(
        text: String,
        voice: VoiceRef,
        onPcm: (FloatArray) -> Unit,
    ): Result<Unit, TtsError> {
        val t = tts ?: return Err(TtsError.NotReady)
        cancelled = false
        // 语音按下标选：超出范围就用系统默认音色，别炸
        runCatching {
            val list = t.voices.orEmpty()
                .filter { !it.isNetworkConnectionRequired }
                .sortedBy { it.name }
            list.getOrNull(voice.voiceId)?.let { t.voice = it }
        }
        val out = File.createTempFile("sys-${System.nanoTime()}", ".wav", appContext.cacheDir)
        try {
            val utterId = "u${System.nanoTime()}"
            val code: Int = withTimeoutOrNull(SYNTH_TIMEOUT_MS) {
                suspendCancellableCoroutine { cont ->
                    activeCont = cont
                    t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String) = Unit
                        override fun onDone(utteranceId: String) {
                            if (utteranceId == utterId && cont.isActive) cont.resume(TextToSpeech.SUCCESS)
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String) {
                            if (utteranceId == utterId && cont.isActive) cont.resume(TextToSpeech.ERROR)
                        }

                        override fun onError(utteranceId: String, errorCode: Int) {
                            if (utteranceId == utterId && cont.isActive) cont.resume(errorCode)
                        }
                    })
                    val r = t.synthesizeToFile(text, Bundle(), out, utterId)
                    if (r != TextToSpeech.SUCCESS && cont.isActive) cont.resume(r)
                    cont.invokeOnCancellation { runCatching { t.stop() } }
                }
            } ?: TextToSpeech.ERROR
            activeCont = null
            if (cancelled) {
                cancelled = false
                return Err(TtsError.Cancelled)
            }
            if (code != TextToSpeech.SUCCESS || !out.isFile || out.length() <= 44) {
                return Err(TtsError.Generate(IllegalStateException("system tts failed: $code")))
            }
            val (rate, pcm) = readWavMonoFloat(out)
                ?: return Err(TtsError.Generate(IllegalStateException("bad wav")))
            cachedRate = rate
            if (pcm.isEmpty()) return Err(TtsError.Generate(IllegalStateException("empty audio")))
            onPcm(pcm)
            return Ok(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Err(TtsError.Generate(e))
        } finally {
            runCatching { out.delete() }
        }
    }

    override fun cancel() {
        cancelled = true
        activeCont?.let { if (it.isActive) it.resume(TextToSpeech.ERROR) }
        probeCont?.let { if (it.isActive) it.resume(false) }
        runCatching { tts?.stop() }
    }

    override suspend fun release() {
        mutex.withLock {
            runCatching { tts?.shutdown() }
            tts = null
            cachedRate = 0
            _state.value = EngineState.Idle
        }
    }

    private fun updateRateFrom(file: File) {
        runCatching {
            // 同 readMonoFloat 口径按 chunk 解析：fmt 位置不固定，不能硬读 24 字节处
            parseWavHead(file.readBytes())?.let { cachedRate = it.rate }
        }
    }
}
