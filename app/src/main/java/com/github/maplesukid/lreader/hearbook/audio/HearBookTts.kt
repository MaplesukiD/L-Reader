package com.github.maplesukid.lreader.hearbook.audio

import android.content.Context
import android.os.SystemClock
import com.github.maplesukid.tts.local.EngineState
import com.github.maplesukid.tts.local.LocalTts
import com.github.maplesukid.tts.local.SherpaTtsEngine
import com.github.maplesukid.tts.local.SystemTtsEngine
import com.github.maplesukid.tts.local.TtsError
import com.github.maplesukid.tts.local.TtsModelStorage
import com.github.maplesukid.tts.local.TtsModels
import com.github.maplesukid.tts.local.VoiceRef
import com.github.michaelbull.result.onFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import java.io.File
import com.github.maplesukid.lreader.hearbook.data.HearBookLog
import com.github.maplesukid.lreader.hearbook.data.TxtParser

/**
 * 合成失败：带上 [TtsError]，[HearBookSession] 据此提示具体原因。
 */
class HearBookTtsException(val error: TtsError) : Exception("本地合成失败：$error")

/**
 * 听书专用合成器：系统兜底 / 女青全文 / 男青全文 / 自动识别多角色多声线。
 *
 * - 语速恒 1.0，倍速在播放端调，缓存不会因变速失效
 * - 合成结果经过软限幅防削波归一化后优先编码为 M4A(AAC) 压缩保存（体积仅为 WAV 的 1/10）
 */
class HearBookTts(context: Context) {

    companion object {
        /** 完整句子上限：控制单次 ONNX 推理字数（~80 字兼顾语调自然与秒级出声，避免超时卡死） */
        internal const val MAX_SEGMENT_CHARS = 80

        /** 首组默认上限：与单次推理上限保持一致，保证首组 1 次推理直出 */
        internal const val DEFAULT_FIRST_GROUP_SIZE = MAX_SEGMENT_CHARS

        /** 系统引擎单次上限 */
        private const val MAX_SYSTEM_SEGMENT_CHARS = 500

        /** 第一优先级：句末强标点，保证语气和节奏完整 */
        private const val STRONG_CUTS = "。！？；…!?;.\n"

        /** 兜底分句标点：仅超长句才在逗号处断开 */
        private const val SOFT_CUTS = "，、,"
    }

    private val appContext = context.applicationContext
    private val sherpa: LocalTts = SherpaTtsEngine(appContext)
    private val system = SystemTtsEngine(appContext)

    private fun eng(): LocalTts = if (modelId == TtsModels.SYSTEM) system else sherpa

    @Volatile
    private var modelId: String = TtsModels.SYSTEM

    @Volatile
    private var voiceId: Int = 0

    /** 对白音色；-1 = 多角色模式默认按上下文自动选声线 */
    @Volatile
    private var dialogVoiceId: Int = -1

    @Volatile
    private var skipBrackets: Boolean = true

    @Volatile
    private var loadFailedLogged = false

    /** 由 [HearBookSession] 在每次合成前同步当前设置 */
    fun configure(model: String, voice: Int, dialogVoice: Int, skip: Boolean) {
        val norm = TtsModels.normalizeId(model)
        if (modelId != norm) loadFailedLogged = false
        modelId = norm
        voiceId = voice
        dialogVoiceId = dialogVoice
        skipBrackets = skip
    }

    /** 优先用引擎真实采样率；引擎还没加载时退回模型目录常量 */
    val sampleRate: Int
        get() = eng().sampleRate.takeIf { it > 0 } ?: TtsModels.byId(modelId).sampleRate

    val isReady: Boolean get() = eng().state.value == EngineState.Ready

    suspend fun ensure(): Boolean {
        val e = eng()
        if (e.state.value == EngineState.Ready) return true
        if (modelId != TtsModels.SYSTEM && !TtsModelStorage.isModelReady(appContext, modelId)) {
            if (!loadFailedLogged) {
                loadFailedLogged = true
                HearBookLog.warn("引擎", "离线语音包「${TtsModels.byId(modelId).name}」尚未下载，请先在设置中下载")
            }
            return false
        }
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

    /** 根据识别到的角色映射当前模型内的真实声线 ID */
    private fun voiceForRole(
        model: String,
        narratorId: Int,
        explicitDialogId: Int,
        role: TxtParser.SpeakerRole,
    ): Int {
        if (role == TxtParser.SpeakerRole.NARRATOR || model != TtsModels.MULTI_ROLE) {
            return narratorId
        }
        if (explicitDialogId >= 0) return explicitDialogId
        val females = TtsModels.multiRoleFemaleIds.filter { it != narratorId }
            .ifEmpty { TtsModels.multiRoleFemaleIds }
        val males = TtsModels.multiRoleMaleIds.filter { it != narratorId }
            .ifEmpty { TtsModels.multiRoleMaleIds }
        return when (role) {
            TxtParser.SpeakerRole.MALE_A -> males[0]
            TxtParser.SpeakerRole.MALE_B -> males.getOrElse(1) { males[0] }
            TxtParser.SpeakerRole.FEMALE_A -> females[0]
            TxtParser.SpeakerRole.FEMALE_B -> females.getOrElse(1) { females[0] }
            TxtParser.SpeakerRole.DIALOG -> if (narratorId in TtsModels.multiRoleMaleIds) females[0] else males[0]
            TxtParser.SpeakerRole.NARRATOR -> narratorId
        }
    }

    /**
     * 合成一段文本并写入磁盘（优先 M4A 压缩，不支持编码器时回退 WAV），返回时长(ms)。
     *
     * 若提供了 [previewFile] 且分段数 >= 2，第 0 段合成完立即直出 WAV 到 [previewFile] 并回调 [onPreviewReady]，
     * 播放器立刻出声，剩余分段继续合成并复用第 0 段 PCM 共同归一化写入 [outFile]，绝不重复推理。
     */
    suspend fun synthesizeTo(
        text: String,
        outFile: File,
        previewFile: File? = null,
        onPreviewReady: ((file: File, durMs: Int) -> Unit)? = null,
    ): Int {
        if (!ensure()) {
            val err = if (isCurrentModelMissing()) TtsError.ModelMissing else TtsError.Load()
            throw HearBookTtsException(err)
        }

        val tStart = SystemClock.elapsedRealtime()
        val model = modelId
        val voice = voiceId
        val dialogVoice = dialogVoiceId
        val skip = skipBrackets
        val e = if (model == TtsModels.SYSTEM) system else sherpa

        val speakText = if (skip) {
            TxtParser.stripBrackets(text).ifEmpty { text }
        } else {
            text
        }
        val maxSeg = if (model == TtsModels.SYSTEM) MAX_SYSTEM_SEGMENT_CHARS else MAX_SEGMENT_CHARS
        val rawRoleChunks = if (model == TtsModels.MULTI_ROLE) {
            TxtParser.splitSmartRoleSegments(speakText).map { rs ->
                rs.text to voiceForRole(model, voice, dialogVoice, rs.role)
            }
        } else {
            // 单音色（女青全文 / 男青全文 / 系统兜底）绝不在引号处切碎，保留整句天然语调
            listOf(speakText to voice)
        }
        // 相邻同一声线合并后再按整句标点切分，消除引号边界生硬断气感
        val mergedByVoice = ArrayList<Pair<String, Int>>(rawRoleChunks.size)
        for ((txt, vid) in rawRoleChunks) {
            if (txt.isBlank()) continue
            val prev = mergedByVoice.lastOrNull()
            if (prev != null && prev.second == vid) {
                mergedByVoice[mergedByVoice.lastIndex] = (prev.first + txt) to vid
            } else {
                mergedByVoice.add(txt to vid)
            }
        }
        val pieces = ArrayList<Pair<String, Int>>()
        for ((txt, vid) in mergedByVoice) {
            for (seg in splitSegments(txt, maxSeg)) pieces.add(seg to vid)
        }
        if (pieces.isEmpty()) {
            val wavFallback = File(outFile.parentFile, "${outFile.nameWithoutExtension}.wav")
            WavUtils.writeSilence(wavFallback, sampleRate, 250)
            return 250
        }
        val chunks = ArrayList<FloatArray>(pieces.size)
        var samples = 0
        var previewPublished = false
        HearBookLog.info("合成", "开始 ${pieces.size} 段，共 ${speakText.length} 字，model=$model voice=$voice")
        for ((idx, pair) in pieces.withIndex()) {
            val (seg, vid) = pair
            try {
                e.speak(seg, VoiceRef(model, vid)) { pcm ->
                    chunks.add(pcm)
                    samples += pcm.size
                }.onFailure { err ->
                    if (err == TtsError.Cancelled) throw CancellationException("合成已取消")
                    HearBookLog.error("合成", "speak 失败：$err")
                    throw HearBookTtsException(err)
                }
            } catch (ce: CancellationException) {
                throw ce
            }
            if (!previewPublished && idx == 0 && pieces.size > 1 && previewFile != null && onPreviewReady != null && samples > 0) {
                previewPublished = true
                val rateNow = e.sampleRate.takeIf { it > 0 } ?: TtsModels.byId(model).sampleRate
                val prevPcm = AudioCodec.pcm16Normalized(chunks, samples)
                val prevMs = (samples * 1000L / rateNow.toLong()).toInt()
                WavUtils.writeWav(previewFile, prevPcm, rateNow)
                onPreviewReady(previewFile, prevMs)
            }
        }
        val tInfer = SystemClock.elapsedRealtime()
        if (samples <= 0) {
            val wavFallback = File(outFile.parentFile, "${outFile.nameWithoutExtension}.wav")
            WavUtils.writeSilence(wavFallback, sampleRate, 250)
            return 250
        }
        val rate = e.sampleRate.takeIf { it > 0 } ?: TtsModels.byId(model).sampleRate
        val pcmBytes = AudioCodec.pcm16Normalized(chunks, samples)
        val durMs = (samples * 1000L / rate.toLong()).toInt()
        val ctx = currentCoroutineContext()
        if (outFile.extension.equals("m4a", ignoreCase = true)) {
            if (!AudioCodec.encodeM4a(pcmBytes, rate, outFile) { !ctx.isActive }) {
                val wavFallback = File(outFile.parentFile, "${outFile.nameWithoutExtension}.wav")
                WavUtils.writeWav(wavFallback, pcmBytes, rate)
            }
        } else {
            WavUtils.writeWav(outFile, pcmBytes, rate)
        }
        val tEnc = SystemClock.elapsedRealtime()
        HearBookLog.info("合成", "完成 ${pieces.size} 段，推理 ${tInfer - tStart}ms，编码落盘 ${tEnc - tInfer}ms")
        return durMs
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

    suspend fun systemVoices(): List<SystemTtsEngine.SysVoice> = system.voices()

    fun systemVoiceName(id: Int): String = system.voiceName(id)

    fun isCurrentModelMissing(): Boolean = isModelMissing(modelId)

    fun isModelMissing(model: String): Boolean {
        val norm = TtsModels.normalizeId(model)
        if (norm == TtsModels.SYSTEM) return false
        return !TtsModelStorage.isModelReady(appContext, norm)
    }

    /** 优先在句末强标点断句（保持模型自然韵律），单句超长时才退到逗号 */
    private fun splitSegments(text: String, maxLen: Int = MAX_SEGMENT_CHARS): List<String> {
        val out = ArrayList<String>()
        var start = 0
        while (start < text.length) {
            val end = minOf(start + maxLen, text.length)
            var cut = -1
            if (end < text.length) {
                for (i in end - 1 downTo start + 1) {
                    if (text[i] in STRONG_CUTS) {
                        cut = i + 1
                        break
                    }
                }
                if (cut < 0) {
                    for (i in end - 1 downTo start + 1) {
                        if (text[i] in SOFT_CUTS) {
                            cut = i + 1
                            break
                        }
                    }
                }
            }
            if (cut < 0) cut = end
            val seg = text.substring(start, cut).trim()
            if (seg.isNotEmpty()) out.add(seg)
            start = cut
        }
        return out
    }
}
