package com.github.maplesukid.lreader.core.audio.api

/**
 * Playback-control host state. core:session implements it; PlaybackController
 * receives player/progress/scope separately, so the host never imports
 * ExoPlayer or the audio implementation.
 */
interface PlaybackControlHost {
    val listening: Boolean
    val engineReady: Boolean
    val signature: String
    val bookId: String
    val currentChapter: Int
    val bookChapterCount: Int
    val currentRanges: List<IntRange>
    val currentDurations: List<Int>
    val currentCharOffsets: List<IntArray>

    fun onSpeedChanged(speed: Float)
    fun openChapterAt(chapter: Int, autoPlayGroup: Int?)
    fun reopenChapterAt(chapter: Int, autoPlayGroup: Int, offsetMs: Int)
    fun jumpStartInCurrentChapter(group: Int)
    fun hasGroupOnDisk(chapter: Int, group: Int): Boolean
    fun scanGroupStarts(chapter: Int, group: Int): IntArray? = null
    fun requestChapter(chapter: Int, priority: AudioPriority, startFromGroup: Int)
    fun invalidateWorkers()
    fun ensureService()
    fun stopService()
    fun reportStatus(text: String)
    fun setSpeedValue(speed: Float)
    fun disarmSleep()
    fun isModelMissing(): Boolean
}
