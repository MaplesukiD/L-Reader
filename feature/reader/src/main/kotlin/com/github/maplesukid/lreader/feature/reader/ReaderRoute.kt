package com.github.maplesukid.lreader.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.book.BookSummary
import com.github.maplesukid.lreader.core.model.playback.PlayState
import com.github.maplesukid.lreader.core.model.playback.ReaderState
import com.github.maplesukid.lreader.core.model.settings.ReaderAppearance
import com.github.maplesukid.lreader.core.model.stats.ReadingStats
import com.github.maplesukid.lreader.core.session.ReaderSession
import com.github.maplesukid.lreader.core.usecase.AddAnnotationUseCase
import com.github.maplesukid.lreader.core.usecase.AddBookmarkUseCase
import com.github.maplesukid.lreader.core.usecase.DeleteAnnotationUseCase
import com.github.maplesukid.lreader.core.usecase.DeleteBookmarkUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveAnnotationsUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveBookmarksUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveChaptersUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveReadingStatsUseCase
import com.github.maplesukid.lreader.core.usecase.OpenBookUseCase
import com.github.maplesukid.lreader.core.usecase.RecordReadingSecondsUseCase
import com.github.maplesukid.lreader.core.usecase.RestoreProgressUseCase
import com.github.maplesukid.lreader.core.usecase.SaveReadingProgressUseCase
import com.github.maplesukid.lreader.core.usecase.SearchBookUseCase
import com.github.maplesukid.lreader.core.usecase.SettingsCommands
import kotlinx.coroutines.flow.Flow

/**
 * 阅读路由：装配 ReaderViewModel，加载阅读统计，把会话/播放事件转成页面回调。
 * 剪贴板、播放控制、睡眠定时等平台能力由 :app 注入。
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
    settingsCommands: SettingsCommands,
    observeStats: ObserveReadingStatsUseCase,
    recordReadingSeconds: RecordReadingSecondsUseCase,
    play: PlayState?,
    currentSentence: Int,
    speed: Float,
    onBack: () -> Unit,
    onTogglePlay: () -> Unit,
    onCopySelection: (String) -> Unit,
    onSpeed: (Float) -> Unit,
    onSleepMinutes: (Int) -> Unit,
    onSleepChapterEnd: () -> Unit,
    onSleepGroupEnd: () -> Unit,
    onOpenListen: () -> Unit,
    onPlayFromSentence: (Int) -> Unit = {},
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
                    settingsCommands = settingsCommands,
                    onChapterLoaded = onChapterLoaded,
                )
            }
        },
    )
    val state by vm.ui.collectAsState()

    var stats by remember(bookId) { mutableStateOf<ReadingStats?>(null) }
    var statsVersion by remember(bookId) { mutableStateOf(0) }
    LaunchedEffect(bookId, state.chapterIndex, statsVersion) {
        stats = runCatching { observeStats(bookId) }.getOrNull()
    }

    ReaderScreen(
        state = state.copy(playing = play?.playing == true, speed = speed),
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
        stats = stats,
        onRecordReadingSeconds = { seconds ->
            recordReadingSeconds(bookId, seconds)
            statsVersion++
        },
        onSetFontSize = vm::setFontSize,
        onSetLineHeight = vm::setLineHeight,
        onSetParagraphGap = vm::setParagraphGap,
        onSetPageMode = vm::setPageMode,
        onSetThemeIndex = vm::setThemeIndex,
        onSetBrightness = vm::setBrightness,
        onSetOrientation = vm::setOrientation,
        onSetFullscreen = vm::setFullscreen,
        onSetVolumeKeys = vm::setVolumeKeys,
        onSpeed = onSpeed,
        onSleepMinutes = onSleepMinutes,
        onSleepChapterEnd = onSleepChapterEnd,
        onSleepGroupEnd = onSleepGroupEnd,
        onOpenListen = onOpenListen,
        onPlayFromSelection = {
            val sent = vm.firstSelectedSentence() ?: 0
            vm.clearSelection()
            onPlayFromSentence(sent)
        },
        onSelectAllSelection = vm::selectAll,
    )
}
