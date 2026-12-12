package com.github.maplesukid.lreader.core.tts

import android.content.Context
import com.github.maplesukid.lreader.core.tts.api.LocalTts
import com.github.maplesukid.lreader.core.tts.api.TtsEngineFactory

/** Binds the concrete Android engines behind the pure factory. */
class AndroidTtsEngineFactory(
    context: Context,
) : TtsEngineFactory {

    private val appContext = context.applicationContext
    private val system by lazy { SystemTtsEngine(appContext) }
    private val sherpa by lazy { SherpaTtsEngine(appContext) }

    override fun system(): LocalTts = system

    override fun sherpa(): LocalTts = sherpa
}
