package com.github.jing332.tts_server_android.hearbook

import android.content.Context
import android.provider.Settings
import com.github.jing332.database.constants.ReplaceExecution
import com.github.jing332.database.dbm
import com.github.jing332.database.entities.systts.AudioParams
import com.github.jing332.database.entities.systts.BgmConfiguration
import com.github.jing332.database.entities.systts.TtsConfigurationDTO
import com.github.jing332.database.entities.systts.source.EdgeTtsSource
import com.github.jing332.database.entities.systts.source.LocalTtsSource
import com.github.jing332.database.entities.systts.source.TextToSpeechSource
import com.github.jing332.tts.CachedEngineManager
import com.github.jing332.tts.MixSynthesizer
import com.github.jing332.tts.SynthesizerConfig
import com.github.jing332.tts.SynthesizerContext
import com.github.jing332.tts.error.RequesterError
import com.github.jing332.tts.error.TextProcessorError
import com.github.jing332.tts.speech.EngineState
import com.github.jing332.tts.synthesizer.ITextProcessor
import com.github.jing332.tts.synthesizer.ITtsRepository
import com.github.jing332.tts.synthesizer.ITtsRequester
import com.github.jing332.tts.synthesizer.SynthesisCallback
import com.github.jing332.tts.synthesizer.SystemParams
import com.github.jing332.tts.synthesizer.TextSegment
import com.github.jing332.tts.synthesizer.TtsConfiguration
import com.github.jing332.tts_server_android.service.systts.help.TextReplacer
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.onFailure
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * 听书专用合成器：不碰 MixSynthesizer.global，避免
 *   1) 全局引擎随机挑选（global 的 TextProcessor 是 configs.random()）
 *   2) 与系统 TTS 抢同一把 Mutex
 *   3) synthesize() 里顺带播 BGM / 把事件打到系统 TTS 通知
 *
 * 做法：自己 new 一个 MixSynthesizer，并替换它的三个可变量
 *   repo          -> 只吐出选中的那一个配置（顺带把采样率锁定成引擎原生）
 *   textProcessor -> 整组不拆句，一组 = 一次引擎请求
 *   ttsRequester  -> 强制走 getStream，绕开"直接播放"模式拿不到音频的坑
 */
class HearBookTts(context: Context) {

    companion object {
        private val logger = KotlinLogging.logger("HearBookTts")
        private const val REQUEST_TIMEOUT_MS = 15000L
        private const val MAX_RETRY = 2

        /** 朗读时跳过括号注释（进签名，切换后旧音频作废）。UI 直接写这里 */
        @Volatile
        var skipBrackets: Boolean = false

        /**
         * 对白音色（多角色朗读）。空 = 关闭，全书一个声音。
         * 只对 Edge 引擎生效：同一段文字用不同 voice 再合成一次。
         */
        @Volatile
        var dialogVoice: String = ""

        /** 当前活跃实例（由 HearBookSession 创建），invalidate 要重置它 */
        @Volatile
        private var activeInstance: HearBookTts? = null

        /** 音色 / 朗读选项变了：重置活跃实例，下次合成时重建引擎并重算签名 */
        fun invalidate() {
            activeInstance?.let { it.ttsId = -1L; it.voiceKey = "" }
        }
    }

    private val appContext = context.applicationContext
    private var synth: MixSynthesizer? = null

    init {
        activeInstance = this
    }

    var ttsId: Long = 0L
        private set
    var voiceKey: String = ""

    /** 基础音色源，供对白换声时复制 */
    @Volatile
    private var baseSource: TextToSpeechSource? = null
    var sampleRateHint: Int = 16000
        private set

    val isReady: Boolean
        get() = synth != null

    /** 确保用 ttsId 对应的引擎；换引擎会重建 */
    suspend fun ensure(id: Long) {
        if (synth != null && ttsId == id) return
        closeInternal()

        val cfg = loadConfig(id)
            ?: throw IllegalStateException("没找到这个TTS配置(id=$id)，请先到【系统TTS】里添加并启用一个引擎")

        // 防自我循环：本地引擎最终会落到 TextToSpeech.synthesizeToFile()，
        // 如果它绑定的是本 App 自己（默认系统TTS就是本 App），请求会绕回
        // SystemTtsService -> 全局合成器 -> 直接播放 -> tts.speak() 外放，
        // 我们这条流永远拿不到音频。必须先拦下来。
        val src = cfg.source
        if (src is LocalTtsSource) {
            val enginePkg = if (src.engine.isNotBlank()) src.engine else defaultTtsEngine()
            com.github.jing332.tts.TtsTrace.log(
                "ENGINE cfg=$id 配置引擎='${src.engine}' 默认引擎='${defaultTtsEngine()}' 实际='$enginePkg'"
            )
            if (enginePkg.isNotEmpty() &&
                (enginePkg == appContext.packageName || enginePkg.startsWith(appContext.packageName + "."))
            ) {
                HearBookLog.error(
                    "引擎",
                    "听书引擎指向本 App 自己的系统TTS（$enginePkg），会自己念自己，已拦截"
                )
                throw IllegalStateException(
                    "这个引擎是本 App 自己的系统TTS，\n合成会绕回自己、声音停不掉。\n请换一个手机自带引擎，或选 Edge 插件。"
                )
            }
            if (enginePkg.isBlank()) {
                HearBookLog.warn("引擎", "本地引擎没写包名，会走系统默认引擎，可能绕回本 App")
            }

            // 引擎自检：初始化失败（典型是 com.vivo.agent，绑定不上）就别往下走了。
            // 否则每组音频要等 3 次超时（一次 15 秒），而且坏引擎可能会直接把文字外放。
            val engineObj = CachedEngineManager.getEngine(appContext, src)
            if (engineObj != null) {
                if (engineObj.state != EngineState.Initialized) engineObj.onInit()
                if (engineObj.state != EngineState.Initialized) {
                    HearBookLog.error("引擎", "「$enginePkg」初始化失败，换一个能出声的引擎")
                    throw IllegalStateException(
                        "TTS 引擎「$enginePkg」初始化失败。\n" +
                                "去【系统TTS】页面，把这条配置的『引擎』换成一个能试听出声的引擎。"
                    )
                }
            }
        }

        sampleRateHint = if (cfg.audioFormat.sampleRate > 0) cfg.audioFormat.sampleRate else 16000

        // 注意：这里只能用**跨进程稳定**的字段拼 key。
        // 之前用 cfg.source.toString()，只要配置里任何字段的默认值/顺序有一点差异，
        // key 就会变 → 音频签名变 → 已有音频被判为过期。现在只取真正的身份字段。
        val keyPart = buildString {
            append("id=").append(id)
            append("|src=").append(src.getKey())
            append("|loc=").append(src.locale)
            append("|voice=").append(src.voice)
            append("|sr=").append(cfg.audioFormat.sampleRate)
            append("|sp=").append(cfg.audioParams.speed)
            append("|pt=").append(cfg.audioParams.pitch)
            append("|sb=").append(if (skipBrackets) 1 else 0)
            append("|dv=").append(dialogVoice)
        }
        voiceKey = HearBookRepository.md5(keyPart).take(10)
        com.github.jing332.tts.TtsTrace.log(
            "VOICE-KEY cfg=$id key=$voiceKey 组成=$keyPart"
        )

        val s = MixSynthesizer(
            SynthesizerContext(
                androidContext = appContext,
                logger = logger,
                cfg = SynthesizerConfig(
                    requestTimeout = { REQUEST_TIMEOUT_MS },
                    maxRetryTimes = { MAX_RETRY },
                    toggleTry = { 1 },
                    streamPlayEnabled = { true },
                    silenceSkipEnabled = { false },
                    bgmEnabled = { false },
                    audioParams = { AudioParams(1f, 1f, 1f) },
                )
            )
        )
        s.repo = SingleTtsRepo(id, cfg)
        s.textProcessor = GroupTextProcessor()
        baseSource = src
        s.ttsRequester = StreamRequester(appContext) { text ->
            val base = baseSource
            val dv = dialogVoice
            if (base is EdgeTtsSource && dv.isNotBlank() && TxtParser.isDialog(text)) {
                base.copy(voice = dv)
            } else null
        }
        s.init()

        synth = s
        ttsId = id
        logger.debug { "hearbook synth ready: ttsId=$id voiceKey=$voiceKey rate=$sampleRateHint" }
    }

    /**
     * 合成一段文本到 wav，返回时长(ms)。
     * 引擎返回空音频（全被替换规则清掉 / 判静音）时写一段静音占位。
     */
    suspend fun synthesizeTo(text: String, outFile: File): Int {
        val s = synth ?: throw IllegalStateException("合成引擎未初始化")
        // 选项：朗读时跳过括号里的注释内容
        val speakText = if (skipBrackets) {
            TxtParser.stripBrackets(text).ifEmpty { text }
        } else text
        com.github.jing332.tts.TtsTrace.log(
            "HearBookTts.synthesizeTo len=${speakText.length} head=${speakText.take(30)}"
        )

        val pcm = ByteArrayOutputStream()
        var rate = 0

        val result = s.synthesize(
            params = SystemParams(text = speakText, speed = 1f, volume = 1f, pitch = 1f),
            forceConfigId = ttsId,
            callback = object : SynthesisCallback {
                override fun onSynthesizeStart(sampleRate: Int) {
                    rate = sampleRate
                }

                override fun onSynthesizeAvailable(audio: ByteArray) {
                    pcm.write(audio)
                }
            }
        )
        result.onFailure { throw IllegalStateException("合成失败：$it") }

        val bytes = pcm.toByteArray()
        val sr = if (rate > 0) rate else sampleRateHint
        if (bytes.size < 400) {
            // 空音频：写 250ms 静音，别让组序号断档，也别让 ExoPlayer 播空包
            WavUtils.writeSilence(outFile, sr, 250)
            return 250
        }
        WavUtils.writeWav(outFile, bytes, sr)
        return (bytes.size.toLong() * 1000L / (sr.toLong() * 2L)).toInt()
    }

    suspend fun close() {
        closeInternal()
    }

    private suspend fun closeInternal() {
        val s = synth ?: return
        synth = null
        ttsId = 0L
        voiceKey = ""
        runCatching { s.destroy() }
    }

    /** 系统当前默认的 TTS 引擎包名 */
    private fun defaultTtsEngine(): String = runCatching {
        Settings.Secure.getString(appContext.contentResolver, "tts_default_synth") ?: ""
    }.getOrDefault("")

    private fun loadConfig(id: Long): TtsConfiguration? = runCatching {
        val e = dbm.systemTtsV2.get(id)
        val dto = e.config as? TtsConfigurationDTO ?: return@runCatching null
        val groupParams = dbm.systemTtsV2.getGroup(e.groupId)
            ?.audioParams
            ?.copyIfFollow(AudioParams(1f, 1f, 1f))
            ?: AudioParams(1f, 1f, 1f)
        TtsConfiguration(
            speechInfo = dto.speechRule,
            audioParams = dto.audioParams.copyIfFollow(groupParams),
            audioFormat = dto.audioFormat,
            source = dto.source,
            tag = e,
        )
    }.getOrNull()
}

// ---------------- 只认一个配置的仓库 ----------------

private class SingleTtsRepo(
    private val id: Long,
    private val cfg: TtsConfiguration,
) : ITtsRepository {
    override fun init() {}
    override fun destroy() {}
    override fun getTts(id: Long): TtsConfiguration? = if (id == this.id) cfg else null
    override fun getAllTts(): Map<Long, TtsConfiguration> = mapOf(id to cfg)
    override fun getAllBgm(): List<BgmConfiguration> = emptyList()
}

// ---------------- 整组不拆句的文本处理 ----------------

private class GroupTextProcessor : ITextProcessor {
    private val replacer = TextReplacer()
    private var config: TtsConfiguration? = null

    override fun init(
        context: Context,
        configs: Map<Long, TtsConfiguration>,
    ): Result<Unit, TextProcessorError> {
        config = configs.values.firstOrNull()
        runCatching { replacer.load() }
        return Ok(Unit)
    }

    override fun process(
        text: String,
        forceConfig: TtsConfiguration?,
    ): Result<List<TextSegment>, TextProcessorError> {
        val c = forceConfig ?: config ?: return Err(TextProcessorError.Initialization)
        val replaced = runCatching {
            val before = replacer.replace(text, ReplaceExecution.BEFORE)
            replacer.replace(before, ReplaceExecution.AFTER)
        }.getOrDefault(text)
        if (replaced.isBlank()) return Ok(emptyList())
        return Ok(listOf(TextSegment(text = replaced, tts = c)))
    }
}

// ---------------- 强制走 getStream 的请求器 ----------------

private class StreamRequester(
    private val context: Context,
    /** 多角色朗读：返回替换后的音色源，null = 用配置里的原音色 */
    private val voiceOf: (String) -> TextToSpeechSource? = { null },
) : ITtsRequester {
    override suspend fun request(
        params: SystemParams,
        tts: TtsConfiguration,
    ): Result<ITtsRequester.Response, RequesterError> {
        val src = runCatching { voiceOf(params.text) }.getOrNull() ?: tts.source
        val engine = CachedEngineManager.getEngine(context, src)
            ?: return Err(RequesterError.StateError("引擎不可用：$src"))
        if (engine.state != EngineState.Initialized) {
            try {
                engine.onInit()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return Err(RequesterError.RequestError(e))
            }
        }
        return try {
            Ok(ITtsRequester.Response(stream = engine.getStream(params, tts.source)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Err(RequesterError.RequestError(e))
        }
    }

    override fun destroy() {}
}
