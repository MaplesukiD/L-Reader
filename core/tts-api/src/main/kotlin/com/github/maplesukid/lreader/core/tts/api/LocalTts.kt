package com.github.maplesukid.lreader.core.tts.api

import com.github.michaelbull.result.Result
import kotlinx.coroutines.flow.StateFlow

/**
 * 本地 TTS 抽象（三期：多模型 + 多音色）。
 *
 * 契约：
 * - [prepare] 按模型加载，幂等；同一时间只驻留一个模型，切换会释放旧的。
 * - 所有 JNI 调用在实现内部串行到单线程，调用方可以并发调用 [speak]（会排队）。
 * - [speak] 的 [onPcm] 只在该协程内回调，不跨线程。
 */

enum class EngineState {
    Idle,
    Loading,
    Ready,
    Error,
}

data class TtsVoice(
    val id: Int,
    val name: String,
)

data class TtsModelInfo(
    val id: String,
    val name: String,
    val sampleRate: Int,
    /** 进缓存签名：换模型版本后旧音频自动作废 */
    val version: String,
    val voices: List<TtsVoice>,
    /** 估算占用大小（MB，0 = 系统内置免下载） */
    val sizeMb: Int = 0,
    /** 一句话说明（设置与下载管理展示用） */
    val summary: String = "",
)

data class VoiceRef(
    val modelId: String,
    val voiceId: Int,
)

sealed interface TtsError {
    data object ModelMissing : TtsError
    data object NotReady : TtsError
    data class Load(val cause: Throwable? = null) : TtsError
    data class Generate(val cause: Throwable? = null) : TtsError
    data object Cancelled : TtsError
}

interface LocalTts {
    val state: StateFlow<EngineState>

    /** 引擎当前实际采样率（Hz）；未加载时为 0。WAV 头与时长必须用它，不能信模型目录里的常量 */
    val sampleRate: Int

    /** 加载指定模型；幂等。返回 false = 加载失败（见 [state]）。 */
    suspend fun prepare(modelId: String): Boolean

    /**
     * 合成一段文本（调用方保证 ≤80 字、句边界完整）。
     * @param onPcm 单声道 float PCM，采样率由模型决定。
     */
    suspend fun speak(
        text: String,
        voice: VoiceRef,
        onPcm: (FloatArray) -> Unit,
    ): Result<Unit, TtsError>

    /** 请求停止当前合成：在下一个音频块边界生效。 */
    fun cancel()

    suspend fun release()
}
