package com.github.maplesukid.lreader.appgraph

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.github.maplesukid.lreader.core.audio.api.AudioPriority
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.book.BookSummary
import com.github.maplesukid.lreader.core.model.settings.Script
import com.github.maplesukid.lreader.core.text.TocParser
import com.github.maplesukid.lreader.core.usecase.ImportOptions
import com.github.maplesukid.lreader.core.usecase.ImportPreview
import com.github.maplesukid.lreader.feature.listen.ListenRoute
import com.github.maplesukid.lreader.feature.reader.ReaderRoute
import com.github.maplesukid.lreader.feature.settings.SettingsRoute
import com.github.maplesukid.lreader.feature.update.UpdateRoute
import com.github.maplesukid.lreader.feature.shelf.ImportPreviewDialog
import com.github.maplesukid.lreader.feature.shelf.ShelfRoute
import kotlinx.coroutines.launch

private enum class Destination { SHELF, READER, LISTEN, SETTINGS }

/**
 * First migrated vertical slice: shelf -> reader, plus listen/settings routes.
 * The legacy MainPager is untouched while this path is validated.
 */
@Composable
fun MigratedRoot(
    graph: AppGraph,
    incoming: kotlinx.coroutines.flow.StateFlow<android.net.Uri?> =
        kotlinx.coroutines.flow.MutableStateFlow<android.net.Uri?>(null),
) {
    var destination by remember { mutableStateOf(Destination.SHELF) }
    var selectedBook by remember { mutableStateOf<BookId?>(null) }
    var selectedSummary by remember { mutableStateOf<BookSummary?>(null) }
    val play by graph.playbackSession.play.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf<ImportPreview?>(null) }
    var showUpdate by remember { mutableStateOf(false) }
    var pendingText by remember { mutableStateOf<String?>(null) }
    val pendingGroup = remember { TocParser.defaultTocGroup() }
    fun loadIncoming(uri: android.net.Uri?) {
        if (uri == null) return
        scope.launch {
            val text = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()
            if (text != null) {
                pendingText = text
                preview = runCatching { graph.previewImport(text, pendingGroup) }.getOrNull()
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        loadIncoming(uri)
    }
    val incomingUri by incoming.collectAsState()
    LaunchedEffect(incomingUri) {
        loadIncoming(incomingUri)
    }

    LaunchedEffect(selectedBook) {
        val bookId = selectedBook ?: return@LaunchedEffect
        val opened = graph.openBook(bookId) ?: return@LaunchedEffect
        val signature = graph.buildAudioSignature(opened.book)
        graph.playbackSession.bind(bookId, 0, signature, opened.chapters.size)
    }

    when (destination) {
        Destination.SHELF -> ShelfRoute(
            observeShelf = graph.observeShelf,
            observeChapters = graph.observeChapters,
            onBookClick = {
                selectedBook = it.id
                selectedSummary = it
                destination = Destination.READER
            },
            onOpenListen = {
                selectedBook?.let { destination = Destination.LISTEN }
            },
            onOpenSettings = { destination = Destination.SETTINGS },
            onImportClick = { picker.launch(arrayOf("text/plain")) },
        )

        Destination.READER -> {
            val bookId = selectedBook
            if (bookId == null) {
                LaunchedEffect(Unit) { destination = Destination.SHELF }
            } else {
                ReaderRoute(
                    bookId = bookId,
                    session = graph.readerSession,
                    saveReading = graph.saveReading,
                    observeChapters = graph.observeChapters,
                    searchBook = graph.searchBook,
                    observeBookmarks = graph.observeBookmarks,
                    addBookmark = graph.addBookmark,
                    deleteBookmark = graph.deleteBookmark,
                    observeAnnotations = graph.observeAnnotations,
                    addAnnotation = graph.addAnnotation,
                    deleteAnnotation = graph.deleteAnnotation,
                    restoreProgress = graph.restoreProgress,
                    play = play,
                    onBack = { destination = Destination.SHELF },
                    onOpenToc = {},
                    onTogglePlay = {
                        val session = graph.playbackSession
                        if (session.play.value.playing) {
                            session.togglePlayPause()
                        } else if (session.isChapterReady(session.chapter)) {
                            session.playFromSentence(0)
                        } else {
                            session.togglePlayPause()
                        }
                    },
                    onState = { state ->
                        if (state != null) {
                            val summary = selectedSummary
                            graph.playbackSession.setChapter(state.chapter)
                            graph.playbackSession.setChapterContent(
                                sentences = state.sentences,
                                ranges = state.groups,
                                groupSize = summary?.groupSize ?: 100,
                                firstGroupSize = summary?.firstGroupSize ?: 50,
                                prefetchAhead = graph.settings.playback.value.prefetchAhead,
                                poolChapters = graph.settings.playback.value.poolChapters,
                            )
                            graph.playbackSession.requestChapter(state.chapter, AudioPriority.HIGH, 0)
                        }
                    },
                )
            }
        }

        Destination.LISTEN -> {
            val bookId = selectedBook
            if (bookId == null) {
                LaunchedEffect(Unit) { destination = Destination.SHELF }
            } else {
                ListenRoute(
                    bookId = bookId,
                    chapters = graph.observeChapters,
                    playback = graph.playbackSession,
                    packs = graph.packManager,
                    sleep = graph.sleepController,
                    onBack = { destination = Destination.SHELF },
                )
            }
        }

        Destination.SETTINGS -> SettingsRoute(
            observeSettings = graph.observeSettings,
            observeRules = graph.observeReplaceRules,
            saveRule = graph.saveReplaceRule,
            deleteRule = graph.deleteReplaceRule,
            commands = graph.settingsCommands,
            onBack = { destination = Destination.SHELF },
            onCheckUpdate = { showUpdate = true },
        )
    }

    preview?.let { p ->
        ImportPreviewDialog(
            preview = p,
            onConfirm = {
                val text = pendingText
                if (text != null) {
                    scope.launch {
                        runCatching {
                            graph.commitImport(
                                text,
                                ImportOptions(
                                    title = p.bookTitle,
                                    author = "",
                                    script = Script.ORIGINAL,
                                    toc = pendingGroup,
                                    groupSize = 100,
                                    firstGroupSize = 50,
                                    replaceRules = emptyList(),
                                    importedAtEpochMillis = System.currentTimeMillis(),
                                ),
                            )
                        }
                        preview = null
                        pendingText = null
                    }
                }
            },
            onDismiss = {
                preview = null
                pendingText = null
            },
        )
    }

    if (showUpdate) {
        UpdateRoute(
            controller = graph.update,
            currentVersion = graph.appVersion,
        )
    }
}
