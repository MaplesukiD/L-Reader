package com.github.maplesukid.lreader.feature.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.progress.ReadingPosition
import com.github.maplesukid.lreader.core.session.ReaderSession
import com.github.maplesukid.lreader.core.usecase.ObserveChaptersUseCase
import com.github.maplesukid.lreader.core.usecase.RestoreProgressUseCase
import com.github.maplesukid.lreader.core.usecase.SaveReadingProgressUseCase
import com.github.maplesukid.lreader.core.usecase.SearchBookUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveBookmarksUseCase
import com.github.maplesukid.lreader.core.usecase.AddBookmarkUseCase
import com.github.maplesukid.lreader.core.usecase.DeleteBookmarkUseCase
import com.github.maplesukid.lreader.core.model.annotation.Bookmark
import com.github.maplesukid.lreader.core.model.annotation.Annotation
import com.github.maplesukid.lreader.core.model.annotation.TextRange
import com.github.maplesukid.lreader.core.usecase.ObserveAnnotationsUseCase
import com.github.maplesukid.lreader.core.usecase.AddAnnotationUseCase
import com.github.maplesukid.lreader.core.usecase.DeleteAnnotationUseCase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class ReaderViewModel(
    private val bookId: BookId,
    private val session: ReaderSession,
    private val saveReading: SaveReadingProgressUseCase,
    private val observeChapters: ObserveChaptersUseCase,
    private val restoreProgress: RestoreProgressUseCase,
    private val searchBook: SearchBookUseCase,
    private val observeBookmarksUseCase: ObserveBookmarksUseCase,
    private val addBookmarkUseCase: AddBookmarkUseCase,
    private val deleteBookmarkUseCase: DeleteBookmarkUseCase,
    private val observeAnnotationsUseCase: ObserveAnnotationsUseCase,
    private val addAnnotationUseCase: AddAnnotationUseCase,
    private val deleteAnnotationUseCase: DeleteAnnotationUseCase,
    private val onState: (com.github.maplesukid.lreader.core.model.playback.ReaderState?) -> Unit = {},
) : ViewModel() {

    private val _ui = MutableStateFlow(ReaderUiState())
    val ui: StateFlow<ReaderUiState> = _ui.asStateFlow()

    private var chapter = 0

    init {
        viewModelScope.launch {
            session.state.collect { state ->
                onState(state)
                if (state != null) {
                    runCatching {
                        saveReading(
                            ReadingPosition(bookId, state.chapter, state.charOffset),
                            sentenceIndex = 0,
                            chapterPercent = 0f,
                            nowEpochMillis = System.currentTimeMillis(),
                        )
                    }
                }
                _ui.update {
                    it.copy(
                        chapterTitle = state?.title.orEmpty(),
                        chapterIndex = state?.chapter ?: it.chapterIndex,
                        paragraphs = state?.let { s ->
                            s.paragraphs.map { range ->
                                range.mapNotNull { i -> s.sentences.getOrNull(i) }.joinToString("")
                            }.filter { p -> p.isNotBlank() }
                        }.orEmpty(),
                    )
                }
            }
        }
        viewModelScope.launch {
            val restored = runCatching { restoreProgress(bookId) }.getOrNull()
            open(restored?.reading?.chapterIndex ?: 0, restored?.reading?.charOffset ?: 0)
        }
    }

    fun open(index: Int, charOffset: Int = 0) {
        chapter = index
        _ui.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val ok = runCatching { session.open(bookId, index, charOffset) }
            _ui.update {
                it.copy(
                    loading = false,
                    error = if (ok.isSuccess) null else ok.exceptionOrNull()?.message ?: "无法打开章节",
                )
            }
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
        val chapter = _ui.value.chapterIndex
        viewModelScope.launch {
            runCatching {
                addBookmarkUseCase(bookId, Bookmark(chapterIndex = chapter, charOffset = 0, snippet = _ui.value.chapterTitle))
            }
            _ui.update { it.copy(bookmarks = runCatching { observeBookmarksUseCase(bookId) }.getOrDefault(it.bookmarks)) }
        }
    }

    fun addAnnotation(text: String, note: String) {
        val chapter = _ui.value.chapterIndex
        viewModelScope.launch {
            runCatching {
                addAnnotationUseCase(
                    bookId,
                    Annotation(
                        range = TextRange(chapter, 0, 0, 0, 0),
                        text = text,
                        note = note,
                    ),
                )
            }
            _ui.update { it.copy(annotations = runCatching { observeAnnotationsUseCase(bookId, chapter) }.getOrDefault(it.annotations)) }
        }
    }

    fun removeAnnotation(id: Long) {
        viewModelScope.launch {
            runCatching { deleteAnnotationUseCase(id) }
            _ui.update { it.copy(annotations = runCatching { observeAnnotationsUseCase(bookId, it.chapterIndex) }.getOrDefault(it.annotations)) }
        }
    }

    fun removeBookmark(id: Long) {
        viewModelScope.launch {
            runCatching { deleteBookmarkUseCase(id) }
            _ui.update { it.copy(bookmarks = runCatching { observeBookmarksUseCase(bookId) }.getOrDefault(it.bookmarks)) }
        }
    }

    fun previousChapter() {
        if (chapter > 0) open(chapter - 1)
    }

    fun nextChapter() {
        open(chapter + 1)
    }

    fun close() {
        session.close()
    }

    override fun onCleared() {
        session.close()
    }
}
