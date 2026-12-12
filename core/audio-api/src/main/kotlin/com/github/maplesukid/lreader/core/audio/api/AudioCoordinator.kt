package com.github.maplesukid.lreader.core.audio.api

import com.github.maplesukid.lreader.core.model.playback.ChapterTask
import com.github.maplesukid.lreader.core.model.playback.PlayState
import kotlinx.coroutines.flow.StateFlow

enum class AudioPriority { HIGH, NORMAL, LOW }

/**
 * High-level playback port consumed by core:session and features.
 * The app composition root implements it with PlaybackController so session never
 * imports the audio implementation.
 */
interface AudioCoordinator {
    val play: StateFlow<PlayState>
    val tasks: StateFlow<Map<Int, ChapterTask>>
    val positionMs: StateFlow<Int>
    val currentSentence: StateFlow<Int>

    fun togglePlayPause()
    fun playFromSentence(sentence: Int)
    fun nextChapter()
    fun previousChapter()
    fun seekToGroup(group: Int, offsetMs: Int = 0)
    fun setSpeed(speed: Float)
    fun stopAll()
}

/** Generation-side port; the app binds it to core:audio's scheduler. */
interface AudioGenerationCoordinator {
    val ready: StateFlow<Set<Int>>

    fun request(chapter: Int, priority: AudioPriority, startFromGroup: Int = 0)
    fun requestBatch(chapters: List<Int>)
    fun cancelBatch()
    fun invalidate()
    fun clearReadyState()
}
