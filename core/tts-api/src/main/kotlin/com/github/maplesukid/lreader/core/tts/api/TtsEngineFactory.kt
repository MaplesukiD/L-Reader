package com.github.maplesukid.lreader.core.tts.api

/**
 * Creates TTS engines without exposing Sherpa/Android classes to core:audio.
 * The app graph binds the real implementation.
 */
interface TtsEngineFactory {
    fun system(): LocalTts
    fun sherpa(): LocalTts
}
