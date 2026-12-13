package com.github.maplesukid.lreader.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.book.BookSummary
import com.github.maplesukid.lreader.core.model.playback.PlayState
import com.github.maplesukid.lreader.core.model.playback.ReaderState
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

/**
 * 阅读路由：装配 ReaderViewModel，把会话事件上报给 :app。
 * 页面不感知导航与播放实现；剪贴板等平台能力由 :app 注入。
 */
@Composable
fun ReaderRoute(
    bookId: BookId,
    session: ReaderSession,
    saveReading: SaveReadingProgressUseCase,
    observeChapters: ObserveChaptersUseCase,
    openBook: OpenBookUseCase,
    restoreProgress: RestoreProgressUseCase,
    searchBook: SearchBookUseCase,
    observeBookmarks: ObserveBookmarksUseCase,
    addBookmark: AddBookmarkUseCase,
    deleteBookmark: DeleteBookmarkUseCase,
    observeAnnotations: ObserveAnnotationsUseCase,
    addAnnotation: AddAnnotationUseCase,
    deleteAnnotation: DeleteAnnotationUseCase,
    appearance: Flow<ReaderAppearance>,
    play: PlayState?,
    currentSentence: Int,
    onBack: () -> Unit,
    onTogglePlay: () -> Unit,
    onCopySelection: (String) -> Unit,
    onChapterLoaded: (ReaderState, BookSummary?) -> Unit,
) {
    val vm: ReaderViewModel = viewModel(
        key = bookId.value,
        factory = viewModelFactory {
            initializer {
                ReaderViewModel(
                    bookId = bookId,
                    session = session,
                    saveReading = saveReading,
                    observeChapters = observeChapters,
                    openBook = openBook,
                    restoreProgress = restoreProgress,
                    searchBook = searchBook,
                    observeBookmarksUseCase = observeBookmarks,
                    addBookmarkUseCase = addBookmark,
                    deleteBookmarkUseCase = deleteBookmark,
                    observeAnnotationsUseCase = observeAnnotations,
                    addAnnotationUseCase = addAnnotation,
                    deleteAnnotationUseCase = deleteAnnotation,
                    appearance = appearance,
                    onChapterLoaded = onChapterLoaded,
                )
            }
        },
    )
    val state by vm.ui.collectAsState()
    ReaderScreen(
        state = state.copy(playing = play?.playing == true),
        currentSentence = currentSentence,
        onBack = {
            vm.close()
            onBack()
        },
        onPreviousChapter = vm::previousChapter,
        onNextChapter = vm::nextChapter,
        onChapterSelected = { index -> vm.open(index) },
        onPositionChanged = vm::onPositionChanged,
        onSearch = vm::search,
        onTogglePlay = onTogglePlay,
        onStartSelection = vm::startSelection,
        onDragSelection = vm::dragSelection,
        onClearSelection = vm::clearSelection,
        onUnderlineSelection = vm::underlineSelection,
        onCopySelection = onCopySelection,
        onBookmarkSelection = vm::bookmarkSelection,
        onRemoveBookmark = vm::removeBookmark,
        onRemoveAnnotation = vm::removeAnnotation,
    )
}
