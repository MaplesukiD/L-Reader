package com.github.maplesukid.lreader.hearbook

import android.content.Context
import com.github.maplesukid.tts.local.EngineState
import com.github.maplesukid.tts.local.LocalTts
import com.github.maplesukid.tts.local.SherpaTtsEngine
import com.github.maplesukid.tts.local.TtsError
import com.github.maplesukid.tts.local.TtsModels
import com.github.maplesukid.tts.local.VoiceRef
import com.github.michaelbull.result.onFailure
import java.io.File

/**
 * 合成失败：带上 [TtsError]，[HearBookSession] 据此提示具体原因。
 */
class HearBookTtsException(val error: TtsError) : Exception("本地合成失败：$error")

/**
 * 听书专用合成器：多模型（Melo / Kokoro）+ 多音色 + 多角色。
 *
 * - 旁白用 [voiceId]，引号对白用 [dialogVoiceId]（-1 = 关闭多角色）
 * - 语速恒 1.0，倍速在播放端调，缓存不会因变速失效
 * - 一段文字按句读切成 ≤80 字的小段，逐段合成后拼成一个 wav
 * - 引擎加载失败时 [ensure] 返回 false，调用方必须降级
 */
class HearBookTts(context: Context) {

    companion object {
        /** 契约：调用方保证 ≤80 字 */
        private const val MAX_SEGMENT_CHARS = 80

        /** 分段优先在这些字符后断开 */
        private const val CUTS = "。！？；…，、,.!?;"
    }

    private val engine: LocalTts = SherpaTtsEngine(context.applicationContext.assets)

    @Volatile
    private var modelId: String = TtsModels.MELO

    @Volatile
    private var voiceId: Int = 0

    /** 对白音色；-1 = 关闭 */
    @Volatile
    private var dialogVoiceId: Int = -1

    @Volatile
    private var skipBrackets: Boolean = true

    @Volatile
    private var loadFailedLogged = false

    /** 由 [HearBookSession] 在每次合前同步当前设置 */
    fun configure(model: String, voice: Int, dialogVoice: Int, skip: Boolean) {
        if (modelId != model) loadFailedLogged = false
        modelId = model
        voiceId = voice
        dialogVoiceId = dialogVoice
        skipBrackets = skip
    }

    /** 优先用引擎真实采样率；引擎还没加载时才退回模型目录的常量 */
    val sampleRate: Int
        get() = engine.sampleRate.takeIf { it > 0 } ?: TtsModels.byId(modelId).sampleRate

    val isReady: Boolean get() = engine.state.value == EngineState.Ready

    suspend fun ensure(): Boolean {
        if (engine.state.value == EngineState.Ready) return true
        if (engine.prepare(modelId)) return true
        if (!loadFailedLogged) {
            loadFailedLogged = true
            HearBookLog.error("引擎", "模型「$modelId」加载失败（state=${engine.state.value}）")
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
        var inQuote = false
        for (seg in segments) {
            val dialog = inQuote || TxtParser.isDialog(seg)
            inQuote = scanQuote(inQuote, seg)
            val vid = if (dialogVoiceId >= 0 && dialog) dialogVoiceId else voiceId
            engine.speak(seg, VoiceRef(modelId, vid)) { pcm ->
                chunks.add(pcm)
                samples += pcm.size
            }.onFailure { err -> throw HearBookTtsException(err) }
        }
        if (samples <= 0) {
            WavUtils.writeSilence(outFile, sampleRate, 250)
            return 250
        }
        WavUtils.writeWav(outFile, pcm16(chunks, samples), sampleRate)
        return (samples * 1000L / sampleRate.toLong()).toInt()
    }

    fun cancel() = engine.cancel()

    suspend fun close() {
        engine.cancel()
        runCatching { engine.release() }
            .onFailure { HearBookLog.warn("引擎", "释放本地引擎失败：${it.message}") }
    }

    /** float PCM -> 16bit 单声道小端 */
    /** 跨片段的引号状态：长对白被切段后，后半段仍用对白音色 */
    private fun scanQuote(inside: Boolean, s: String): Boolean {
        var q = inside
        for (c in s) {
            when (c) {
                '“', '「', '‘' -> q = true
                '”', '」', '’' -> q = false
                '"' -> q = !q
            }
        }
        return q
    }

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
