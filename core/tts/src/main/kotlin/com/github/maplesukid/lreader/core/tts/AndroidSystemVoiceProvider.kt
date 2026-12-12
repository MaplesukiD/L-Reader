package com.github.maplesukid.lreader.core.tts

import android.content.Context
import com.github.maplesukid.lreader.core.tts.api.SystemVoice
import com.github.maplesukid.lreader.core.tts.api.SystemVoiceProvider

/** Maps the Android engine's device-local voice list to the pure API model. */
class AndroidSystemVoiceProvider(
    context: Context,
) : SystemVoiceProvider {

    private val engine = SystemTtsEngine(context.applicationContext)

    override suspend fun voices(): List<SystemVoice> {
        engine.prepare("system")
        return engine.voices().map {
            SystemVoice(
                id = it.id,
                name = it.name,
                locale = it.locale,
                label = it.label,
            )
        }
    }
}
