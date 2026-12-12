package com.github.maplesukid.lreader.core.audio

/**
 * Pure prefetch policy: which chapters should be queued next.
 * Keeping this pure makes the scheduler's look-ahead testable without TTS/player.
 */
class AudioPrefetchPolicy {
    fun nextChapters(
        currentChapter: Int,
        chapterCount: Int,
        ahead: Int,
        alreadyReady: Set<Int>,
    ): List<Int> {
        if (chapterCount <= 0 || currentChapter < 0 || ahead <= 0) return emptyList()
        val end = minOf(currentChapter + ahead, chapterCount - 1)
        if (end <= currentChapter) return emptyList()
        return (currentChapter + 1..end).filterNot { alreadyReady.contains(it) }
    }
}
