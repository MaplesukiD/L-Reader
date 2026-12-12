package com.github.maplesukid.lreader.feature.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.progress.ReadingPosition
import com.github.maplesukid.lreader.core.session.ReaderSession
import com.github.maplesukid.lreader.core.usecase.RestoreProgressUseCase
import com.github.maplesukid.lreader.core.usecase.SaveReadingProgressUseCase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class ReaderViewModel(
    private val bookId: BookId,
    private val session: ReaderSession,
    private val saveReading: SaveReadingProgressUseCase,
    private val restoreProgress: RestoreProgressUseCase,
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
                            ReadingPosition(bookId, state.chapter, 0),
                            sentenceIndex = 0,
                            chapterPercent = 0f,
                            nowEpochMillis = System.currentTimeMillis(),
                        )
                    }
                }
                _ui.update {
                    it.copy(
                        chapterTitle = state?.title.orEmpty(),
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
            open(restored?.reading?.chapterIndex ?: 0)
        }
    }

    fun open(index: Int) {
        chapter = index
        _ui.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val ok = runCatching { session.open(bookId, index) }
            _ui.update {
                it.copy(
                    loading = false,
                    error = if (ok.isSuccess) null else ok.exceptionOrNull()?.message ?: "无法打开章节",
                )
            }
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
