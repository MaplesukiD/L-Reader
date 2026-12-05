package com.github.maplesukid.tts.local

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import java.io.File
import kotlin.coroutines.resume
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

        /** 系统 TTS 落盘的 wav 读成单声道 float（-1..1）；采样率以文件头为准 */
        fun readMonoFloat(file: File): FloatArray? {
            if (!file.isFile || file.length() < 44 + 2) return null
            return try {
                val bytes = file.readBytes()
                if (bytes.size < 44) return null
                if (String(bytes, 0, 4) != "RIFF" || String(bytes, 8, 4) != "WAVE") return null
                if (String(bytes, 36, 4) != "data") return null
                val channels = ((bytes[23].toInt() and 0xFF) shl 8) or (bytes[22].toInt() and 0xFF)
                val bits = ((bytes[35].toInt() and 0xFF) shl 8) or (bytes[34].toInt() and 0xFF)
                val rate = (bytes[27].toInt() and 0xFF shl 24) or
                    ((bytes[26].toInt() and 0xFF) shl 16) or
                    ((bytes[25].toInt() and 0xFF) shl 8) or
                    (bytes[24].toInt() and 0xFF)
                if (bits != 16 || channels !in 1..2) return null
                if (rate !in 8000..96000) return null
                val dataLen = ((bytes[43].toInt() and 0xFF) shl 24) or
                    ((bytes[42].toInt() and 0xFF) shl 16) or
                    ((bytes[41].toInt() and 0xFF) shl 8) or
                    (bytes[40].toInt() and 0xFF)
                if (dataLen <= 0 || 44 + dataLen > bytes.size) return null
                val frames = dataLen / (2 * channels)
                if (frames <= 0) return null
                FloatArray(frames) { f ->
                    var acc = 0
                    for (c in 0 until channels) {
                        val o = 44 + (f * channels + c) * 2
                        val lo = bytes[o].toInt() and 0xFF
                        val hi = bytes[o + 1].toInt()
                        acc += (hi shl 8) or lo
                    }
                    (acc.toFloat() / channels / 32768f).coerceIn(-1f, 1f)
                }
            } catch (_: Exception) {
                null
            }
        }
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
                cont.invokeOnCancellation { runCatching { t?.shutdown() } }
            }
        }
        if (!ok) {
            runCatching { tts?.shutdown() }
            tts = null
            _state.value = EngineState.Error
            return false
        }
        _state.value = EngineState.Ready
        true
    }

    override suspend fun speak(
        text: String,
        voice: VoiceRef,
        onPcm: (FloatArray) -> Unit,
    ): Result<Unit, TtsError> {
        val t = tts ?: return Err(TtsError.NotReady)
        if (cancelled) {
            cancelled = false
            return Err(TtsError.Cancelled)
        }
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
            if (cancelled) {
                cancelled = false
                return Err(TtsError.Cancelled)
            }
            if (code != TextToSpeech.SUCCESS || !out.isFile || out.length() <= 44) {
                return Err(TtsError.Generate(IllegalStateException("system tts failed: $code")))
            }
            updateRateFrom(out)
            val pcm = readMonoFloat(out) ?: return Err(TtsError.Generate(IllegalStateException("bad wav")))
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
            val bytes = file.inputStream().use { it.readNBytes(44) }
            if (bytes.size < 44) return
            cachedRate = (bytes[27].toInt() and 0xFF shl 24) or
                ((bytes[26].toInt() and 0xFF) shl 16) or
                ((bytes[25].toInt() and 0xFF) shl 8) or
                (bytes[24].toInt() and 0xFF)
        }
    }
}
