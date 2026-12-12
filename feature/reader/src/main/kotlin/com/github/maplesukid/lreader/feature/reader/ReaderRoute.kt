package com.github.maplesukid.lreader.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.session.ReaderSession

@Composable
fun ReaderRoute(
    bookId: BookId,
    session: ReaderSession,
    saveReading: com.github.maplesukid.lreader.core.usecase.SaveReadingProgressUseCase,
    restoreProgress: com.github.maplesukid.lreader.core.usecase.RestoreProgressUseCase,
    play: com.github.maplesukid.lreader.core.model.playback.PlayState?,
    onBack: () -> Unit,
    onOpenToc: () -> Unit,
    onTogglePlay: () -> Unit,
    onState: (com.github.maplesukid.lreader.core.model.playback.ReaderState?) -> Unit = {},
) {
    val vm: ReaderViewModel = viewModel(
        key = bookId.value,
        factory = viewModelFactory {
            initializer { ReaderViewModel(bookId, session, saveReading, restoreProgress, onState) }
        },
    )
    val state by vm.ui.collectAsState()
    ReaderScreen(
        state = state.copy(play = play),
        onBack = {
            vm.close()
            onBack()
        },
        onOpenToc = onOpenToc,
        onTogglePlay = onTogglePlay,
        onPreviousChapter = vm::previousChapter,
        onNextChapter = vm::nextChapter,
    )
}
