package com.github.maplesukid.lreader.core.audio

import com.github.maplesukid.lreader.core.audio.api.AudioCoordinator
import com.github.maplesukid.lreader.core.audio.api.AudioGenerationCoordinator
import com.github.maplesukid.lreader.core.audio.api.AudioPriority
import com.github.maplesukid.lreader.core.audio.api.PlaybackControlHost
import com.github.maplesukid.lreader.core.model.playback.ChapterTask
import com.github.maplesukid.lreader.core.model.playback.PlayState
import kotlinx.coroutines.flow.StateFlow

/** Adapts the internal controller to the session/feature-facing port. */
class PlaybackCoordinator(
    private val controller: PlaybackController,
    private val host: PlaybackControlHost,
) : AudioCoordinator {

    override val play: StateFlow<PlayState> get() = controller.play
    override val tasks: StateFlow<Map<Int, ChapterTask>> get() = controller.tasks
    override val positionMs: StateFlow<Int> get() = controller.positionMs
    override val currentSentence: StateFlow<Int> get() = controller.curSentence

    override fun togglePlayPause() = controller.togglePlayPause(host)
    override fun playFromSentence(sentence: Int) = controller.playFromSentence(sentence, host)
    override fun nextChapter() = controller.nextChapter(host)
    override fun previousChapter() = controller.prevChapter(host)
    override fun seekToGroup(group: Int, offsetMs: Int) = controller.seekTo(group, offsetMs, host)
    override fun setSpeed(speed: Float) = controller.setSpeed(speed, host)
    override fun stopAll() = controller.stopAll(host)
}

/** Adapts the internal scheduler to the generation port. */
class GenerationCoordinator(
    private val scheduler: GenerationScheduler,
) : AudioGenerationCoordinator {

    override val ready: StateFlow<Set<Int>> get() = scheduler.ready

    override fun request(chapter: Int, priority: AudioPriority, startFromGroup: Int) {
        scheduler.request(chapter, priority.toInternal(), startFromGroup)
    }

    override fun requestBatch(chapters: List<Int>) = scheduler.batchChapters(chapters)
    override fun cancelBatch() = scheduler.cancelBatch()
    override fun invalidate() = scheduler.invalidate()
    override fun clearReadyState() = scheduler.clearReady()
}

private fun AudioPriority.toInternal(): AudioTaskManager.Prio = when (this) {
    AudioPriority.HIGH -> AudioTaskManager.Prio.HIGH
    AudioPriority.NORMAL -> AudioTaskManager.Prio.NORMAL
    AudioPriority.LOW -> AudioTaskManager.Prio.LOW
}
