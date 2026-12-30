package com.github.maplesukid.lreader.hearbook.audio

import android.content.Context
import android.os.SystemClock
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.DialogRole
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.DialogSpan
import com.github.maplesukid.lreader.core.data.HearBookLog
import com.github.maplesukid.lreader.core.data.TxtParser
import com.github.maplesukid.tts.local.DialogClassifierStorage
import com.github.maplesukid.tts.local.EngineState
import com.github.maplesukid.tts.local.LocalTts
import com.github.maplesukid.tts.local.OnnxDialogClassifier
import com.github.maplesukid.tts.local.OnnxGenderClassifier
import com.github.maplesukid.tts.local.OnnxNerClassifier
import com.github.maplesukid.tts.local.SherpaTtsEngine
import com.github.maplesukid.tts.local.SystemTtsEngine
import com.github.maplesukid.tts.local.TtsError
import com.github.maplesukid.tts.local.TtsModelStorage
import com.github.maplesukid.tts.local.TtsModels
import com.github.maplesukid.tts.local.VoiceRef
import com.github.michaelbull.result.onFailure
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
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

        /** 单章性别模型推理预算（控制手机端扫描耗时，同时覆盖各主要出场角色） */
        private const val MAX_GENDER_MENTIONS_PER_CHAPTER = 80
        private const val MAX_GENDER_MENTIONS_PER_ENTITY_PER_CHAPTER = 8
        private const val GENDER_CTX_CHARS = GenderScorer.MAX_CONTEXT_CHARS
        internal const val TARGETED_GENDER_SAMPLE_COUNT = 30

        /** 系统引擎单次上限 */
        private const val MAX_SYSTEM_SEGMENT_CHARS = 500

        /** 第一优先级：句末强标点，保证语气和节奏完整 */
        private const val STRONG_CUTS = "。！？；…!?;.\n"

        /** 兜底分句标点：超长句退到逗号/顿号断开（不在冒号处阻断引导语与对白） */
        private const val SOFT_CUTS = "，、,"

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

        /** 对白音色 ID 映射到离线模型 ID；未单独配置时为 null（回退旁白模型，绝不跨性别借用） */
        fun dialogModelFor(dialogVoiceId: Int): String? = when (dialogVoiceId) {
            DIALOG_VOICE_FEMALE -> TtsModels.FEMALE_YOUNG
            DIALOG_VOICE_MALE -> TtsModels.MALE_YOUNG
            DIALOG_VOICE_MALE_EMOTION -> TtsModels.MALE_EMOTION
            else -> null
        }

        fun dialogVoiceLabel(dialogVoiceId: Int, modelId: String = ""): String = when (dialogVoiceId) {
            DIALOG_VOICE_FEMALE -> "清亮女声"
            DIALOG_VOICE_MALE -> "沉稳男声"
            DIALOG_VOICE_MALE_EMOTION -> "情绪男声"
            else -> TtsModels.shortName(modelId)
        }

        /**
         * 角色音色路由快照：
         * - 旁白固定走 [narrationModel]；
         * - 男对白只走 [maleModel]（未选或与旁白同模型时明确走旁白模型，绝不借用女声模型）；
         * - 女对白只走 [femaleModel]（未选或与旁白同模型时明确走旁白模型，绝不借用男声模型）。
         */
        internal data class RoleVoiceRouting(
            val narrationModel: String,
            val maleModel: String,
            val femaleModel: String,
        ) {
            val extraMaleModel: String? get() = maleModel.takeIf { it != narrationModel }
            val extraFemaleModel: String? get() = femaleModel.takeIf { it != narrationModel }
            val multiRoleEnabled: Boolean get() = maleModel != narrationModel || femaleModel != narrationModel
            val dualGender: Boolean get() = maleModel != femaleModel

            fun modelFor(role: DialogRole): String = when (role) {
                DialogRole.NARRATION -> narrationModel
                DialogRole.MALE -> maleModel
                DialogRole.FEMALE -> femaleModel
            }
        }

        internal fun resolveVoiceRouting(
            narrationModel: String,
            dialogMaleId: Int,
            dialogFemaleId: Int,
            isModelReady: (String) -> Boolean,
        ): RoleVoiceRouting {
            val normNarr = TtsModels.normalizeId(narrationModel)
            val maleResolved = dialogModelFor(dialogMaleId)?.takeIf(isModelReady) ?: normNarr
            val femaleResolved = dialogModelFor(dialogFemaleId)?.takeIf(isModelReady) ?: normNarr
            return RoleVoiceRouting(
                narrationModel = normNarr,
                maleModel = maleResolved,
                femaleModel = femaleResolved,
            )
        }

        /**
         * 单片段音色最终解析：
         * 1. 若该片段带有说话人锚点且角色表绑定了已下载就绪的专属离线音色，优先使用专属音色；
         * 2. 否则按默认三角色路由（旁白 / 男对白 / 女对白）兜底，绝不因专属音色未下载而报错。
         */
        internal fun resolvePieceModel(
            piece: DialogScriptParser.ScriptPiece,
            routing: RoleVoiceRouting,
            lookupCharacterVoice: (String) -> String?,
            isModelReady: (String) -> Boolean,
        ): String {
            val spk = piece.speaker
            if (!spk.isNullOrBlank()) {
                val bound = lookupCharacterVoice(spk)
                    ?.let { TtsModels.normalizeId(it) }
                    ?.takeIf { it != TtsModels.SYSTEM && isModelReady(it) }
                if (bound != null) return bound
            }
            return routing.modelFor(piece.role)
        }

        /** 兼容已有调用与单测的轻量转发 */
        internal fun splitDialogSpans(text: String, prevContext: String = ""): List<DialogSpan> =
            DialogScriptParser.splitSingleSentence(text, prevContext)

        /**
         * 喂给 TTS 推理前的角色衔接清洗：
         * - 对白片段剥离首尾包裹引号（“”「」『』"），避免 VITS/Piper 把引号当停顿或未知符号导致双引号处卡顿；
         * - 旁白引导语剥离末尾孤立冒号（：/:），让“陈平安笑道：”平滑衔接到下一段对白。
         */
        internal fun cleanSegmentForSpeak(seg: String, role: DialogRole): String {
            val trimmed = seg.trim()
            if (trimmed.isEmpty()) return ""
            val cleaned = if (role != DialogRole.NARRATION) {
                trimmed.trim('“', '”', '「', '」', '『', '』', '"', '\'').trim()
            } else {
                trimmed.trimEnd('：', ':').trim()
            }
            return cleaned.ifEmpty { trimmed }
        }

        /**
         * 线性重采样：将不同引擎原生采样率（如 16kHz 凡尘男声与 22.05kHz 超文/标贝）统一到输出采样率，
         * 彻底避免跨引擎拼接时因采样率不一致导致的变调（“蚊子叫”）与语速异常。
         */
        internal fun resamplePcm(pcm: FloatArray, srcRate: Int, dstRate: Int): FloatArray {
            if (pcm.isEmpty() || srcRate <= 0 || dstRate <= 0 || srcRate == dstRate) return pcm
            val outLen = ((pcm.size.toLong() * dstRate) / srcRate).toInt().coerceAtLeast(1)
            val out = FloatArray(outLen)
            val ratio = srcRate.toDouble() / dstRate.toDouble()
            val lastIdx = pcm.lastIndex
            for (i in 0 until outLen) {
                val pos = i * ratio
                val idx = pos.toInt()
                if (idx >= lastIdx) {
                    out[i] = pcm[lastIdx]
                } else {
                    val frac = (pos - idx).toFloat()
                    out[i] = pcm[idx] + (pcm[idx + 1] - pcm[idx]) * frac
                }
            }
            return out
        }

        /**
         * 多引擎响度均衡：不同模型（超文/凡尘/标贝）原生输出音量不同，
         * 按片段独立做 RMS 响度对齐（目标 0.13f，限幅防削波与底噪放大），消除拼在一起忽大忽小。
         */
        internal fun normalizeChunkRms(chunks: List<FloatArray>, targetRms: Float = 0.13f) {
            var sumSq = 0.0
            var count = 0L
            var peak = 0f
            for (c in chunks) {
                for (v in c) {
                    sumSq += (v * v).toDouble()
                    val a = kotlin.math.abs(v)
                    if (a > peak) peak = a
                }
                count += c.size
            }
            if (count == 0L) return
            val rms = kotlin.math.sqrt(sumSq / count).toFloat()
            if (rms < 0.005f) return
            var gain = (targetRms / rms).coerceIn(0.45f, 2.2f)
            if (peak * gain > 0.94f) {
                gain = 0.94f / peak
            }
            if (kotlin.math.abs(gain - 1f) < 0.03f) return
            for (c in chunks) {
                for (i in c.indices) {
                    c[i] = (c[i] * gain).coerceIn(-0.98f, 0.98f)
                }
            }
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
    private var speakerPreset: SpeakerV5ClusterDecoder.Preset = SpeakerV5ClusterDecoder.Preset.DEFAULT

    @Volatile
    private var loadFailedLogged = false

    internal val characterStore = BookCharacterGenderStore()

    private val ruleScriptEngine = BookRuleDialogScriptEngine(characterStore, logDecisions = true)
    private val onnxFallbackRuleEngine = BookRuleDialogScriptEngine(characterStore, logDecisions = false)

    @Volatile
    private var scriptEngine: DialogScriptEngine = ruleScriptEngine

    @Volatile
    private var onnxClassifier: OnnxDialogClassifier? = null

    @Volatile
    private var onnxActive: Boolean = false

    private val activeSynthCount = AtomicInteger(0)

    internal val isSynthesizing: Boolean get() = activeSynthCount.get() > 0

    /**
     * 前台紧急起播/低缓冲让路：
     * - 当调用方传入精确紧急判定 [externalBusy]（起播 Preparing/WaitingAudio 或当前章超前缓冲 < 2 段）时，
     *   仅在紧急窗口内挂起让路，一旦进入正常播放且缓冲充足立即放行，避免冷启动整章合成期间把后台 NER/性别扫描彻底饿死；
     * - 未传 [externalBusy] 时退化为检查 [isSynthesizing]。
     */
    private suspend fun awaitForegroundIdle(
        shouldPause: () -> Boolean,
        externalBusy: (() -> Boolean)? = null,
    ): Boolean {
        val isBusy = externalBusy ?: { isSynthesizing }
        while (!shouldPause() && isBusy()) {
            delay(150L)
        }
        return !shouldPause()
    }

    init {
        refreshScriptEngine()
    }

    fun isRoleModelsReady(): Boolean = DialogClassifierStorage.isReady(appContext)

    fun currentModelPackId(): String =
        if (DialogClassifierStorage.isReady(appContext)) DialogClassifierStorage.MODEL_PACK_ID
        else BookCharacterGenderStore.MODEL_PACK_RULE

    fun activeDialogModelLabel(): String = if (onnxActive) "已启用" else "内置规则"

    /** 按本地 4 文件模型包就绪状态自动装配策略（Speaker v5.4 B-Lite 100M，默认 Strict93 听书安全档） */
    fun refreshScriptEngine() {
        val ready = DialogClassifierStorage.isReady(appContext)
        if (ready == onnxActive) return
        onnxClassifier?.close()
        onnxClassifier = null
        if (ready) {
            val vocab = runCatching {
                WordPieceTokenizer.fromFile(DialogClassifierStorage.vocabFile(appContext))
            }.getOrNull()
            if (vocab != null) {
                val clf = OnnxDialogClassifier(
                    context = appContext,
                    onInfo = { info -> HearBookLog.info("ONNX", info) },
                    onError = { err -> HearBookLog.error("ONNX", err) },
                )
                onnxClassifier = clf
                scriptEngine = SpeakerV5DialogScriptEngine(
                    tokenizer = vocab,
                    predictor = object : DialogWindowPredictor {
                        override fun predictWindow(
                            window: SpeakerV5WindowEncoder.EncodedWindow,
                        ): OnnxDialogClassifier.WindowOutput? = clf.predictWindow(
                            inputIds = window.inputIds,
                            attentionMask = window.attentionMask,
                            tokenTypeIds = window.tokenTypeIds,
                            quoteStartPos = window.quoteStartPos,
                            quoteEndPos = window.quoteEndPos,
                            quoteMask = window.quoteMask,
                            spanMask = window.spanMask,
                        )
                    },
                    bookGenderStore = characterStore,
                    fallback = onnxFallbackRuleEngine,
                    config = speakerPreset.config,
                    engineTag = "SpeakerV5.4",
                )
                onnxActive = true
                lastPreparedChapterKey = ""
                HearBookLog.info("对白", "已切换对白模型：角色识别模型 (Speaker v5.4)")
                return
            }
        }
        scriptEngine = ruleScriptEngine
        onnxActive = false
        lastPreparedChapterKey = ""
        HearBookLog.info("对白", "已切换对白模型：内置规则")
    }

    /** 切换剧本解析策略（默认规则引擎；下载角色识别模型包后热切换为 [SpeakerV5DialogScriptEngine]） */
    internal fun setScriptEngine(engine: DialogScriptEngine) {
        scriptEngine = engine
        lastPreparedChapterKey = ""
    }

    private fun cleanSentence(raw: String, skip: Boolean = skipBrackets): String {
        val stripped = if (skip) TxtParser.stripBrackets(raw).ifEmpty { raw } else raw
        return cleanForTts(stripped).ifEmpty { stripped }
    }

    @Volatile
    private var lastPreparedChapterKey: String = ""

    /** 整章加载后通知当前剧本引擎做预处理（规则模式与 ONNX 模式均接入整书角色表，ONNX 模式额外建完整引号槽位索引） */
    fun prepareChapterScript(chapterKey: String, allSentences: List<String>, rawChapterText: String = "") {
        val bookId = chapterKey.substringBefore('#').takeIf { '#' in chapterKey }.orEmpty()
        if (dialogVoiceId == DIALOG_VOICE_OFF && dialogFemaleVoiceId == DIALOG_VOICE_OFF && !characterStore.hasAnyManualVoice(bookId)) return
        val cacheKey = "$chapterKey|$skipBrackets|${allSentences.size}|${rawChapterText.length}"
        if (cacheKey == lastPreparedChapterKey) return
        val skip = skipBrackets
        scriptEngine.prepareChapter(chapterKey, allSentences.map { cleanSentence(it, skip) }, rawChapterText)
        lastPreparedChapterKey = cacheKey
    }

    /** 是否需要对整本书做一次性角色性别表预热（规则与 ONNX 模式共用同一份角色表） */
    fun needsBookCharacterWarmup(bookId: String): Boolean =
        characterStore.needsWarmup(bookId)

    /** 一次性预热整书角色性别表（按章去重，无副作用） */
    fun warmupBookCharacters(bookId: String, chapters: List<Pair<String, String>>) {
        if (bookId.isBlank()) return
        for ((chKey, rawText) in chapters) {
            if (rawText.isNotBlank()) {
                characterStore.ingestChapter(bookId, chKey, rawText)
            }
        }
        characterStore.markWarmedUp(bookId)
    }

    /** 从磁盘缓存加载整书角色性别表（按当前模型包指纹校验，升级模型包时自动清理旧自动证据并保留手动项） */
    fun loadBookCharacterCache(bookId: String, file: File): Boolean =
        characterStore.loadFromFile(bookId, file, expectedModelPackId = currentModelPackId())

    /** 核对内存中当前书的模型包指纹，若检测到升级则清空旧自动证据与剧本缓存 */
    internal fun ensureBookModelPack(bookId: String): Boolean {
        val cleared = characterStore.ensureModelPack(bookId, currentModelPackId())
        if (cleared) invalidateBookScriptCache(bookId)
        return cleared
    }

    internal fun isBookCharacterCacheDirty(bookId: String): Boolean =
        characterStore.isDirty(bookId)

    /** 将整书角色性别表落盘 */
    fun saveBookCharacterCache(bookId: String, file: File) {
        characterStore.saveToFile(bookId, file)
    }

    /** 获取当前书的角色性别表快照（展示全部已确认角色与手动项） */
    internal fun listBookCharacters(bookId: String, includeUnspoken: Boolean = true): List<BookCharacterEntry> =
        characterStore.listCharacters(bookId, includeUnspoken = includeUnspoken)

    internal fun nerScannedChapterCount(bookId: String): Int =
        characterStore.nerScannedChapterCount(bookId)

    internal fun isNerChapterScanned(bookId: String, chapterIndex: Int): Boolean =
        characterStore.isNerChapterScanned(bookId, chapterIndex)

    internal fun untargetedConfirmedSpeakers(bookId: String, limit: Int = 15): List<String> =
        characterStore.untargetedConfirmedSpeakers(bookId, limit)

    internal fun hasResolvedCharacterGender(bookId: String, name: String): Boolean =
        characterStore.hasResolvedGender(bookId, name)

    /**
     * 单遍/两遍流式全书 3 桶定向性别采样（供后台调度使用，不将整本小说一次性读进内存）。
     * - 仅遍历章节一遍，所有说话人共享同一次磁盘读取；
     * - 采用前/中/后 3 桶交错推理 + 压倒性单边共识安全早停（[GenderScorer.hasEarlyStopConsensus]），
     *   每完成 1 名角色立即写入角色表并刷新剧本缓存（`<1ms` 复用窗口 logits），消除冷启动整批阻塞；
     * - 对尝试样本数 >=5 且成功率不足一半的角色保留旧证据不替换，防止模型抖动/teardown 污染角色表。
     */
    internal suspend fun targetedScanSpeakersStreaming(
        bookId: String,
        speakerNames: List<String>,
        chapterCount: Int,
        readChapter: suspend (Int) -> String?,
        sampleCount: Int = TARGETED_GENDER_SAMPLE_COUNT,
        shouldPause: () -> Boolean = { false },
        readChapterBatch: (suspend (List<Int>) -> Map<Int, String>)? = null,
        externalBusy: (() -> Boolean)? = null,
        intraOpThreads: Int = OnnxGenderClassifier.DEFAULT_INTRA_OP_THREADS,
    ): Int {
        val names = speakerNames.filter { it.isNotBlank() }.distinct()
        if (bookId.isBlank() || names.isEmpty() || chapterCount <= 0 || !DialogClassifierStorage.isReady(appContext)) return 0
        if (!awaitForegroundIdle(shouldPause, externalBusy)) return 0
        val sampledBySpeaker = GenderScorer.sampleTargetedMentionsStreaming(
            chapterCount = chapterCount,
            readChapter = readChapter,
            targetNames = names,
            targetCount = sampleCount,
            maxCtxChars = GENDER_CTX_CHARS,
            shouldPause = shouldPause,
            readChapterBatch = readChapterBatch,
            awaitForegroundIdle = { awaitForegroundIdle(shouldPause, externalBusy) },
        )
        if (sampledBySpeaker.isEmpty() || shouldPause()) return 0
        if (!awaitForegroundIdle(shouldPause, externalBusy)) return 0
        val wp = runCatching { WordPieceTokenizer.fromFile(DialogClassifierStorage.vocabFile(appContext)) }.getOrNull()
            ?: return 0
        val genderClf = OnnxGenderClassifier(
            context = appContext,
            onInfo = { info -> HearBookLog.info("性别", info) },
            onError = { err -> HearBookLog.error("性别", err) },
            intraOpThreads = intraOpThreads,
        )
        var scannedSpeakers = 0
        var emptyMarkedSpeakers = 0
        val touched = LinkedHashSet<String>()
        try {
            for (name in names) {
                if (shouldPause()) break
                val rawSamples = sampledBySpeaker[name].orEmpty()
                if (rawSamples.isEmpty()) {
                    characterStore.markTargetedGenderScanned(bookId, name)
                    emptyMarkedSpeakers++
                    continue
                }
                val samples = GenderScorer.interleaveThreeBuckets(rawSamples)
                val deltas = ArrayList<GenderScorer.EvidenceDelta>(samples.size)
                var attempted = 0
                var validCount = 0
                var scoreSum = 0f
                var effSum = 0f
                var femaleVotes = 0
                var maleVotes = 0
                var aborted = false
                for (m in samples) {
                    if (!awaitForegroundIdle(shouldPause, externalBusy)) {
                        aborted = true
                        break
                    }
                    if (intraOpThreads == 1 && isSynthesizing) {
                        delay(12L)
                        if (shouldPause()) {
                            aborted = true
                            break
                        }
                    }
                    attempted++
                    val gEnc = GenderScorer.encodeMention(wp, m.prevCtx, m.target, m.nextCtx)
                    val gLogits = genderClf.predictGenderLogits(
                        inputIds = gEnc.inputIds,
                        attentionMask = gEnc.attentionMask,
                        markerPositions = gEnc.markerPositions,
                    ) ?: continue
                    val delta = GenderScorer.scoreLogits(gLogits)
                    deltas.add(delta)
                    if (!delta.skipped) {
                        validCount++
                        scoreSum += delta.scoreDelta
                        effSum += delta.effWeight
                        if (delta.scoreDelta > 0f) femaleVotes++
                        else if (delta.scoreDelta < 0f) maleVotes++
                        if (GenderScorer.hasEarlyStopConsensus(validCount, scoreSum, effSum, femaleVotes, maleVotes)) {
                            break
                        }
                    }
                }
                if (aborted) break
                val minRequired = if (attempted >= 5) (attempted + 1) / 2 else 1
                if (deltas.size < minRequired) {
                    HearBookLog.info("角色", "定向全书采样跳过：$name（成功 ${deltas.size}/$attempted，低于最小可靠阈值 $minRequired，保留旧证据）")
                    continue
                }
                // A1-Clean-Drop 对齐口径 prior_weight = 0.0，不再累加 priorDeltaSum；每完成 1 人立即刷新剧本缓存
                characterStore.replaceGenderEvidence(bookId, name, deltas, priorDeltaSum = 0f)
                invalidateBookScriptCache(bookId)
                touched.add(name)
                scannedSpeakers++
            }
            if (scannedSpeakers > 0) {
                val summary = characterStore.formatEvidenceSummary(bookId, touched, limit = scannedSpeakers)
                val emptyNote = if (emptyMarkedSpeakers > 0) "，无样本已跳过 $emptyMarkedSpeakers 人" else ""
                HearBookLog.info("角色", "定向全书流式采样完成：+$scannedSpeakers 人（每角色最多 $sampleCount 句$emptyNote）；$summary")
            } else if (emptyMarkedSpeakers > 0) {
                HearBookLog.info("角色", "定向全书流式采样：无样本已标记跳过 $emptyMarkedSpeakers 人")
            }
        } finally {
            genderClf.close()
        }
        return scannedSpeakers + emptyMarkedSpeakers
    }

    /** 手动合并别名，并仅清空内存中的剧本解析缓存（不动已缓存音频） */
    internal fun mergeBookCharacterAlias(bookId: String, alias: String, targetCanonical: String): Boolean {
        val ok = characterStore.mergeAlias(bookId, alias, targetCanonical)
        if (ok) invalidateBookScriptCache(bookId)
        return ok
    }

    /** 手动拆分别名（同时写入禁并集防再误并），并清空内存中的剧本解析缓存 */
    internal fun splitBookCharacterAlias(bookId: String, alias: String): Boolean {
        val ok = characterStore.splitAlias(bookId, alias)
        if (ok) invalidateBookScriptCache(bookId)
        return ok
    }

    /**
     * 批量使用 NER（以及可选 Gender）ONNX 会话扫描多章叙述段：
     * - [runGenderPass] = false（推荐默认路径）：仅加载 60MB `ner.int8.onnx` 抽角色与同句禁并实体对，
     *   扫完立即关闭释放内存，性别统一交由后续全书 3 桶定向采样完成（避免白跑滑窗性别推理与双模型峰值内存叠加）；
     * - 在前台起播/解析/合成繁忙时真正挂起让路（[awaitForegroundIdle]），杜绝与前台抢 CPU 大核。
     */
    internal suspend fun scanChaptersWithModels(
        bookId: String,
        chapters: List<Pair<Int, String>>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        shouldPause: () -> Boolean = { false },
        runGenderPass: Boolean = true,
        externalBusy: (() -> Boolean)? = null,
        intraOpThreads: Int = OnnxNerClassifier.DEFAULT_INTRA_OP_THREADS,
    ): Int {
        if (bookId.isBlank() || chapters.isEmpty() || !DialogClassifierStorage.isReady(appContext)) return 0
        if (!awaitForegroundIdle(shouldPause, externalBusy)) return 0
        val wp = runCatching { WordPieceTokenizer.fromFile(DialogClassifierStorage.vocabFile(appContext)) }.getOrNull()
            ?: return 0
        val tok = NerChunkTokenizer(wp)
        val ner = OnnxNerClassifier(
            context = appContext,
            onInfo = { info -> HearBookLog.info("NER", info) },
            onError = { err -> HearBookLog.error("NER", err) },
            intraOpThreads = intraOpThreads,
        )
        val genderClf = if (runGenderPass) {
            OnnxGenderClassifier(
                context = appContext,
                onInfo = { info -> HearBookLog.info("性别", info) },
                onError = { err -> HearBookLog.error("性别", err) },
                intraOpThreads = intraOpThreads,
            )
        } else null
        var scanned = 0
        var totalMentions = 0
        var totalGenderObs = 0
        val touchedEntities = LinkedHashSet<String>()
        try {
            val total = chapters.size
            for ((idx, pair) in chapters.withIndex()) {
                val (chIdx, rawText) = pair
                if (shouldPause()) break
                if (rawText.isBlank() || characterStore.isNerChapterScanned(bookId, chIdx)) {
                    onProgress(idx + 1, total)
                    continue
                }
                if (!awaitForegroundIdle(shouldPause, externalBusy)) break
                // 同步采集规则性别证据（正则说话人计数写入独立 regexSpeakerCounts，绝不绕过 NER/Speaker 门槛）
                characterStore.ingestChapter(bookId, "$bookId#$chIdx", rawText)
                val (normalizedRaw, chunksWithOrigin) = tok.packChapterChunksWithOrigin(rawText)
                val chEntities = ArrayList<NerChunkTokenizer.BioSpan>()
                val cannotLinkPairs = ArrayList<Pair<String, String>>()
                val perEntityGenderCount = HashMap<String, Int>()
                var chapterGenderCount = 0

                for (chunkWithOrigin in chunksWithOrigin) {
                    if (!awaitForegroundIdle(shouldPause, externalBusy)) break
                    val chunk = chunkWithOrigin.chunk
                    val logits = ner.predictBio(chunk.inputIds, chunk.attentionMask) ?: continue
                    val spans = NerChunkTokenizer.decodeBioEntities(
                        chunk = chunk,
                        bioLogits = logits,
                        minAvgProb = NerChunkTokenizer.HIGH_FREQ_PROB_THRESHOLD,
                        applyMinimalFilter = true,
                    )
                    chEntities.addAll(spans)
                    if (spans.size >= 2) {
                        for (i in spans.indices) {
                            val a = spans[i]
                            for (j in i + 1 until spans.size) {
                                val b = spans[j]
                                if (a.text == b.text) continue
                                if (b.charStart - a.charEnd > 32) break
                                val between = chunk.text.substring(
                                    a.charEnd.coerceAtMost(chunk.text.length),
                                    b.charStart.coerceAtLeast(a.charEnd).coerceAtMost(chunk.text.length),
                                )
                                if (!between.contains('\n') && !between.contains('。') && !between.contains('！') && !between.contains('？')) {
                                    cannotLinkPairs.add(a.text to b.text)
                                }
                            }
                        }
                    }
                    // 仅当显式开启滑窗性别扫描时运行 genderClf（自动/手动主路径均走全书 3 桶定向采样）
                    if (genderClf != null && chapterGenderCount < MAX_GENDER_MENTIONS_PER_CHAPTER) {
                        val txt = chunk.text
                        val rawStarts = chunkWithOrigin.rawCharStarts
                        val rawEnds = chunkWithOrigin.rawCharEnds
                        data class PendingMention(
                            val span: NerChunkTokenizer.BioSpan,
                            val prevCtx: String,
                            val nextCtx: String,
                            val isStrong: Boolean,
                        )
                        val pendingMentions = ArrayList<PendingMention>(spans.size)
                        for (sp in spans) {
                            val firstIdx = sp.charStart
                            val lastIdx = sp.charEnd - 1
                            val rStart = if (firstIdx in rawStarts.indices) rawStarts[firstIdx] else -1
                            val rEnd = if (lastIdx in rawEnds.indices) rawEnds[lastIdx] else -1
                            val useRaw = rStart >= 0 && rEnd > rStart && rEnd <= normalizedRaw.length &&
                                normalizedRaw.substring(rStart, rEnd) == sp.rawText
                            val prevCtx: String
                            val nextCtx: String
                            val isStrong: Boolean
                            if (useRaw) {
                                val ctx = GenderScorer.extractSentenceBoundContext(normalizedRaw, rStart, rEnd, GENDER_CTX_CHARS)
                                prevCtx = ctx.first
                                nextCtx = ctx.second
                                val (ss, se) = GenderScorer.sentenceBoundsAt(normalizedRaw, rStart, rEnd)
                                isStrong = GenderScorer.hasStrongClue(normalizedRaw.substring(ss, se), sp.rawText)
                            } else {
                                val s = sp.charStart.coerceIn(0, txt.length)
                                val e = sp.charEnd.coerceIn(s, txt.length)
                                val ctx = GenderScorer.extractSentenceBoundContext(txt, s, e, GENDER_CTX_CHARS)
                                prevCtx = ctx.first
                                nextCtx = ctx.second
                                val (ss, se) = GenderScorer.sentenceBoundsAt(txt, s, e)
                                isStrong = GenderScorer.hasStrongClue(txt.substring(ss, se), sp.rawText)
                            }
                            pendingMentions.add(PendingMention(sp, prevCtx, nextCtx, isStrong))
                        }
                        pendingMentions.sortByDescending { it.isStrong }
                        for (pm in pendingMentions) {
                            if (chapterGenderCount >= MAX_GENDER_MENTIONS_PER_CHAPTER) break
                            if (!awaitForegroundIdle(shouldPause, externalBusy)) break
                            val sp = pm.span
                            val curCnt = perEntityGenderCount[sp.text] ?: 0
                            if (curCnt >= MAX_GENDER_MENTIONS_PER_ENTITY_PER_CHAPTER) continue
                            if (characterStore.isTargetedGenderScanned(bookId, sp.text)) continue
                            val gEnc = GenderScorer.encodeMention(wp, pm.prevCtx, sp.rawText, pm.nextCtx)
                            val gLogits = genderClf.predictGenderLogits(
                                inputIds = gEnc.inputIds,
                                attentionMask = gEnc.attentionMask,
                                markerPositions = gEnc.markerPositions,
                            ) ?: continue
                            val delta = GenderScorer.scoreLogits(gLogits)
                            // A1-Clean-Drop 对齐口径 prior_weight = 0.0，绝不按提及累加 prior
                            characterStore.recordGenderEvidence(bookId, sp.text, delta, priorDelta = 0f)
                            touchedEntities.add(sp.text)
                            perEntityGenderCount[sp.text] = curCnt + 1
                            chapterGenderCount++
                            if (!delta.skipped) totalGenderObs++
                        }
                    }
                }
                if (!shouldPause()) {
                    characterStore.recordNerChapterEntities(bookId, chIdx, chEntities, cannotLinkPairs)
                    scanned++
                    totalMentions += chEntities.size
                }
                onProgress(idx + 1, total)
            }
            if (scanned > 0) {
                characterStore.markWarmedUp(bookId)
                invalidateBookScriptCache(bookId)
                val modeTag = if (runGenderPass) "NER+性别" else "NER"
                HearBookLog.info("角色", "批量分析($modeTag)完成：+$scanned 章，实体提及 $totalMentions 次，有效性别证据 $totalGenderObs 条，已分析 ${characterStore.nerScannedChapterCount(bookId)} 章")
                if (touchedEntities.isNotEmpty()) {
                    val summary = characterStore.formatEvidenceSummary(bookId, touchedEntities)
                    if (summary.isNotEmpty()) {
                        HearBookLog.info("角色", "证据明细：$summary")
                    }
                }
            }
        } finally {
            ner.close()
            genderClf?.close()
        }
        return scanned
    }

    /** 手动更正/新增角色性别，并仅清空内存中的剧本解析缓存（不动已缓存音频） */
    internal fun setBookCharacterRole(bookId: String, name: String, role: DialogRole): Boolean {
        val ok = characterStore.setManualRole(bookId, name, role)
        if (ok) invalidateBookScriptCache(bookId)
        return ok
    }

    /** 手动绑定或清除某角色的专属离线音色，并清空内存中的剧本解析缓存 */
    internal fun setBookCharacterVoice(bookId: String, name: String, modelId: String?): Boolean {
        val ok = characterStore.setManualVoice(bookId, name, modelId)
        if (ok) invalidateBookScriptCache(bookId)
        return ok
    }

    /** 撤销某角色的手动更正（恢复自动识别） */
    internal fun clearBookCharacterOverride(bookId: String, name: String): Boolean {
        val ok = characterStore.clearManualRole(bookId, name)
        if (ok) invalidateBookScriptCache(bookId)
        return ok
    }

    /** 删除并屏蔽某条角色记录（防止非人名脏词后续再被扫出） */
    internal fun removeBookCharacter(bookId: String, name: String): Boolean {
        val ok = characterStore.removeCharacter(bookId, name)
        if (ok) invalidateBookScriptCache(bookId)
        return ok
    }

    /** 批量删除并屏蔽多条角色记录（供角色表一键清理次要噪音使用） */
    internal fun removeBookCharacters(bookId: String, names: Collection<String>): Int {
        val removed = characterStore.removeCharacters(bookId, names)
        if (removed > 0) invalidateBookScriptCache(bookId)
        return removed
    }

    /** 清空该书在内存里的剧本解析槽位缓存，使后续新生成的音频立刻按最新角色表生效 */
    internal fun invalidateBookScriptCache(bookId: String) {
        scriptEngine.invalidateBookCache(bookId)
        lastPreparedChapterKey = ""
    }

    /** 热切换 Speaker v5.4 多角色识别档位（复用已缓存窗口 logits，零重跑 ONNX） */
    internal fun setSpeakerPreset(preset: SpeakerV5ClusterDecoder.Preset) {
        if (preset == speakerPreset) return
        speakerPreset = preset
        (scriptEngine as? SpeakerV5DialogScriptEngine)?.updateConfig(preset.config)
        lastPreparedChapterKey = ""
        HearBookLog.info("对白", "已切换角色识别档位：${preset.label} (${preset.id})")
    }

    /** 由 [HearBookSession] 在每次合成前同步当前设置 */
    fun configure(
        model: String,
        voice: Int,
        skip: Boolean,
        dialogVoice: Int = DIALOG_VOICE_OFF,
        dialogFemaleVoice: Int = DIALOG_VOICE_OFF,
        presetId: String? = null,
    ) {
        val norm = TtsModels.normalizeId(model)
        if (modelId != norm) loadFailedLogged = false
        modelId = norm
        voiceId = voice
        dialogVoiceId = dialogVoice
        dialogFemaleVoiceId = dialogFemaleVoice
        skipBrackets = skip
        if (presetId != null) {
            setSpeakerPreset(SpeakerV5ClusterDecoder.Preset.fromId(presetId))
        }
        refreshScriptEngine()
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
        chapterKey: String = "",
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
        val routing = resolveVoiceRouting(model, dialogVoiceId, dialogFemaleVoiceId) {
            TtsModelStorage.isModelReady(appContext, it)
        }
        val bookId = chapterKey.substringBefore('#').takeIf { '#' in chapterKey }.orEmpty()
        val multiEnabled = routing.multiRoleEnabled || characterStore.hasAnyManualVoice(bookId)
        activeSynthCount.incrementAndGet()
        try {
            val pieces = scriptEngine.parseGroup(
                chapterKey = chapterKey,
                cleanedSentences = listOf(speakText),
                maxSegChars = maxSeg,
                multiRoleEnabled = multiEnabled,
                dualGender = routing.dualGender,
                splitFn = ::splitSegments,
            )
            return synthesizePieces(pieces, outFile, previewFile, onPreviewReady, bookId = bookId)
        } finally {
            activeSynthCount.decrementAndGet()
        }
    }

    /**
     * 基于整章索引与角色性别表解析一组句子，返回已带 [DialogRole] 与 `sentenceIndex` 的剧本片段。
     * 供「极速句级跳播」在切分首包/尾包前先完成完整男女识别，杜绝硬切字数劈断引号或丢失整书角色表。
     */
    internal fun parseGroupPieces(
        groupSentences: List<String>,
        chapterKey: String = "",
        groupStartSentenceIndex: Int = -1,
    ): List<DialogScriptParser.ScriptPiece> {
        val model = modelId
        val skip = skipBrackets
        val maxSeg = if (model == TtsModels.SYSTEM) MAX_SYSTEM_SEGMENT_CHARS else MAX_SEGMENT_CHARS
        val routing = resolveVoiceRouting(model, dialogVoiceId, dialogFemaleVoiceId) {
            TtsModelStorage.isModelReady(appContext, it)
        }
        val bookId = chapterKey.substringBefore('#').takeIf { '#' in chapterKey }.orEmpty()
        val multiEnabled = routing.multiRoleEnabled || characterStore.hasAnyManualVoice(bookId)
        val cleanedList = groupSentences.map { cleanSentence(it, skip) }
        activeSynthCount.incrementAndGet()
        return try {
            scriptEngine.parseGroup(
                chapterKey = chapterKey,
                cleanedSentences = cleanedList,
                maxSegChars = maxSeg,
                multiRoleEnabled = multiEnabled,
                dualGender = routing.dualGender,
                groupStartSentenceIndex = groupStartSentenceIndex,
                splitFn = ::splitSegments,
            )
        } finally {
            activeSynthCount.decrementAndGet()
        }
    }

    /** 直接合成已解析好角色的片段列表（保留男女/旁白角色与说话人专属音色，不再重复解析） */
    internal suspend fun synthesizePreparsedPieces(
        pieces: List<DialogScriptParser.ScriptPiece>,
        outFile: File,
        chapterKey: String = "",
    ): Int {
        if (!ensure()) {
            val err = if (isCurrentModelMissing()) TtsError.ModelMissing else TtsError.Load()
            throw HearBookTtsException(err)
        }
        val bookId = chapterKey.substringBefore('#').takeIf { '#' in chapterKey }.orEmpty()
        return synthesizePieces(pieces, outFile, bookId = bookId)
    }

    /**
     * 按句边界逐句合成一整组音频并精准记录每句起播毫秒 [onSentenceStarts]，
     * 先在整组句子流上做跨句有状态角色切分，再按 ONNX 字数上限切段，彻底避免长对话被腰斩。
     */
    suspend fun synthesizeGroup(
        groupSentences: List<String>,
        outFile: File,
        previewFile: File? = null,
        onPreviewReady: ((file: File, durMs: Int) -> Unit)? = null,
        onSentenceStarts: ((IntArray) -> Unit)? = null,
        chapterKey: String = "",
        groupStartSentenceIndex: Int = -1,
    ): Int {
        if (!ensure()) {
            val err = if (isCurrentModelMissing()) TtsError.ModelMissing else TtsError.Load()
            throw HearBookTtsException(err)
        }
        val model = modelId
        val skip = skipBrackets
        val maxSeg = if (model == TtsModels.SYSTEM) MAX_SYSTEM_SEGMENT_CHARS else MAX_SEGMENT_CHARS
        val routing = resolveVoiceRouting(model, dialogVoiceId, dialogFemaleVoiceId) {
            TtsModelStorage.isModelReady(appContext, it)
        }
        val resolvedChKey = chapterKey.ifEmpty { outFile.parentFile?.name.orEmpty() }
        val bookId = resolvedChKey.substringBefore('#').takeIf { '#' in resolvedChKey }.orEmpty()
        val multiEnabled = routing.multiRoleEnabled || characterStore.hasAnyManualVoice(bookId)
        val cleanedList = groupSentences.map { cleanSentence(it, skip) }
        activeSynthCount.incrementAndGet()
        try {
            val pieces = scriptEngine.parseGroup(
                chapterKey = resolvedChKey,
                cleanedSentences = cleanedList,
                maxSegChars = maxSeg,
                multiRoleEnabled = multiEnabled,
                dualGender = routing.dualGender,
                groupStartSentenceIndex = groupStartSentenceIndex,
                splitFn = ::splitSegments,
            )
            var capturedStarts: IntArray? = null
            val dur = synthesizePieces(
                pieces = pieces,
                outFile = outFile,
                previewFile = previewFile,
                onPreviewReady = onPreviewReady,
                sentenceCount = groupSentences.size,
                onSentenceStarts = { capturedStarts = it },
                bookId = bookId,
            )
            capturedStarts?.let { onSentenceStarts?.invoke(it) }
            return dur
        } finally {
            activeSynthCount.decrementAndGet()
        }
    }

    private suspend fun synthesizePieces(
        pieces: List<DialogScriptParser.ScriptPiece>,
        outFile: File,
        previewFile: File? = null,
        onPreviewReady: ((file: File, durMs: Int) -> Unit)? = null,
        sentenceCount: Int = 0,
        onSentenceStarts: ((IntArray) -> Unit)? = null,
        bookId: String = "",
    ): Int {
        activeSynthCount.incrementAndGet()
        try {
            val tStart = SystemClock.elapsedRealtime()
        val model = modelId
        val voice = voiceId
        val isReadyFn: (String) -> Boolean = { TtsModelStorage.isModelReady(appContext, it) }
        val routing = resolveVoiceRouting(model, dialogVoiceId, dialogFemaleVoiceId, isReadyFn)
        val extraMaleModel = routing.extraMaleModel
        val extraFemaleModel = routing.extraFemaleModel
        val e = if (model == TtsModels.SYSTEM) system else sherpa

        if (pieces.isEmpty()) {
            val wavFallback = if (outFile.extension.equals("wav", true)) outFile
            else File(outFile.parentFile, "${outFile.nameWithoutExtension}.wav")
            WavUtils.writeSilence(wavFallback, sampleRate, 250)
            if (sentenceCount > 0) onSentenceStarts?.invoke(IntArray(sentenceCount))
            return 250
        }
        val pieceModels = pieces.map { piece ->
            resolvePieceModel(
                piece = piece,
                routing = routing,
                lookupCharacterVoice = { spk ->
                    if (bookId.isNotEmpty()) characterStore.lookupVoiceModel(bookId, spk) else null
                },
                isModelReady = isReadyFn,
            )
        }
        val hasMultiRole = routing.multiRoleEnabled || pieceModels.any { it != routing.narrationModel }
        val nNarr = pieces.count { it.role == DialogRole.NARRATION }
        val nMale = pieces.count { it.role == DialogRole.MALE }
        val nFem = pieces.count { it.role == DialogRole.FEMALE }
        val extraModels = LinkedHashSet<String>(3)
        if (extraMaleModel != null) extraModels.add(extraMaleModel)
        if (extraFemaleModel != null) extraModels.add(extraFemaleModel)
        for (pm in pieceModels) {
            if (pm != routing.narrationModel && pm != TtsModels.SYSTEM) extraModels.add(pm)
        }
        val extraList = extraModels.toList()
        val slot1Model = extraList.getOrNull(0)
        val slot2Model = extraList.getOrNull(1)
        // 当旁白走系统语音时，主离线槽 sherpa 闲置，可直接承接第 3 个离线音色包，零重载且不突破既有 3 引擎上限
        val slot3Model = if (model == TtsModels.SYSTEM) extraList.getOrNull(2) else null
        if (slot1Model != null && pieceModels.any { it == slot1Model }) {
            dialogSherpa.prepare(slot1Model)
        }
        if (slot2Model != null && pieceModels.any { it == slot2Model }) {
            femaleDialogSherpa.prepare(slot2Model)
        }
        if (slot3Model != null && pieceModels.any { it == slot3Model }) {
            sherpa.prepare(slot3Model)
        }
        val chunks = ArrayList<FloatArray>(pieces.size * 2)
        var samples = 0
        var previewPublished = false
        val rateHint = e.sampleRate.takeIf { it > 0 } ?: TtsModels.byId(model).sampleRate
        val sentStartSamples = if (sentenceCount > 0) IntArray(sentenceCount) { -1 } else null
        var lastRole: DialogRole? = null
        var lastModel: String? = null
        var lastSpeaker: String? = null
        HearBookLog.info(
            "合成",
            "开始 ${pieces.size} 段（旁白$nNarr/男$nMale/女$nFem），narr=$model male=${routing.maleModel} female=${routing.femaleModel}",
        )
        for ((idx, piece) in pieces.withIndex()) {
            val seg = piece.text
            val si = piece.sentenceIndex
            if (sentStartSamples != null && si in sentStartSamples.indices && sentStartSamples[si] < 0) {
                sentStartSamples[si] = samples
            }
            val segChunks = ArrayList<FloatArray>(2)
            try {
                val rNow = e.sampleRate.takeIf { it > 0 } ?: rateHint
                val desiredModel = pieceModels[idx]
                val targetEngine: LocalTts
                val targetRef: VoiceRef
                when {
                    desiredModel == routing.narrationModel -> {
                        targetEngine = e
                        targetRef = VoiceRef(model, voice)
                    }
                    desiredModel == slot1Model && dialogSherpa.state.value == EngineState.Ready -> {
                        targetEngine = dialogSherpa
                        targetRef = VoiceRef(desiredModel, 0)
                    }
                    desiredModel == slot2Model && femaleDialogSherpa.state.value == EngineState.Ready -> {
                        targetEngine = femaleDialogSherpa
                        targetRef = VoiceRef(desiredModel, 0)
                    }
                    desiredModel == slot3Model && sherpa.state.value == EngineState.Ready -> {
                        targetEngine = sherpa
                        targetRef = VoiceRef(desiredModel, 0)
                    }
                    desiredModel != TtsModels.SYSTEM && dialogSherpa.prepare(desiredModel) -> {
                        targetEngine = dialogSherpa
                        targetRef = VoiceRef(desiredModel, 0)
                    }
                    else -> {
                        targetEngine = e
                        targetRef = VoiceRef(model, voice)
                    }
                }
                val speakSeg = cleanSegmentForSpeak(seg, piece.role)
                targetEngine.speak(speakSeg, targetRef) { pcm ->
                    if (pcm.isNotEmpty()) segChunks.add(pcm)
                }.onFailure { err ->
                    if (err == TtsError.Cancelled) throw CancellationException("合成已取消")
                    HearBookLog.error("合成", "speak 失败：$err")
                    throw HearBookTtsException(err)
                }
                if (segChunks.isNotEmpty()) {
                    val segRate = targetEngine.sampleRate.takeIf { it > 0 }
                        ?: TtsModels.byId(targetRef.modelId).sampleRate
                    if (segRate > 0 && segRate != rNow) {
                        for (i in segChunks.indices) {
                            segChunks[i] = resamplePcm(segChunks[i], segRate, rNow)
                        }
                    }
                    if (hasMultiRole) normalizeChunkRms(segChunks)
                    // 角色/专属音色切换停顿分级：旁白引导语进对白 55ms（紧凑不卡壳），对白结束或换人 100ms（自然换气）
                    val switched = lastRole != null && (
                        lastRole != piece.role ||
                            (lastModel != null && lastModel != desiredModel) ||
                            (piece.role != DialogRole.NARRATION && !lastSpeaker.isNullOrBlank() && !piece.speaker.isNullOrBlank() && lastSpeaker != piece.speaker)
                        )
                    if (switched && samples > 0) {
                        val switchPauseMs = if (lastRole == DialogRole.NARRATION) 55 else 100
                        val padCount = (rNow * switchPauseMs / 1000).coerceAtLeast(1)
                        chunks.add(FloatArray(padCount))
                        samples += padCount
                    }
                    smoothFadeIn(segChunks.first(), rNow)
                    smoothFadeOut(segChunks.last(), rNow)
                    lastRole = piece.role
                    lastModel = desiredModel
                    lastSpeaker = piece.speaker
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
        } finally {
            activeSynthCount.decrementAndGet()
        }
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
        runCatching { onnxClassifier?.close() }
        onnxClassifier = null
        onnxActive = false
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
