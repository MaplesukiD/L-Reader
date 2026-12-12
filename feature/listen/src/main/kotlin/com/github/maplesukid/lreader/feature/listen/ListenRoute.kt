package com.github.maplesukid.lreader.feature.listen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.github.maplesukid.lreader.core.audio.api.SleepController
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.session.PlaybackSession
import com.github.maplesukid.lreader.core.tts.api.TtsPackManager
import com.github.maplesukid.lreader.core.usecase.LoadChapterUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveChaptersUseCase

@Composable
fun ListenRoute(
    bookId: BookId,
    chapters: ObserveChaptersUseCase,
    playback: PlaybackSession,
    packs: TtsPackManager,
    sleep: SleepController,
    loadChapter: LoadChapterUseCase? = null,
    onBack: () -> Unit,
) {
    val vm: ListenViewModel = viewModel(
        key = bookId.value,
        factory = viewModelFactory {
            initializer { ListenViewModel(bookId, chapters, playback, packs, sleep, loadChapter) }
        },
    )
    val state by vm.state.collectAsState()
    val sleepMinutes by vm.sleepMinutes.collectAsState()
    ListenScreen(
        state = state,
        onBack = onBack,
        onChapterClick = vm::onChapterClick,
        onSentenceClick = vm::playSentence,
        onTogglePlay = vm::togglePlayPause,
        onPreviousChapter = vm::previousChapter,
        onNextChapter = vm::nextChapter,
        onBatchDownload = vm::batchDownload,
        onDownloadPack = vm::downloadPack,
        onDeletePack = vm::deletePack,
        sleepMinutes = sleepMinutes,
        onSleep = vm::setSleep,
    )
}
