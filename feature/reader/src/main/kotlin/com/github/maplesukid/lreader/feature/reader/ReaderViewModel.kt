package com.github.maplesukid.lreader.feature.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.maplesukid.lreader.core.model.annotation.Annotation
import com.github.maplesukid.lreader.core.model.annotation.Bookmark
import com.github.maplesukid.lreader.core.model.annotation.TextRange
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.book.BookSummary
import com.github.maplesukid.lreader.core.model.playback.ReaderState
import com.github.maplesukid.lreader.core.model.progress.ReadingPosition
import com.github.maplesukid.lreader.core.model.settings.ReaderAppearance
import com.github.maplesukid.lreader.core.session.ReaderSession
import com.github.maplesukid.lreader.core.usecase.AddAnnotationUseCase
import com.github.maplesukid.lreader.core.usecase.AddBookmarkUseCase
import com.github.maplesukid.lreader.core.usecase.DeleteAnnotationUseCase
import com.github.maplesukid.lreader.core.usecase.DeleteBookmarkUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveAnnotationsUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveBookmarksUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveChaptersUseCase
import com.github.maplesukid.lreader.core.usecase.OpenBookUseCase
import com.github.maplesukid.lreader.core.usecase.RestoreProgressUseCase
import com.github.maplesukid.lreader.core.usecase.SaveReadingProgressUseCase
import com.github.maplesukid.lreader.core.usecase.SearchBookUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ReaderUiState(
    val bookTitle: String = "",
    val chapterTitle: String = "",
    val paragraphs: List<String> = emptyList(),
    val chapters: List<com.github.maplesukid.lreader.core.model.chapter.ChapterSummary> = emptyList(),
    val searchResults: List<SearchBookUseCase.Hit> = emptyList(),
    val bookmarks: List<Bookmark> = emptyList(),
    val annotations: List<Annotation> = emptyList(),
    val chapterIndex: Int = 0,
    val appearance: ReaderAppearance = ReaderAppearance(),
    val playing: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
)

/**
 * 阅读页状态持有者：只做“会话状态 → 页面状态”的映射与用户动作分发。
 * 分页、排版、手势都在 Composable 内，业务动作全部走 usecase。
 */
class ReaderViewModel(
    private val bookId: BookId,
    private val session: ReaderSession,
    private val saveReading: SaveReadingProgressUseCase,
    private val observeChapters: ObserveChaptersUseCase,
    private val openBook: OpenBookUseCase,
    private val restoreProgress: RestoreProgressUseCase,
    private val searchBook: SearchBookUseCase,
    private val observeBookmarksUseCase: ObserveBookmarksUseCase,
    private val addBookmarkUseCase: AddBookmarkUseCase,
    private val deleteBookmarkUseCase: DeleteBookmarkUseCase,
    private val observeAnnotationsUseCase: ObserveAnnotationsUseCase,
    private val addAnnotationUseCase: AddAnnotationUseCase,
    private val deleteAnnotationUseCase: DeleteAnnotationUseCase,
    appearance: Flow<ReaderAppearance>,
    private val onChapterLoaded: (ReaderState, BookSummary?) -> Unit,
) : ViewModel() {

    private val _ui = MutableStateFlow(ReaderUiState())
    val ui: StateFlow<ReaderUiState> = _ui.asStateFlow()

    private var chapter = 0
    private var summary: BookSummary? = null
    private var lastSavedOffset = -1

    init {
        viewModelScope.launch {
            session.state.collect { state ->
                if (state == null) return@collect
                onChapterLoaded(state, summary)
                persistProgress(state)
                _ui.update {
                    it.copy(
                        chapterTitle = state.title,
                        chapterIndex = state.chapter,
                        paragraphs = paragraphsOf(state),
                        playing = it.playing,
                    )
                }
            }
        }
        viewModelScope.launch {
            appearance.collect { value -> _ui.update { it.copy(appearance = value) } }
        }
        viewModelScope.launch {
            runCatching { openBook(bookId) }.getOrNull()?.let { opened ->
                summary = opened.book.summary
                _ui.update { it.copy(bookTitle = opened.book.summary.title, chapters = opened.chapters) }
            }
        }
        viewModelScope.launch {
            val restored = runCatching { restoreProgress(bookId) }.getOrNull()
            open(restored?.reading?.chapterIndex ?: 0, restored?.reading?.charOffset ?: 0)
        }
    }

    fun open(index: Int, charOffset: Int = 0) {
        chapter = index
        lastSavedOffset = -1
        _ui.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val result = runCatching {
                withSummary()
                session.open(bookId, index, charOffset)
            }
            _ui.update {
                it.copy(
                    loading = false,
                    error = result.exceptionOrNull()?.message
                        ?: if (result.getOrDefault(false)) null else "无法打开章节",
                )
            }
            refreshSideData()
        }
    }

    private suspend fun withSummary() {
        if (summary != null) return
        summary = runCatching { openBook(bookId) }.getOrNull()?.book?.summary
    }

    /** 记录当前章内位置：偏移/句号/百分比一起写，避免百分比恒为 0。 */
    fun onPositionChanged(charOffset: Int) {
        val state = session.state.value ?: return
        if (charOffset == lastSavedOffset) return
        lastSavedOffset = charOffset
        session.updateOffset(charOffset)
        viewModelScope.launch { persistProgress(session.state.value ?: state) }
    }

    private suspend fun persistProgress(state: ReaderState) {
        runCatching {
            saveReading(
                ReadingPosition(bookId, state.chapter, state.charOffset),
                sentenceIndex = state.sentenceIndex,
                chapterPercent = state.chapterPercent,
                nowEpochMillis = System.currentTimeMillis(),
            )
        }
    }

    fun search(query: String) {
        if (query.isBlank()) {
            _ui.update { it.copy(searchResults = emptyList()) }
            return
        }
        viewModelScope.launch {
            val hits = runCatching { searchBook.hits(bookId, query) }.getOrDefault(emptyList())
            _ui.update { it.copy(searchResults = hits) }
        }
    }

    fun addBookmark() {
        val current = _ui.value
        viewModelScope.launch {
            runCatching {
                addBookmarkUseCase(
                    bookId,
                    Bookmark(
                        chapterIndex = current.chapterIndex,
                        charOffset = session.state.value?.charOffset ?: 0,
                        snippet = current.chapterTitle,
                    ),
                )
            }
            refreshSideData()
        }
    }

    fun removeBookmark(id: Long) {
        viewModelScope.launch {
            runCatching { deleteBookmarkUseCase(id) }
            refreshSideData()
        }
    }

    fun addAnnotation(note: String) {
        val current = _ui.value
        val offset = session.state.value?.charOffset ?: 0
        viewModelScope.launch {
            runCatching {
                addAnnotationUseCase(
                    bookId,
                    Annotation(
                        range = TextRange(current.chapterIndex, offset, offset, offset, offset),
                        text = current.chapterTitle,
                        note = note,
                    ),
                )
            }
            refreshSideData()
        }
    }

    fun removeAnnotation(id: Long) {
        viewModelScope.launch {
            runCatching { deleteAnnotationUseCase(id) }
            refreshSideData()
        }
    }

    fun previousChapter() {
        if (chapter > 0) open(chapter - 1)
    }

    fun nextChapter() {
        open(chapter + 1)
    }

    private fun refreshSideData() {
        viewModelScope.launch {
            val chapterIndex = _ui.value.chapterIndex
            val bookmarks = runCatching { observeBookmarksUseCase(bookId) }.getOrDefault(emptyList())
            val annotations = runCatching { observeAnnotationsUseCase(bookId, chapterIndex) }
                .getOrDefault(emptyList())
            _ui.update { it.copy(bookmarks = bookmarks, annotations = annotations) }
        }
    }

    private fun paragraphsOf(state: ReaderState): List<String> {
        val ranges = state.paragraphs.ifEmpty { listOf(state.sentences.indices) }
        return ranges.mapNotNull { range ->
            val text = range.mapNotNull { state.sentences.getOrNull(it) }.joinToString("")
            text.ifBlank { null }
        }
    }

    fun close() {
        session.close()
    }

    override fun onCleared() {
        session.close()
    }
}
