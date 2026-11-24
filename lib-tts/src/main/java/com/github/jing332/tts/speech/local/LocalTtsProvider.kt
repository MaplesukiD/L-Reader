package com.github.jing332.tts.speech.local

import android.content.Context
import com.github.jing332.database.entities.systts.AudioParams
import com.github.jing332.database.entities.systts.source.LocalTtsSource
import com.github.jing332.tts.exception.EngineException
import com.github.jing332.tts.speech.EngineState
import com.github.jing332.tts.speech.TextToSpeechProvider
import com.github.jing332.tts.synthesizer.SystemParams
import com.github.michaelbull.result.onFailure
import io.github.oshai.kotlinlogging.KotlinLogging
import java.io.InputStream

class LocalTtsProvider(
    private val context: Context,
    private val engine: String,
) : TextToSpeechProvider<LocalTtsSource>() {
    companion object {
        const val TAG = "LocalTtsService"
        private val logger = KotlinLogging.logger(TAG)
    }

    private var mTts: AndroidTtsEngine? = null

    private val tts: AndroidTtsEngine
        get() = mTts ?: throw EngineException("Android TTS engine is not initialized")


    private fun init(source: LocalTtsSource, params: SystemParams): AudioParams {
        val speed = if (source.speed == LocalTtsSource.SPEED_FOLLOW) params.speed else source.speed
        val pitch = if (source.pitch == LocalTtsSource.PITCH_FOLLOW) params.pitch else source.pitch
        val volume =
            if (source.volume == LocalTtsSource.VOLUME_FOLLOW) params.volume else source.volume

        return AudioParams(speed = speed, pitch = pitch, volume = volume)
    }


    override suspend fun getStream(params: SystemParams, source: LocalTtsSource): InputStream {
        return tts.getStream(
            params.text,
            locale = source.locale,
            voice = source.voice,
            extraParams = source.extraParams ?: emptyList(),
            init(source, params)
        ).onFailure {
            onDestroy()
            onInit()
            throw EngineException(it.toString())
        }.value
    }

    override suspend fun syncPlay(params: SystemParams, source: LocalTtsSource) {
        com.github.jing332.tts.TtsTrace.log(
            "LocalTtsProvider.syncPlay head=${params.text.take(30)}",
            Throwable("syncPlay-caller")
        )
        tts.play(
            params.text,
            locale = source.locale,
            voice = source.voice,
            extraParams = source.extraParams ?: emptyList(),
            params = init(source, params)
        ).onFailure {
            onDestroy()
            onInit()
        }
    }

    override var state: EngineState = EngineState.Uninitialized()

    override fun isSyncPlay(source: LocalTtsSource): Boolean {
        return source.isDirectPlayMode
    }


    override suspend fun onInit() {
        val ttsEngine = AndroidTtsEngine(context)
        val ok = ttsEngine.init(engine)
        mTts = ttsEngine
        // 初始化失败必须如实记录：把状态设成 Initialized 会让上层在坏引擎上反复
        // synthesizeToFile —— 每次都要等超时（几十秒），而且某些机型会直接外放文字
        state = if (ok) EngineState.Initialized
        else EngineState.Uninitialized(
            EngineException("TTS 引擎「$engine」初始化失败（TextToSpeech status=ERROR）")
        )
        com.github.jing332.tts.TtsTrace.log("TTS-READY engine='$engine' ok=$ok state=${state::class.simpleName}")
    }

    override fun onStop() {
        // 原实现是空的：导致"停止"按钮只能停播放器，停不掉引擎里正在念的东西
        runCatching { mTts?.stop() }
    }

    override fun onDestroy() {
        mTts?.release()
        mTts = null
        // 销毁后必须回到未初始化，否则下次请求会拿到空引擎直接失败
        state = EngineState.Uninitialized()
    }
}