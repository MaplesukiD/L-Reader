package com.github.maplesukid.lreader.core.audio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Owns the set of chapters whose audio is complete for the current book/signature.
 * The scheduler no longer keeps ready-cache keys or publication state itself.
 */
class ReadyChapterStore(
    private val cache: () -> AudioCache?,
    private val bookId: () -> String,
    private val signature: () -> String,
) {
    private val _ready = MutableStateFlow<Set<Int>>(emptySet())
    val ready: StateFlow<Set<Int>> = _ready

    private var cacheKey: String = ""
    private var cacheSet: Set<Int> = emptySet()

    fun clear() {
        _ready.value = emptySet()
        cacheKey = ""
        cacheSet = emptySet()
    }

    fun resetStateOnly() {
        _ready.value = emptySet()
    }

    suspend fun refresh() {
        val r = cache() ?: return
        val sig = signature()
        val bid = bookId()
        if (sig.isEmpty() || bid.isEmpty()) {
            _ready.value = emptySet()
            return
        }
        val key = "$bid|$sig|${r.generation()}"
        if (key == cacheKey) {
            _ready.value = cacheSet
            return
        }
        val set = mutableSetOf<Int>()
        val dirs = runCatching { r.bookDir(bid).listFiles() }.getOrNull()
        dirs?.forEach { d ->
            if (!d.isDirectory || !d.name.startsWith("a")) return@forEach
            val idx = d.name.removePrefix("a").toIntOrNull() ?: return@forEach
            if (r.isChapterReady(bid, idx, sig)) set.add(idx)
        }
        cacheKey = key
        cacheSet = set
        _ready.value = set
    }

    fun contains(chapter: Int): Boolean = _ready.value.contains(chapter)

    fun markReady(chapter: Int) {
        _ready.update { it + chapter }
    }

    fun retainOnly(chapters: Set<Int>) {
        _ready.value = chapters
    }
}
