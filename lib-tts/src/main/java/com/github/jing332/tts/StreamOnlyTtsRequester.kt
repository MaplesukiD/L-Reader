package com.github.jing332.tts

import com.github.jing332.tts.error.RequesterError
import com.github.jing332.tts.speech.EngineState
import com.github.jing332.tts.synthesizer.ITtsRequester
import com.github.jing332.tts.synthesizer.SystemParams
import com.github.jing332.tts.synthesizer.TtsConfiguration
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import kotlinx.coroutines.CancellationException

/**
 * 只走 getStream 的请求器：**永远不会调用引擎的 speak()（直接播放）**。
 *
 * 为什么需要它：
 * `SystemTtsService.onSynthesizeText()` 的语义是"给我一段音频数据"（系统会把它写进文件）。
 * 如果此时走 `DefaultTtsRequester` 的 syncPlay 分支，引擎会直接外放：
 *   1) 调用方（synthesizeToFile）拿到的是空音频，文件是空的
 *   2) 文本被念了出来，但没有任何人能停它
 *
 * 当本 App 被设为默认系统 TTS 时更致命 —— 我们自己的合成请求会绕回自己的 TTS 服务，
 * 表现为"没生成音频却在逐句朗读，而且停不掉"。
 */
class StreamOnlyTtsRequester(private val context: SynthesizerContext) : ITtsRequester {

    override suspend fun request(
        params: SystemParams,
        tts: TtsConfiguration,
    ): Result<ITtsRequester.Response, RequesterError> {
        val engine = CachedEngineManager.getEngine(context.androidContext, tts.source)
            ?: return Err(RequesterError.StateError("engine ${tts.source} not found"))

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
