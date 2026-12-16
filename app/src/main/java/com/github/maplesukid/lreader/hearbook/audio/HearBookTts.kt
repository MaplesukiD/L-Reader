package com.github.maplesukid.lreader.hearbook.audio

import android.content.Context
import android.os.SystemClock
import com.github.maplesukid.lreader.core.data.HearBookLog
import com.github.maplesukid.lreader.core.data.TxtParser
import com.github.maplesukid.tts.local.EngineState
import com.github.maplesukid.tts.local.LocalTts
import com.github.maplesukid.tts.local.SherpaTtsEngine
import com.github.maplesukid.tts.local.SystemTtsEngine
import com.github.maplesukid.tts.local.TtsError
import com.github.maplesukid.tts.local.TtsModelStorage
import com.github.maplesukid.tts.local.TtsModels
import com.github.maplesukid.tts.local.VoiceRef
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
class HearBookTts(context: Context) {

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
        const val DIALOG_VOICE_OFF = -1
        const val DIALOG_VOICE_FEMALE = 1
        const val DIALOG_VOICE_MALE = 2
        const val DIALOG_VOICE_MALE_EMOTION = 3

        /** 对白音色 ID 映射到离线模型 ID；-1 表示关闭（同旁白） */
        fun dialogModelFor(dialogVoiceId: Int): String? = when (dialogVoiceId) {
            DIALOG_VOICE_FEMALE -> TtsModels.FEMALE_YOUNG
            DIALOG_VOICE_MALE -> TtsModels.MALE_YOUNG
            DIALOG_VOICE_MALE_EMOTION -> TtsModels.MALE_EMOTION
            else -> null
        }

        fun dialogVoiceLabel(dialogVoiceId: Int, modelId: String = ""): String = when (dialogVoiceId) {
            DIALOG_VOICE_FEMALE -> "标贝女声"
            DIALOG_VOICE_MALE -> "超文男声"
            DIALOG_VOICE_MALE_EMOTION -> "凡尘男声"
            else -> "同旁白"
        }

        private val DIALOG_QUOTE_REGEX = Regex("""“[^”]+”|「[^」]+」|『[^』]+』|"[^"]+"""")
        private val NON_SPEECH_PREFIX_REGEX = Regex("""(?:叫做|称为|名为|所谓|写着|刻着|显示|弹出|标着|印着|提示|命名为|号称|叫|称)[：:\s]*$""")
        private val FEMALE_CUE_REGEX = Regex("""她[说道笑问喊叫冷轻叹点头摇微低哭怒骂哼回]|[少老]?女子|少女|女人|姑娘|师姐|师妹|姐姐|妹妹|小姐|夫人|母亲|女孩|女生|美人|仙子|魔女|圣女|皇后|公主|太后|丫鬟|女修""")
        private val MALE_CUE_REGEX = Regex("""他[说道笑问喊叫冷轻叹点头摇微低怒骂哼回]|[少老]?男子|少年|男人|大汉|老者|老头|师兄|师弟|兄长|公子|少爷|父亲|男孩|男生|青年|汉子|壮汉|皇帝|皇子|王爷|将军|老爷|长老|男修""")

        enum class DialogRole { NARRATION, MALE, FEMALE }

        data class DialogSpan(val text: String, val role: DialogRole)

        /** 判断引号内容是否为“假对话”（专有名词、技能名、强调词或非说话引用） */
        private fun isFakeDialog(fullText: String, match: MatchResult): Boolean {
            val raw = match.value
            val inner = if (raw.length >= 2) raw.substring(1, raw.length - 1).trim() else raw.trim()
            if (inner.isEmpty()) return true
            // 规则 1：短词（<=5字）且不含任何句末或停顿标点，大概率是专有名词/强调词（如“筑基期”“系统”）
            if (inner.length <= 5 && inner.none { it in "。！？…!?，," }) return true
            // 规则 2：引号前紧跟非说话动词（如 所谓“...” / 写着“...” / 名为“...”）
            val prefixStart = (match.range.first - 8).coerceAtLeast(0)
            val prefix = fullText.substring(prefixStart, match.range.first)
            if (NON_SPEECH_PREFIX_REGEX.containsMatchIn(prefix)) return true
            return false
        }

        /** 保守性别推断：优先看本句紧邻上下文，其次看前一句；拿不准统一回退 MALE（默认对白音色） */
        private fun inferDialogRole(fullText: String, match: MatchResult, prevContext: String): DialogRole {
            val localBefore = fullText.substring((match.range.first - 24).coerceAtLeast(0), match.range.first)
            val localAfter = fullText.substring(match.range.last + 1, (match.range.last + 1 + 16).coerceAtMost(fullText.length))
            val localCtx = "$localBefore $localAfter"
            val fLocal = FEMALE_CUE_REGEX.findAll(localCtx).lastOrNull()
            val mLocal = MALE_CUE_REGEX.findAll(localCtx).lastOrNull()
            if (fLocal != null && mLocal == null) return DialogRole.FEMALE
            if (mLocal != null && fLocal == null) return DialogRole.MALE
            if (fLocal != null && mLocal != null) {
                // 两者都出现时，取离引号更近的一方
                val quotePos = localBefore.length
                val fDist = kotlin.math.abs(fLocal.range.first - quotePos)
                val mDist = kotlin.math.abs(mLocal.range.first - quotePos)
                return if (fDist < mDist) DialogRole.FEMALE else DialogRole.MALE
            }
            if (prevContext.isNotEmpty()) {
                val prevTail = prevContext.takeLast(32)
                val fPrev = FEMALE_CUE_REGEX.findAll(prevTail).lastOrNull()
                val mPrev = MALE_CUE_REGEX.findAll(prevTail).lastOrNull()
                if (fPrev != null && mPrev == null) return DialogRole.FEMALE
                if (mPrev != null && fPrev == null) return DialogRole.MALE
                if (fPrev != null && mPrev != null) {
                    return if (fPrev.range.last > mPrev.range.last) DialogRole.FEMALE else DialogRole.MALE
                }
            }
            return DialogRole.MALE
        }

        /**
         * 将一段文本拆分为带角色标记的片段（旁白 / 男声对白 / 女声对白）：
         * - 自动过滤专有名词/强调词/非说话引用等假对话；
         * - 同一句内若出现 >=3 段极短碎片则整句降级为旁白，防止高频乱跳；
         * - 相邻同角色片段自动合并。
         */
        internal fun splitDialogSpans(text: String, prevContext: String = ""): List<DialogSpan> {
            val matches = DIALOG_QUOTE_REGEX.findAll(text).toList()
            if (matches.isEmpty()) return listOf(DialogSpan(text, DialogRole.NARRATION))

            val realDialogs = matches.filterNot { isFakeDialog(text, it) }
            if (realDialogs.isEmpty()) return listOf(DialogSpan(text, DialogRole.NARRATION))

            // 规则 3：单句内出现 >=3 段极短对话碎片，整句降级为旁白，避免听感破碎
            if (realDialogs.size >= 3) {
                val avgLen = realDialogs.sumOf { (it.value.length - 2).coerceAtLeast(0) } / realDialogs.size
                if (avgLen <= 8) return listOf(DialogSpan(text, DialogRole.NARRATION))
            }

            val rawSpans = ArrayList<DialogSpan>(realDialogs.size * 2 + 1)
            var cursor = 0
            for (m in realDialogs) {
                if (m.range.first > cursor) {
                    val narr = text.substring(cursor, m.range.first).trim()
                    if (narr.isNotEmpty()) rawSpans.add(DialogSpan(narr, DialogRole.NARRATION))
                }
                val dlg = m.value.trim()
                if (dlg.isNotEmpty()) {
                    val role = inferDialogRole(text, m, prevContext)
                    rawSpans.add(DialogSpan(dlg, role))
                }
                cursor = m.range.last + 1
            }
            if (cursor < text.length) {
                val tail = text.substring(cursor).trim()
                if (tail.isNotEmpty()) rawSpans.add(DialogSpan(tail, DialogRole.NARRATION))
            }
            if (rawSpans.isEmpty()) return listOf(DialogSpan(text, DialogRole.NARRATION))

            // 合并相邻同角色片段
            val merged = ArrayList<DialogSpan>(rawSpans.size)
            for (sp in rawSpans) {
                val last = merged.lastOrNull()
                if (last != null && last.role == sp.role) {
                    merged[merged.lastIndex] = DialogSpan(last.text + sp.text, last.role)
                } else {
                    merged.add(sp)
                }
            }
            return merged
        }
    }

    private val appContext = context.applicationContext
    private val sherpa: LocalTts = SherpaTtsEngine(appContext)
    private val dialogSherpa: LocalTts = SherpaTtsEngine(appContext)
    private val femaleDialogSherpa: LocalTts = SherpaTtsEngine(appContext)
    private val system = SystemTtsEngine(appContext)

    private fun eng(): LocalTts = if (modelId == TtsModels.SYSTEM) system else sherpa

    @Volatile
    private var modelId: String = TtsModels.SYSTEM

    @Volatile
    private var voiceId: Int = 0

    @Volatile
    private var dialogVoiceId: Int = DIALOG_VOICE_OFF

    @Volatile
    private var dialogFemaleVoiceId: Int = DIALOG_VOICE_OFF

    @Volatile
    private var skipBrackets: Boolean = true

    @Volatile
    private var loadFailedLogged = false

    /** 由 [HearBookSession] 在每次合成前同步当前设置 */
    fun configure(
        model: String,
        voice: Int,
        skip: Boolean,
        dialogVoice: Int = DIALOG_VOICE_OFF,
        dialogFemaleVoice: Int = DIALOG_VOICE_OFF,
    ) {
        val norm = TtsModels.normalizeId(model)
        if (modelId != norm) loadFailedLogged = false
        modelId = norm
        voiceId = voice
        dialogVoiceId = dialogVoice
        dialogFemaleVoiceId = dialogFemaleVoice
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
            TxtParser.stripBrackets(text).ifEmpty { text }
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
            val stripped = if (skip) TxtParser.stripBrackets(raw).ifEmpty { raw } else raw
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
        val maleDlgModel = dialogModelFor(dialogVoiceId)
            ?.takeIf { it != model && TtsModelStorage.isModelReady(appContext, it) }
        val femaleDlgModel = dialogModelFor(dialogFemaleVoiceId)
            ?.takeIf { it != model && TtsModelStorage.isModelReady(appContext, it) }
        val hasMultiRole = maleDlgModel != null || femaleDlgModel != null
        val e = if (model == TtsModels.SYSTEM) system else sherpa

        if (pieces.isEmpty()) {
            val wavFallback = if (outFile.extension.equals("wav", true)) outFile
            else File(outFile.parentFile, "${outFile.nameWithoutExtension}.wav")
            WavUtils.writeSilence(wavFallback, sampleRate, 250)
            if (sentenceCount > 0) onSentenceStarts?.invoke(IntArray(sentenceCount))
            return 250
        }
        if (maleDlgModel != null) {
            dialogSherpa.prepare(maleDlgModel)
        }
        if (femaleDlgModel != null && femaleDlgModel != maleDlgModel) {
            femaleDialogSherpa.prepare(femaleDlgModel)
        }
        val chunks = ArrayList<FloatArray>(pieces.size * 2)
        var samples = 0
        var previewPublished = false
        val rateHint = e.sampleRate.takeIf { it > 0 } ?: TtsModels.byId(model).sampleRate
        val sentStartSamples = if (sentenceCount > 0) IntArray(sentenceCount) { -1 } else null
        HearBookLog.info("合成", "开始 ${pieces.size} 段，model=$model male=${maleDlgModel ?: "same"} female=${femaleDlgModel ?: "same"}")
        for ((idx, seg) in pieces.withIndex()) {
            val si = pieceSentenceIndices.getOrNull(idx) ?: -1
            if (sentStartSamples != null && si in sentStartSamples.indices && sentStartSamples[si] < 0) {
                sentStartSamples[si] = samples
            }
            val segChunks = ArrayList<FloatArray>(2)
            try {
                val prevCtx = if (idx > 0) pieces[idx - 1] else ""
                val spans = if (hasMultiRole) {
                    splitDialogSpans(seg, prevCtx)
                } else {
                    listOf(DialogSpan(seg, DialogRole.NARRATION))
                }
                val rNow = e.sampleRate.takeIf { it > 0 } ?: rateHint
                var lastRole: DialogRole? = null
                for (span in spans) {
                    val targetEngine: LocalTts
                    val targetRef: VoiceRef
                    when (span.role) {
                        DialogRole.FEMALE -> {
                            val chosenModel = femaleDlgModel ?: maleDlgModel
                            if (chosenModel != null && chosenModel == femaleDlgModel && chosenModel != maleDlgModel && femaleDialogSherpa.state.value == EngineState.Ready) {
                                targetEngine = femaleDialogSherpa
                                targetRef = VoiceRef(chosenModel, 0)
                            } else if (chosenModel != null && chosenModel == maleDlgModel && dialogSherpa.state.value == EngineState.Ready) {
                                targetEngine = dialogSherpa
                                targetRef = VoiceRef(chosenModel, 0)
                            } else {
                                targetEngine = e
                                targetRef = VoiceRef(model, voice)
                            }
                        }
                        DialogRole.MALE -> {
                            if (maleDlgModel != null && dialogSherpa.state.value == EngineState.Ready) {
                                targetEngine = dialogSherpa
                                targetRef = VoiceRef(maleDlgModel, 0)
                            } else {
                                targetEngine = e
                                targetRef = VoiceRef(model, voice)
                            }
                        }
                        DialogRole.NARRATION -> {
                            targetEngine = e
                            targetRef = VoiceRef(model, voice)
                        }
                    }
                    val spanChunks = ArrayList<FloatArray>(2)
                    targetEngine.speak(span.text, targetRef) { pcm ->
                        if (pcm.isNotEmpty()) spanChunks.add(pcm)
                    }.onFailure { err ->
                        if (err == TtsError.Cancelled) throw CancellationException("合成已取消")
                        HearBookLog.error("合成", "speak 失败：$err")
                        throw HearBookTtsException(err)
                    }
                    if (spanChunks.isNotEmpty()) {
                        // 角色切换处插入 100ms 气口微停顿 + 首尾平滑淡入淡出，消除生硬跳切感
                        if (lastRole != null && lastRole != span.role && segChunks.isNotEmpty()) {
                            val padCount = (rNow * 100 / 1000).coerceAtLeast(1)
                            segChunks.add(FloatArray(padCount))
                        }
                        smoothFadeIn(spanChunks.first(), rNow)
                        smoothFadeOut(spanChunks.last(), rNow)
                        segChunks.addAll(spanChunks)
                        lastRole = span.role
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            }
            if (segChunks.isNotEmpty()) {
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
        HearBookLog.info("合成", "完成 ${pieces.size} 段，推理 ${tInfer - tStart}ms，落盘 ${tEnc - tInfer}ms")
        return durMs
    }

    fun cancel() {
        sherpa.cancel()
        dialogSherpa.cancel()
        femaleDialogSherpa.cancel()
        system.cancel()
    }

    suspend fun close() {
        sherpa.cancel()
        dialogSherpa.cancel()
        femaleDialogSherpa.cancel()
        system.cancel()
        runCatching { sherpa.release() }
            .onFailure { HearBookLog.warn("引擎", "释放本地引擎失败：${it.message}") }
        runCatching { dialogSherpa.release() }
            .onFailure { HearBookLog.warn("引擎", "释放男声对白引擎失败：${it.message}") }
        runCatching { femaleDialogSherpa.release() }
            .onFailure { HearBookLog.warn("引擎", "释放女声对白引擎失败：${it.message}") }
        runCatching { system.release() }
            .onFailure { HearBookLog.warn("引擎", "释放系统引擎失败：${it.message}") }
    }

    suspend fun systemVoices(): List<SystemTtsEngine.SysVoice> = system.voices()

    fun isCurrentModelMissing(): Boolean = isModelMissing(modelId)

    fun isModelMissing(model: String): Boolean {
        val norm = TtsModels.normalizeId(model)
        if (norm == TtsModels.SYSTEM) return false
        return !TtsModelStorage.isModelReady(appContext, norm)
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
