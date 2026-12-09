package com.github.maplesukid.lreader.hearbook

import android.content.Context
import com.github.maplesukid.tts.local.EngineState
import com.github.maplesukid.tts.local.LocalTts
import com.github.maplesukid.tts.local.SherpaTtsEngine
import com.github.maplesukid.tts.local.SystemTtsEngine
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

        /** 系统引擎单次上限：长段按句读切到 500 字以内，调用次数少一个量级 */
        private const val MAX_SYSTEM_SEGMENT_CHARS = 500

        /** 分段优先在这些字符后断开 */
        private const val CUTS = "。！？；…，、,.!?;"
    }

    private val appContext = context.applicationContext
    private val sherpa: LocalTts = SherpaTtsEngine(appContext.assets)
    private val system = SystemTtsEngine(context.applicationContext)

    /** 当前模型对应的引擎：系统语音走系统引擎，其余走 sherpa */
    private fun eng(): LocalTts = if (modelId == TtsModels.SYSTEM) system else sherpa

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
        get() = eng().sampleRate.takeIf { it > 0 } ?: TtsModels.byId(modelId).sampleRate

    val isReady: Boolean get() = eng().state.value == EngineState.Ready

    suspend fun ensure(): Boolean {
        val e = eng()
        if (e.state.value == EngineState.Ready) return true
        // 崩在原生层时 Java 崩溃捕获抓不到，靠这两行日志定位是"加载中"还是"合成中"
        HearBookLog.info("引擎", "开始加载模型 $modelId")
        val ok = e.prepare(modelId)
        HearBookLog.info("引擎", "加载模型 $modelId 结果=$ok state=${e.state.value}")
        if (ok) return true
        if (!loadFailedLogged) {
            loadFailedLogged = true
            HearBookLog.error("引擎", "模型「$modelId」加载失败（state=${e.state.value}）")
        }
        return false
    }

    /**
     * 合成一段文本到 wav，返回时长(ms)。引擎不可用时抛 [HearBookTtsException]。
     */
    suspend fun synthesizeTo(text: String, outFile: File): Int {
        if (!ensure()) throw HearBookTtsException(TtsError.Load())

        // 配置快照：整本后台生成可能复用前台同一台引擎（省一份模型内存），
        // 两边并发合成时中途改配置也不会把一次合成切成两种声音。
        val model = modelId
        val voice = voiceId
        val dialogVoice = dialogVoiceId
        val skip = skipBrackets
        // 采样率不能在这时取：系统引擎首次合成前 cachedRate 是 0，
        // 这里只能拿到 TtsModels 的常量 fallback（16000），
        // 设备实际是 24k 的话首条音频头就写错了。循环里每次 speak
        // 都会 updateRateFrom，写盘时再读就是真实值。
        val e = if (model == TtsModels.SYSTEM) system else sherpa

        val speakText = if (skip) {
            TxtParser.stripBrackets(text).ifEmpty { text }
        } else {
            text
        }
        // 先按引号边界切成旁白/对白片段，各用各的音色，最后按原文顺序拼起来。
        // 以前整段只看开头定音色，"他说：“你好。”然后走了"这种整段按旁白念，
        // 引号里的对白串了音色。分角色 + 长片段再按句读切分（sherpa 80 字以内；
        // 系统引擎单次能吃长文本，切 500 字以内减少调用次数）。
        val maxSeg = if (model == TtsModels.SYSTEM) MAX_SYSTEM_SEGMENT_CHARS else MAX_SEGMENT_CHARS
        val pieces = ArrayList<Pair<String, Boolean>>()
        for (rs in TxtParser.splitRoleSegments(speakText)) {
            for (seg in splitSegments(rs.text, maxSeg)) pieces.add(seg to rs.dialog)
        }
        if (pieces.isEmpty()) {
            WavUtils.writeSilence(outFile, sampleRate, 250)
            return 250
        }
        val chunks = ArrayList<FloatArray>(pieces.size)
        var samples = 0
        HearBookLog.info("合成", "开始 ${pieces.size} 段，共 ${speakText.length} 字，model=$model voice=$voice")
        for ((seg, dialog) in pieces) {
            val vid = if (dialogVoice >= 0 && dialog) dialogVoice else voice
            e.speak(seg, VoiceRef(model, vid)) { pcm ->
                chunks.add(pcm)
                samples += pcm.size
            }.onFailure { err ->
                HearBookLog.error("合成", "speak 失败：$err")
                throw HearBookTtsException(err)
            }
        }
        HearBookLog.info("合成", "完成 ${pieces.size} 段，${samples} 采样点")
        if (samples <= 0) {
            WavUtils.writeSilence(outFile, sampleRate, 250)
            return 250
        }
        // 写盘时才定采样率：系统引擎首条在这里已经学到真实值，不再用 16k 常量
        val rate = e.sampleRate.takeIf { it > 0 } ?: TtsModels.byId(model).sampleRate
        WavUtils.writeWav(outFile, pcm16(chunks, samples), rate)
        return (samples * 1000L / rate.toLong()).toInt()
    }

    fun cancel() {
        sherpa.cancel()
        system.cancel()
    }

    suspend fun close() {
        sherpa.cancel()
        system.cancel()
        runCatching { sherpa.release() }
            .onFailure { HearBookLog.warn("引擎", "释放本地引擎失败：${it.message}") }
        runCatching { system.release() }
            .onFailure { HearBookLog.warn("引擎", "释放系统引擎失败：${it.message}") }
    }

    /** 系统语音列表（跟设备走）：设置页语音选择用；引擎未初始化返回空 */
    suspend fun systemVoices(): List<SystemTtsEngine.SysVoice> = system.voices()

    fun systemVoiceName(id: Int): String = system.voiceName(id)

    /**
     * 模型文件缺失判断：sherpa 看 assets 下有没有东西；系统引擎永远可用。
     * 开章失败时用它决定提示"切系统引擎"还是"模型加载失败"。
     */
    /** 当前模型的模型文件是否缺失 */
    fun isCurrentModelMissing(): Boolean = isModelMissing(modelId)

    fun isModelMissing(model: String): Boolean {
        if (model == TtsModels.SYSTEM) return false
        return runCatching {
            val files = appContext.assets.list("tts/$model")
            files == null || files.isEmpty()
        }.getOrDefault(false)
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

    /** 按句读切分（默认 ≤80 字）；没有句读就硬切 */
    private fun splitSegments(text: String, maxLen: Int = MAX_SEGMENT_CHARS): List<String> {
        val out = ArrayList<String>()
        var start = 0
        while (start < text.length) {
            val end = minOf(start + maxLen, text.length)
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
