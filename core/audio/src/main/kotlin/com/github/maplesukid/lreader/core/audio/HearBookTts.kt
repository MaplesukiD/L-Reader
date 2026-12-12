package com.github.maplesukid.lreader.core.audio

import android.os.SystemClock
import com.github.maplesukid.lreader.core.diagnostics.DiagnosticSink
import com.github.maplesukid.lreader.core.diagnostics.error
import com.github.maplesukid.lreader.core.diagnostics.info
import com.github.maplesukid.lreader.core.diagnostics.warn
import com.github.maplesukid.lreader.core.text.TocParser
import com.github.maplesukid.lreader.core.tts.api.EngineState
import com.github.maplesukid.lreader.core.tts.api.LocalTts
import com.github.maplesukid.lreader.core.tts.api.SystemVoice
import com.github.maplesukid.lreader.core.tts.api.SystemVoiceProvider
import com.github.maplesukid.lreader.core.tts.api.TtsEngineFactory
import com.github.maplesukid.lreader.core.tts.api.TtsError
import com.github.maplesukid.lreader.core.tts.api.TtsModels
import com.github.maplesukid.lreader.core.tts.api.TtsPackManager
import com.github.maplesukid.lreader.core.tts.api.VoiceRef
import com.github.michaelbull.result.onFailure
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

/**
 * 合成失败：带上 [TtsError]，[HearBookSession] 据此提示具体原因。
 */
class HearBookTtsException(val error: TtsError) : Exception("本地合成失败：$error")

/**
 * 听书专用合成器：系统兜底 / 女青全文 / 男青全文。
 *
 * - 语速恒 1.0，倍速在播放端调，缓存不会因变速失效
 * - 合成前做网文标点清洗（规范破折号/省略号/装饰符号），减少词典错断与吞字
 * - 合成结果经过软限幅防削波归一化后按后缀写入 M4A(96kbps) 或直出 WAV
 */
class HearBookTts(
    private val engines: TtsEngineFactory,
    private val packManager: TtsPackManager,
    private val voiceProvider: SystemVoiceProvider,
    private val diagnostics: DiagnosticSink,
) {

    companion object {
        /** 单次 ONNX 推理字数上限（放宽至 110 字，正常单句不再被腰斩重启语气） */
        internal const val MAX_SEGMENT_CHARS = 110

        /** 首组默认上限：保持 50 字轻量化起播包，保证首句 1 次推理秒出声 */
        internal const val DEFAULT_FIRST_GROUP_SIZE = 50

        /** 系统引擎单次上限 */
        private const val MAX_SYSTEM_SEGMENT_CHARS = 500

        /** 第一优先级：句末强标点，保证语气和节奏完整 */
        private const val STRONG_CUTS = "。！？；…!?;.\n"

        /** 兜底分句标点：超长句退到逗号/顿号/冒号断开 */
        private const val SOFT_CUTS = "，、,：:"

        private val reDash = Regex("[—─━]{2,}|--+")
        private val reEllipsis = Regex("\\.{3,}|…+")
        private val reDecorSymbols = Regex("[*#=★☆◆◇■□●○▲△▼▽※→←↑↓]+")
        private val reSpace = Regex("[ \\t]{2,}")
        private val reCjkInnerSpace = Regex("""(?<=[\u4e00-\u9fff，。！？；：、“”‘’「」『』（）]) +(?=[\u4e00-\u9fff，。！？；：、“”‘’「」『』（）])""")

        /**
         * 规范化小说朗读文本：
         * - 破折号统一转成逗号停顿，避免前端当成未知符号吞字或卡顿；
         * - 多重省略号收敛为单 `…`；
         * - 清理章节分割线/装饰字符与中文字符间的多余空格（避免被当成停顿 token 误喘气）。
         */
        fun cleanForTts(raw: String): String {
            if (raw.isBlank()) return ""
            return raw
                .replace(reDash, "，")
                .replace(reEllipsis, "…")
                .replace(reDecorSymbols, " ")
                .replace(reSpace, " ")
                .replace(reCjkInnerSpace, "")
                .trim()
        }

        /** 对分片首尾做 5ms 平滑淡入 / 淡出，消除与换气静音衔接时的爆音/咔哒杂音 */
        private fun smoothFadeIn(pcm: FloatArray, sampleRate: Int) {
            if (pcm.isEmpty()) return
            val fade = minOf((sampleRate * 5 / 1000).coerceAtLeast(16), pcm.size / 4)
            for (i in 0 until fade) pcm[i] *= (i + 1).toFloat() / fade
        }

        private fun smoothFadeOut(pcm: FloatArray, sampleRate: Int) {
            if (pcm.isEmpty()) return
            val fade = minOf((sampleRate * 5 / 1000).coerceAtLeast(16), pcm.size / 4)
            for (i in 0 until fade) pcm[pcm.lastIndex - i] *= (i + 1).toFloat() / fade
        }

        /** 按片段末尾标点补足轻量句间换气静默（模型自带尾音停顿，只补少量避免双重停顿叠加） */
        internal fun breathingPauseMs(segment: String): Int {
            val s = segment.trimEnd()
            if (s.isEmpty()) return 0
            // 跳过句尾反引号/反括号再看真实停顿标点（如 "好吧。”"）
            var i = s.lastIndex
            while (i >= 0 && s[i] in "”’」』\"'）)】") i--
            if (i < 0) return 60
            val c = s[i]
            return when {
                c == '；' || c == ';' -> 85
                c in STRONG_CUTS -> 115
                c in SOFT_CUTS -> 0
                else -> 0
            }
        }
    }

    private val sherpa: LocalTts = engines.sherpa()
    private val system: LocalTts = engines.system()

    private fun eng(): LocalTts = if (modelId == TtsModels.SYSTEM) system else sherpa

    @Volatile
    private var modelId: String = TtsModels.SYSTEM

    @Volatile
    private var voiceId: Int = 0

    @Volatile
    private var skipBrackets: Boolean = true

    @Volatile
    private var loadFailedLogged = false

    /** 由 [HearBookSession] 在每次合成前同步当前设置 */
    fun configure(model: String, voice: Int, skip: Boolean) {
        val norm = TtsModels.normalizeId(model)
        if (modelId != norm) loadFailedLogged = false
        modelId = norm
        voiceId = voice
        skipBrackets = skip
    }

    /** 优先用引擎真实采样率；引擎还没加载时退回模型目录常量 */
    val sampleRate: Int
        get() = eng().sampleRate.takeIf { it > 0 } ?: TtsModels.byId(modelId).sampleRate

    val isReady: Boolean get() = eng().state.value == EngineState.Ready

    suspend fun ensure(): Boolean {
        val e = eng()
        if (e.state.value == EngineState.Ready) return true
        if (modelId != TtsModels.SYSTEM && !packManager.isReady(modelId)) {
            if (!loadFailedLogged) {
                loadFailedLogged = true
                diagnostics.warn("引擎", "离线语音包「${TtsModels.byId(modelId).name}」尚未下载，请先在设置中下载")
            }
            return false
        }
        diagnostics.info("引擎", "开始加载模型 $modelId")
        val ok = e.prepare(modelId)
        diagnostics.info("引擎", "加载模型 $modelId 结果=$ok state=${e.state.value}")
        if (ok) return true
        if (!loadFailedLogged) {
            loadFailedLogged = true
            diagnostics.error("引擎", "模型「$modelId」加载失败（state=${e.state.value}）")
        }
        return false
    }

    /**
     * 合成一段文本并写入磁盘（按 [outFile] 扩展名写 M4A 或直出 WAV），返回时长(ms)。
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
        val model = modelId
        val skip = skipBrackets
        val stripped = if (skip) {
            TocParser.stripBrackets(text).ifEmpty { text }
        } else {
            text
        }
        val speakText = cleanForTts(stripped).ifEmpty { stripped }
        val maxSeg = if (model == TtsModels.SYSTEM) MAX_SYSTEM_SEGMENT_CHARS else MAX_SEGMENT_CHARS
        val pieces = splitSegments(speakText, maxSeg)
        return synthesizePieces(pieces, outFile, previewFile, onPreviewReady)
    }

    /**
     * 按句边界逐句合成一整组音频并精准记录每句起播毫秒 [onSentenceStarts]，
     * 确保点击任意句与播放高亮 100% 严丝合缝。
     */
    suspend fun synthesizeGroup(
        groupSentences: List<String>,
        outFile: File,
        previewFile: File? = null,
        onPreviewReady: ((file: File, durMs: Int) -> Unit)? = null,
        onSentenceStarts: ((IntArray) -> Unit)? = null,
    ): Int {
        if (!ensure()) {
            val err = if (isCurrentModelMissing()) TtsError.ModelMissing else TtsError.Load()
            throw HearBookTtsException(err)
        }
        val model = modelId
        val skip = skipBrackets
        val maxSeg = if (model == TtsModels.SYSTEM) MAX_SYSTEM_SEGMENT_CHARS else MAX_SEGMENT_CHARS
        val pieces = ArrayList<String>(groupSentences.size)
        val pieceSentIdx = ArrayList<Int>(groupSentences.size)
        for ((si, raw) in groupSentences.withIndex()) {
            val stripped = if (skip) TocParser.stripBrackets(raw).ifEmpty { raw } else raw
            val cleaned = cleanForTts(stripped).ifEmpty { stripped }
            if (cleaned.isBlank()) continue
            val segs = splitSegments(cleaned, maxSeg)
            for (seg in segs) {
                pieces.add(seg)
                pieceSentIdx.add(si)
            }
        }
        var capturedStarts: IntArray? = null
        val dur = synthesizePieces(
            pieces = pieces,
            outFile = outFile,
            previewFile = previewFile,
            onPreviewReady = onPreviewReady,
            sentenceCount = groupSentences.size,
            pieceSentenceIndices = pieceSentIdx,
            onSentenceStarts = { capturedStarts = it },
        )
        capturedStarts?.let { onSentenceStarts?.invoke(it) }
        return dur
    }

    private suspend fun synthesizePieces(
        pieces: List<String>,
        outFile: File,
        previewFile: File? = null,
        onPreviewReady: ((file: File, durMs: Int) -> Unit)? = null,
        sentenceCount: Int = 0,
        pieceSentenceIndices: List<Int> = emptyList(),
        onSentenceStarts: ((IntArray) -> Unit)? = null,
    ): Int {
        val tStart = SystemClock.elapsedRealtime()
        val model = modelId
        val voice = voiceId
        val e = if (model == TtsModels.SYSTEM) system else sherpa

        if (pieces.isEmpty()) {
            val wavFallback = if (outFile.extension.equals("wav", true)) outFile
            else File(outFile.parentFile, "${outFile.nameWithoutExtension}.wav")
            WavUtils.writeSilence(wavFallback, sampleRate, 250)
            if (sentenceCount > 0) onSentenceStarts?.invoke(IntArray(sentenceCount))
            return 250
        }
        val chunks = ArrayList<FloatArray>(pieces.size * 2)
        var samples = 0
        var previewPublished = false
        val rateHint = e.sampleRate.takeIf { it > 0 } ?: TtsModels.byId(model).sampleRate
        val sentStartSamples = if (sentenceCount > 0) IntArray(sentenceCount) { -1 } else null
        diagnostics.info("合成", "开始 ${pieces.size} 段，model=$model voice=$voice")
        for ((idx, seg) in pieces.withIndex()) {
            val si = pieceSentenceIndices.getOrNull(idx) ?: -1
            if (sentStartSamples != null && si in sentStartSamples.indices && sentStartSamples[si] < 0) {
                sentStartSamples[si] = samples
            }
            val segChunks = ArrayList<FloatArray>(2)
            try {
                e.speak(seg, VoiceRef(model, voice)) { pcm ->
                    if (pcm.isNotEmpty()) segChunks.add(pcm)
                }.onFailure { err ->
                    if (err == TtsError.Cancelled) throw CancellationException("合成已取消")
                    diagnostics.error("合成", "speak 失败：$err")
                    throw HearBookTtsException(err)
                }
            } catch (ce: CancellationException) {
                throw ce
            }
            if (segChunks.isNotEmpty()) {
                val rNow = e.sampleRate.takeIf { it > 0 } ?: rateHint
                smoothFadeIn(segChunks.first(), rNow)
                smoothFadeOut(segChunks.last(), rNow)
                for (c in segChunks) {
                    chunks.add(c)
                    samples += c.size
                }
            }
            if (!previewPublished && idx == 0 && pieces.size > 1 && previewFile != null && onPreviewReady != null && samples > 0) {
                previewPublished = true
                val rateNow = e.sampleRate.takeIf { it > 0 } ?: rateHint
                val prevPcm = AudioCodec.pcm16Normalized(chunks, samples)
                val prevMs = (samples * 1000L / rateNow.toLong()).toInt()
                WavUtils.writeWav(previewFile, prevPcm, rateNow)
                onPreviewReady(previewFile, prevMs)
            }
            // 分段之间按结尾标点插入自然换气静默，避免连续朗读不喘气
            if (idx < pieces.lastIndex && e !== system && samples > 0) {
                val pauseMs = breathingPauseMs(seg)
                if (pauseMs > 0) {
                    val rNow = e.sampleRate.takeIf { it > 0 } ?: rateHint
                    val padCount = (rNow * pauseMs / 1000).coerceAtLeast(1)
                    chunks.add(FloatArray(padCount))
                    samples += padCount
                }
            }
        }
        val tInfer = SystemClock.elapsedRealtime()
        if (samples <= 0) {
            val wavFallback = if (outFile.extension.equals("wav", true)) outFile
            else File(outFile.parentFile, "${outFile.nameWithoutExtension}.wav")
            WavUtils.writeSilence(wavFallback, sampleRate, 250)
            if (sentenceCount > 0) onSentenceStarts?.invoke(IntArray(sentenceCount))
            return 250
        }
        val rate = e.sampleRate.takeIf { it > 0 } ?: TtsModels.byId(model).sampleRate
        if (sentStartSamples != null && onSentenceStarts != null) {
            var last = 0
            val startsMs = IntArray(sentStartSamples.size) { k ->
                val smp = if (sentStartSamples[k] >= 0) sentStartSamples[k].also { last = it } else last
                (smp * 1000L / rate.toLong()).toInt()
            }
            onSentenceStarts(startsMs)
        }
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
        diagnostics.info("合成", "完成 ${pieces.size} 段，推理 ${tInfer - tStart}ms，落盘 ${tEnc - tInfer}ms")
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
            .onFailure { diagnostics.warn("引擎", "释放本地引擎失败：${it.message}") }
        runCatching { system.release() }
            .onFailure { diagnostics.warn("引擎", "释放系统引擎失败：${it.message}") }
    }

    suspend fun systemVoices(): List<SystemVoice> = voiceProvider.voices()

    fun isCurrentModelMissing(): Boolean = isModelMissing(modelId)

    fun isModelMissing(model: String): Boolean {
        val norm = TtsModels.normalizeId(model)
        if (norm == TtsModels.SYSTEM) return false
        return !packManager.isReady(norm)
    }

    /** 优先在句末强标点断句（保持模型自然韵律），单句超长时退到逗号/冒号 */
    fun splitSegments(text: String, maxLen: Int = MAX_SEGMENT_CHARS): List<String> {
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
