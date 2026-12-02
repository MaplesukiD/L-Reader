package com.github.jing332.tts.local

import kotlinx.coroutines.flow.StateFlow

/**
 * 本地 TTS 抽象（二期：sherpa-onnx + MeloTTS）。
 *
 * 契约：
 * - 单模型，[prepare] 幂等；模型加载由实现内部完成，调用方不需要关心路径。
 * - 所有 JNI 调用在实现内部串行到单线程，调用方可以并发调用 [speak]（会排队）。
 * - [speak] 的 [onPcm] 只在该协程内回调，不跨线程。
 */

enum class EngineState {
    Idle,
    Loading,
    Ready,
    Error,
}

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

    /** 加载模型；幂等。返回 false = 加载失败（见 [state]）。 */
    suspend fun prepare(): Boolean

    /**
     * 合成一段文本（调用方保证 ≤80 字、句边界完整）。
     * @param onPcm 单声道 float PCM，采样率由模型决定（Melo = 24000）。
     */
    suspend fun speak(
        text: String,
        voice: VoiceRef,
        onPcm: (FloatArray) -> Unit,
    ): com.github.michaelbull.result.Result<Unit, TtsError>

    /** 请求停止当前合成：在下一个音频块边界生效。 */
    fun cancel()

    fun release()
}
