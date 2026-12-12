package com.github.maplesukid.lreader.core.audio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Throttled pool eviction. File deletion is deliberately separated from the
 * generation loop so the scheduler only decides *when* eviction may run.
 */
class AudioCacheEvictor(
    private val scope: CoroutineScope,
    private val cache: () -> AudioCache?,
    private val bookId: () -> String,
) {
    private var lastRunAt = 0L
    private val throttleMs = 30_000L

    fun schedule(
        protectChapter: Int,
        throughChapter: Int,
        maxChapters: Int,
        onEvicted: suspend () -> Unit,
    ) {
        val r = cache() ?: return
        val bid = bookId()
        if (bid.isEmpty() || maxChapters <= 0) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastRunAt < throttleMs) return
        lastRunAt = now
        scope.launch {
            runCatching {
                r.enforcePool(
                    bookId = bid,
                    protectCurrent = protectChapter,
                    protectUntil = throughChapter,
                    maxChapters = maxChapters,
                )
            }
            onEvicted()
        }
    }
}
