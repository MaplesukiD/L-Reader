package com.github.maplesukid.lreader.core.session

import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.playback.ReaderState
import com.github.maplesukid.lreader.core.usecase.LoadChapterUseCase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Long-lived reader state. It owns the parsed chapter snapshot only; rendering,
 * paging and selection stay in feature:reader.
 */
class ReaderSession(
    private val loadChapter: LoadChapterUseCase,
) {
    private val _state = MutableStateFlow<ReaderState?>(null)
    val state: StateFlow<ReaderState?> = _state.asStateFlow()

    suspend fun open(bookId: BookId, chapterIndex: Int, charOffset: Int = 0): Boolean {
        val loaded = loadChapter(bookId, chapterIndex) ?: return false
        _state.value = ReaderState(
            chapter = chapterIndex,
            title = loaded.title,
            sentences = loaded.parsed.sentences,
            groups = loaded.parsed.groups,
            paragraphs = loaded.parsed.paragraphs,
            charOffset = charOffset,
        )
        return true
    }

    fun close() {
        _state.value = null
    }
}
