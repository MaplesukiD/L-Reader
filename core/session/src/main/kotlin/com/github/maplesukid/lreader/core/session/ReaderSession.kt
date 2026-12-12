package com.github.maplesukid.lreader.core.session

import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.playback.ReaderState
import com.github.maplesukid.lreader.core.usecase.LoadChapterUseCase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 阅读会话：持有当前章解析后的快照。
 * 渲染、分页、选区都留在 feature:reader，本类不依赖任何 UI 类型。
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
            sourceLength = loaded.parsed.source.length,
            sentenceStarts = loaded.parsed.sentenceStarts.toList(),
        )
        return true
    }

    /** 只更新章内位置，不重新加载正文（连续翻页/进度回写用）。 */
    fun updateOffset(charOffset: Int) {
        val current = _state.value ?: return
        _state.value = current.copy(
            charOffset = charOffset.coerceIn(0, current.sourceLength),
        )
    }

    fun close() {
        _state.value = null
    }
}
