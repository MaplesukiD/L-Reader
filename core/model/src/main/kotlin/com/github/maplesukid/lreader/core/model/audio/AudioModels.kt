package com.github.maplesukid.lreader.core.model.audio

import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.settings.Script

/**
 * Everything that changes generated audio content. This value object is the audio
 * cache key; it deliberately contains no file path and no TTS implementation type.
 */
data class AudioConfigurationKey(
    val modelId: String,
    val modelVersion: String,
    val sampleRate: Int,
    val voiceId: Int,
    val parserVersion: Int,
    val firstGroupSize: Int,
    val restGroupSize: Int,
    val skipBrackets: Boolean,
    val script: Script,
    val rulesVersion: String = "0",
) {
    init {
        require(modelId.isNotBlank())
        require(sampleRate > 0)
        require(firstGroupSize > 0)
        require(restGroupSize > 0)
    }
}

/** Opaque identity of one generated group artifact. */
/** Stable cache signature; keep field order aligned with AudioCache.bucketFor. */
fun AudioConfigurationKey.signature(): String = listOf(
    modelId,
    modelVersion,
    sampleRate.toString(),
    voiceId.toString(),
    "0",
    parserVersion.toString(),
    "${firstGroupSize}_$restGroupSize",
    if (skipBrackets) "1" else "0",
    script.wireValue,
    rulesVersion,
).joinToString("|")

data class AudioArtifactId(
    val bookId: BookId,
    val chapterIndex: Int,
    val groupIndex: Int,
    val configuration: AudioConfigurationKey,
) {
    init {
        require(chapterIndex >= 0)
        require(groupIndex >= 0)
    }
}
