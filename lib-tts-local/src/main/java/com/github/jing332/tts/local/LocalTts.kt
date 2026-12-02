package com.github.jing332.tts.local

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Result
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 本地 TTS 抽象（一期只定契约，不接 sherpa）。
 *
 * 契约要点：
 * - 接口**无 prepare**：模型加载由实现内部按 [VoiceRef.modelId] 懒加载并缓存。
 * - 所有 JNI 调用必须在实现内部串行到单线程，调用方可以并发调用 [speak]。
 * - [speak] 的 [onPcm] 只在本协程内回调，不得跨线程。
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

    /**
     * 合成一段文本（调用方保证 ≤80 字、句边界完整）。
     * @param onPcm 单声道 float PCM，采样率由模型决定（Melo = 24000）。
     */
    suspend fun speak(
        text: String,
        voice: VoiceRef,
        onPcm: (FloatArray) -> Unit,
    ): Result<Unit, TtsError>

    fun cancel()

    fun release()
}

/**
 * 一期占位实现：引擎尚未接入，任何合成请求都返回 [TtsError.NotReady]。
 * `HearBookSession` 必须据此降级为「未配引擎」而不是抛异常。
 */
class NotReadyTts : LocalTts {
    private val _state = MutableStateFlow(EngineState.Error)
    override val state: StateFlow<EngineState> = _state.asStateFlow()

    override suspend fun speak(
        text: String,
        voice: VoiceRef,
        onPcm: (FloatArray) -> Unit,
    ): Result<Unit, TtsError> = Err(TtsError.NotReady)

    override fun cancel() = Unit

    override fun release() = Unit
}
