package com.github.maplesukid.lreader.core.audio.api

import kotlinx.coroutines.flow.StateFlow

/** Playback state exposed to UI/session; no ExoPlayer types. */
data class PlaybackState(
    val playing: Boolean = false,
    val chapter: Int = 0,
    val group: Int = 0,
    val positionMs: Int = 0,
    val durationMs: Int = 0,
    val speed: Float = 1f,
)

/** Port implemented by core:audio; consumers never touch ExoPlayer. */
interface AudioPlayback {
    val state: StateFlow<PlaybackState>

    fun play()
    fun pause()
    fun seekToGroup(group: Int)
    fun setSpeed(speed: Float)
    fun setVolume(volume: Float)
    fun release()
}

/**
 * Host contract used by audio generation/playback scheduling. The session (or app
 * graph) implements it; core:audio never imports the session implementation.
 */
interface AudioHost {
    val bookId: String
    val chapter: Int
    val signature: String
    val chapterCount: Int
    val engineReady: Boolean
    val listening: Boolean

    fun reportStatus(text: String)
    fun ensurePlaybackService()
    fun onChapterFinished(chapter: Int)
}

/**
 * Read-only state needed by generation scheduling. Kept in audio-api so
 * core:session can implement it without depending on core:audio.
 */
interface AudioGenerationHost : AudioHost {
    val groupSize: Int
    val firstGroupSize: Int
    val currentSentences: List<String>
    val currentRanges: List<IntRange>
    val prefetchAhead: Int
    val poolChapters: Int

    suspend fun replaceRules(): List<com.github.maplesukid.lreader.core.model.settings.ReplaceRule>
}

/** One group that needs synthesis. */
data class AudioGroupRequest(
    val bookId: String,
    val chapter: Int,
    val group: Int,
    val sentences: List<String>,
    val signature: String,
)

interface AudioGenerator {
    /** Generate one group; returns the artifact file path or null on failure. */
    suspend fun generate(request: AudioGroupRequest): String?
}
