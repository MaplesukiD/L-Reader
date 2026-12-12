package com.github.maplesukid.lreader.feature.listen

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.maplesukid.lreader.core.usecase.ObserveChaptersUseCase
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.session.PlaybackSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ListenViewModel(
    private val bookId: BookId,
    private val chapters: ObserveChaptersUseCase,
    private val playback: PlaybackSession,
) : ViewModel() {

    private val chapterList = MutableStateFlow<List<com.github.maplesukid.lreader.core.model.chapter.ChapterSummary>>(emptyList())
    private val loading = MutableStateFlow(true)

    val state: StateFlow<ListenUiState> = combine(
        chapterList,
        playback.play,
        playback.tasks,
        loading,
    ) { list, play, tasks, isLoading ->
        ListenUiState(
            chapters = list,
            play = play,
            tasks = tasks,
            loading = isLoading,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ListenUiState(loading = true))

    init {
        viewModelScope.launch {
            chapterList.value = runCatching { chapters(bookId) }.getOrDefault(emptyList())
            loading.value = false
        }
    }

    fun onChapterClick(index: Int) {
        playback.requestChapter(index, 0)
    }

    fun togglePlayPause() = playback.togglePlayPause()
    fun previousChapter() = playback.previousChapter()
    fun nextChapter() = playback.nextChapter()
    fun batchDownload() = playback.requestBatch(chapterList.value.map { it.index })
}
