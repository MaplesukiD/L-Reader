package com.github.maplesukid.lreader.feature.listen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.github.maplesukid.lreader.core.usecase.ObserveChaptersUseCase
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.session.PlaybackSession

@Composable
fun ListenRoute(
    bookId: BookId,
    chapters: ObserveChaptersUseCase,
    playback: PlaybackSession,
    onBack: () -> Unit,
) {
    val vm: ListenViewModel = viewModel(
        key = bookId.value,
        factory = viewModelFactory {
            initializer { ListenViewModel(bookId, chapters, playback) }
        },
    )
    val state by vm.state.collectAsState()
    ListenScreen(
        state = state,
        onBack = onBack,
        onChapterClick = vm::onChapterClick,
        onTogglePlay = vm::togglePlayPause,
        onPreviousChapter = vm::previousChapter,
        onNextChapter = vm::nextChapter,
        onBatchDownload = vm::batchDownload,
    )
}
