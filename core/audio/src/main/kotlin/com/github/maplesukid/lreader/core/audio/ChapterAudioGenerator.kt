package com.github.maplesukid.lreader.core.audio

import java.io.File

/**
 * Synthesizes one sentence-group audio file. Encoding, TTS readiness and
 * sentence-start sampling live here; the scheduler only owns queueing and
 * publishing.
 */
class ChapterAudioGenerator(
    private val tts: () -> HearBookTts?,
) {
    suspend fun synthesizeGroup(
        groupSentences: List<String>,
        outFile: File,
        previewFile: File? = null,
        onPreviewReady: ((File, Int) -> Unit)? = null,
        onSentenceStarts: ((IntArray) -> Unit)? = null,
    ): Int {
        val engine = tts() ?: return 0
        if (!engine.isReady && !engine.ensure()) return 0
        return engine.synthesizeGroup(
            groupSentences = groupSentences,
            outFile = outFile,
            previewFile = previewFile,
            onPreviewReady = onPreviewReady,
            onSentenceStarts = onSentenceStarts,
        )
    }
}
