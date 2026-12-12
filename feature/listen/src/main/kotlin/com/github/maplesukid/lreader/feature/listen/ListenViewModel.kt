package com.github.maplesukid.lreader.feature.listen

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.maplesukid.lreader.core.audio.api.SleepController
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.chapter.ChapterSummary
import com.github.maplesukid.lreader.core.session.PlaybackSession
import com.github.maplesukid.lreader.core.tts.api.TtsPackManager
import com.github.maplesukid.lreader.core.usecase.LoadChapterUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveChaptersUseCase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ListenViewModel(
    private val bookId: BookId,
    private val chapters: ObserveChaptersUseCase,
    private val playback: PlaybackSession,
    private val packs: TtsPackManager,
    private val sleep: SleepController,
    private val loadChapter: LoadChapterUseCase? = null,
) : ViewModel() {

    private val chapterList = MutableStateFlow<List<ChapterSummary>>(emptyList())
    private val loading = MutableStateFlow(true)
    private val sentences = MutableStateFlow<List<String>>(emptyList())
    private val bookTitle = MutableStateFlow("")

    val state: StateFlow<ListenUiState> = combine(
        chapterList,
        playback.play,
        playback.tasks,
        loading,
        packs.progress,
        sentences,
        playback.currentSentence,
        bookTitle,
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val list = values[0] as List<ChapterSummary>
        val play = values[1] as com.github.maplesukid.lreader.core.model.playback.PlayState
        @Suppress("UNCHECKED_CAST")
        val tasks = values[2] as Map<Int, com.github.maplesukid.lreader.core.model.playback.ChapterTask>
        val isLoading = values[3] as Boolean
        @Suppress("UNCHECKED_CAST")
        val progress = values[4] as Map<String, com.github.maplesukid.lreader.core.tts.api.PackProgress>
        @Suppress("UNCHECKED_CAST")
        val sents = values[5] as List<String>
        val curSent = values[6] as Int
        val title = values[7] as String
        ListenUiState(
            bookTitle = title,
            chapters = list,
            play = play,
            tasks = tasks,
            loading = isLoading,
            packProgress = progress,
            sentences = sents,
            currentSentence = curSent,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ListenUiState(loading = true))

    init {
        viewModelScope.launch {
            chapterList.value = runCatching { chapters(bookId) }.getOrDefault(emptyList())
            loading.value = false
        }
        val loader = loadChapter
        if (loader != null) {
            viewModelScope.launch {
                playback.play
                    .map { it.chapter }
                    .distinctUntilChanged()
                    .collect { ch ->
                        if (ch < 0) return@collect
                        val loaded = runCatching { loader(bookId, ch) }.getOrNull()
                        if (loaded != null) {
                            bookTitle.value = loaded.book.summary.title
                            sentences.value = loaded.parsed.sentences
                        }
                    }
            }
        }
    }

    fun onChapterClick(index: Int) {
        playback.requestChapter(index, 0)
    }

    fun playSentence(sentence: Int) {
        playback.playFromSentence(sentence)
    }

    fun togglePlayPause() = playback.togglePlayPause()
    fun previousChapter() = playback.previousChapter()
    fun nextChapter() = playback.nextChapter()
    fun batchDownload() = playback.requestBatch(chapterList.value.map { it.index })

    val sleepMinutes = sleep.sleepMinutes

    fun setSleep(minutes: Int) = sleep.setSleepTimer(minutes)

    fun downloadPack(modelId: String) = packs.startDownload(modelId)
    fun deletePack(modelId: String) = packs.delete(modelId)
}
