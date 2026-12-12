package com.github.maplesukid.lreader.core.usecase

import com.github.maplesukid.lreader.core.data.api.ReplaceRuleStore
import com.github.maplesukid.lreader.core.data.api.SettingsStore
import com.github.maplesukid.lreader.core.model.audio.AudioConfigurationKey
import com.github.maplesukid.lreader.core.model.audio.signature
import com.github.maplesukid.lreader.core.model.book.BookDetails
import com.github.maplesukid.lreader.core.model.settings.rulesVersion
import com.github.maplesukid.lreader.core.text.TocParser
import com.github.maplesukid.lreader.core.tts.api.TtsModels

class BuildAudioSignatureUseCase(
    private val settings: SettingsStore,
    private val replaceRules: ReplaceRuleStore,
) {
    suspend operator fun invoke(book: BookDetails): String {
        val tts = settings.tts.value
        val modelId = TtsModels.normalizeId(tts.modelId.ifBlank { TtsModels.SYSTEM })
        val model = TtsModels.byId(modelId)
        val summary = book.summary
        return AudioConfigurationKey(
            modelId = modelId,
            modelVersion = model.version,
            sampleRate = model.sampleRate,
            voiceId = tts.voiceId,
            parserVersion = TocParser.PARSER_VERSION,
            firstGroupSize = summary.firstGroupSize,
            restGroupSize = summary.groupSize,
            skipBrackets = settings.playback.value.skipBrackets,
            script = summary.script,
            rulesVersion = rulesVersion(replaceRules.all()),
        ).signature()
    }
}
