package com.github.jing332.tts_server_android.hearbook

import android.content.Context
import com.github.jing332.tts.local.EngineState
import com.github.jing332.tts.local.LocalTts
import com.github.jing332.tts.local.SherpaTtsEngine
import com.github.jing332.tts.local.TtsError
import com.github.jing332.tts.local.VoiceRef
import com.github.michaelbull.result.onFailure
import java.io.File

/**
 * 合成失败：带上 [TtsError]，[HearBookSession] 据此提示具体原因（加载失败/合成失败），
 * 而不是抛一个说不清原因的 RuntimeException。
 */
class HearBookTtsException(val error: TtsError) : Exception("本地合成失败：$error")

/**
 * 听书专用合成器：单模型 melo / 24000Hz，走 lib-tts-local 的 [LocalTts] 契约。
 *
 * - 合成时语速恒 1.0，倍速在播放端调，缓存不会因变速失效
 * - 一段文字按句读切成 ≤80 字的小段，逐段 [LocalTts.speak] 拿 float PCM，拼成一个 wav
 * - 引擎加载失败时 [ensure] 返回 false，调用方必须降级，不许卡在「合成中」
 */
class HearBookTts(context: Context) {

    companion object {
        /** 契约：调用方保证 ≤80 字 */
        private const val MAX_SEGMENT_CHARS = 80

        /** 分段优先在这些字符后断开 */
        private const val CUTS = "。！？；…，、,.!?;"

        /** 朗读时跳过括号注释（进签名，切换后旧音频作废）。UI 直接写这里 */
        @Volatile
        var skipBrackets: Boolean = false
    }

    private val engine: LocalTts = SherpaTtsEngine(context.applicationContext.assets)
    private val voice = VoiceRef(modelId = SherpaTtsEngine.MODEL_ID, voiceId = 0)

    @Volatile
    private var loadFailedLogged = false

    /** 模型原生采样率：Melo = 24000，写 wav 头和时长估算都用它 */
    val sampleRate: Int get() = SherpaTtsEngine.SAMPLE_RATE

    val isReady: Boolean get() = engine.state.value == EngineState.Ready

    /**
     * 加载模型（幂等）。返回 false = 加载失败，调用方必须降级。
     */
    suspend fun ensure(): Boolean {
        if (engine.state.value == EngineState.Ready) return true
        if (engine.prepare()) return true
        if (!loadFailedLogged) {
            loadFailedLogged = true
            HearBookLog.error("引擎", "本地模型加载失败（state=${engine.state.value}）")
        }
        return false
    }

    /**
     * 合成一段文本到 wav，返回时长(ms)。引擎不可用时抛 [HearBookTtsException]。
     */
    suspend fun synthesizeTo(text: String, outFile: File): Int {
        if (!ensure()) throw HearBookTtsException(TtsError.Load())

        val speakText = if (skipBrackets) {
            TxtParser.stripBrackets(text).ifEmpty { text }
        } else {
            text
        }
        val segments = splitSegments(speakText)
        if (segments.isEmpty()) {
            WavUtils.writeSilence(outFile, sampleRate, 250)
            return 250
        }
        val chunks = ArrayList<FloatArray>(segments.size)
        var samples = 0
        for (seg in segments) {
            engine.speak(seg, voice) { pcm ->
                chunks.add(pcm)
                samples += pcm.size
            }.onFailure { err -> throw HearBookTtsException(err) }
        }
        if (samples <= 0) {
            // 引擎给了空音频：写 250ms 静音占位，别让组序号断档
            WavUtils.writeSilence(outFile, sampleRate, 250)
            return 250
        }
        WavUtils.writeWav(outFile, pcm16(chunks, samples), sampleRate)
        return (samples * 1000L / sampleRate.toLong()).toInt()
    }

    /** 停止当前合成（在下一个音频块边界生效） */
    fun cancel() = engine.cancel()

    suspend fun close() {
        engine.cancel()
        runCatching { engine.release() }
            .onFailure { HearBookLog.warn("引擎", "释放本地引擎失败：${it.message}") }
    }

    /** float PCM -> 16bit 单声道小端 */
    private fun pcm16(chunks: List<FloatArray>, samples: Int): ByteArray {
        val out = ByteArray(samples * 2)
        var k = 0
        for (chunk in chunks) {
            for (f in chunk) {
                val v = (f.coerceIn(-1f, 1f) * 32767f).toInt()
                out[k++] = (v and 0xFF).toByte()
                out[k++] = ((v shr 8) and 0xFF).toByte()
            }
        }
        return out
    }

    /** 按句读切 ≤80 字；没有句读就硬切 */
    private fun splitSegments(text: String): List<String> {
        val out = ArrayList<String>()
        var start = 0
        while (start < text.length) {
            val end = minOf(start + MAX_SEGMENT_CHARS, text.length)
            var cut = end
            if (end < text.length) {
                for (i in end - 1 downTo start + 1) {
                    if (text[i] in CUTS) {
                        cut = i + 1
                        break
                    }
                }
            }
            val seg = text.substring(start, cut).trim()
            if (seg.isNotEmpty()) out.add(seg)
            start = cut
        }
        return out
    }
}
