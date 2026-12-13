package com.github.maplesukid.lreader.nav

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import com.github.maplesukid.lreader.di.AppGraph
import com.github.maplesukid.lreader.log.AppLog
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
import com.github.maplesukid.lreader.feature.shelf.ImportPreviewDialog
import com.github.maplesukid.lreader.feature.shelf.ShelfRoute
import com.github.maplesukid.lreader.feature.update.UpdateRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.StateFlow

/**
 * 应用导航壳：负责路由切换、外部导入与更新弹窗。
 * 页面本身只接收 state/回调，不感知路由，也不互相引用。
 */
@Composable
fun AppNavHost(
    graph: AppGraph,
    incoming: StateFlow<Uri?>,
) {
    var route by rememberSaveable { mutableStateOf(AppDestination.encode(AppDestination.Shelf)) }
    val destination = AppDestination.decode(route)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var showUpdate by remember { mutableStateOf(false) }
    var importPreview by remember { mutableStateOf<ImportPreview?>(null) }
    var pendingImportText by remember { mutableStateOf<String?>(null) }
    val tocRules = remember { TocParser.defaultTocGroup() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) loadForImport(context, uri, scope) { text ->
            pendingImportText = text
            importPreview = graph.previewImport(text, tocRules)
        }
    }

    val incomingUri by incoming.collectAsState()
    LaunchedEffect(incomingUri) {
        val uri = incomingUri ?: return@LaunchedEffect
        loadForImport(context, uri, scope) { text ->
            pendingImportText = text
            importPreview = graph.previewImport(text, tocRules)
        }
    }

    when (destination) {
        AppDestination.Shelf -> ShelfRoute(
            observeShelf = graph.observeShelf,
            observeChapters = graph.observeChapters,
            onBookClick = { book -> route = AppDestination.encode(AppDestination.Reader(book.id.value)) },
            onOpenListen = { book -> route = AppDestination.encode(AppDestination.Listen(book.id.value)) },
            onOpenSettings = { route = AppDestination.encode(AppDestination.Settings) },
            onImportClick = { picker.launch(arrayOf("text/plain")) },
        )

        is AppDestination.Reader -> ReaderRoute(
            bookId = BookId(destination.bookId),
            session = graph.readerSession,
            saveReading = graph.saveReading,
            observeChapters = graph.observeChapters,
            openBook = graph.openBook,
            restoreProgress = graph.restoreProgress,
            searchBook = graph.searchBook,
            observeBookmarks = graph.observeBookmarks,
            addBookmark = graph.addBookmark,
            deleteBookmark = graph.deleteBookmark,
            observeAnnotations = graph.observeAnnotations,
            addAnnotation = graph.addAnnotation,
            deleteAnnotation = graph.deleteAnnotation,
            appearance = graph.observeAppearance(),
            play = graph.playbackSession.play.collectAsState().value,
            currentSentence = graph.playbackSession.currentSentence.collectAsState().value,
            onCopySelection = { text -> clipboard.setText(AnnotatedString(text)) },
            onBack = { route = AppDestination.encode(AppDestination.Shelf) },
            onTogglePlay = {
                val session = graph.playbackSession
                when {
                    session.play.value.playing -> session.togglePlayPause()
                    session.isChapterReady(session.chapter) -> session.playFromSentence(0)
                    else -> session.togglePlayPause()
                }
            },
            onChapterLoaded = { state, summary ->
                graph.bindPlaybackToChapter(state, summary)
                graph.requestChapterAudio(state.chapter)
            },
        )

        is AppDestination.Listen -> ListenRoute(
            bookId = BookId(destination.bookId),
            chapters = graph.observeChapters,
            playback = graph.playbackSession,
            packs = graph.packManager,
            sleep = graph.sleepController,
            onBack = { route = AppDestination.encode(AppDestination.Shelf) },
        )

        AppDestination.Settings -> SettingsRoute(
            observeSettings = graph.observeSettings,
            observeRules = graph.observeReplaceRules,
            saveRule = graph.saveReplaceRule,
            deleteRule = graph.deleteReplaceRule,
            commands = graph.settingsCommands,
            onBack = { route = AppDestination.encode(AppDestination.Shelf) },
            onCheckUpdate = { showUpdate = true },
        )
    }

    importPreview?.let { preview ->
        ImportPreviewDialog(
            preview = preview,
            onConfirm = {
                val text = pendingImportText
                if (text != null) {
                    scope.launch {
                        runCatching {
                            graph.commitImport(
                                text,
                                ImportOptions(
                                    title = preview.bookTitle,
                                    author = "",
                                    script = Script.ORIGINAL,
                                    toc = tocRules,
                                    groupSize = 100,
                                    firstGroupSize = 50,
                                    replaceRules = emptyList(),
                                    importedAtEpochMillis = System.currentTimeMillis(),
                                ),
                            )
                        }.onFailure { AppLog.error(TAG, "导入失败", it) }
                        importPreview = null
                        pendingImportText = null
                    }
                }
            },
            onDismiss = {
                importPreview = null
                pendingImportText = null
            },
        )
    }

    if (showUpdate) {
        UpdateRoute(
            controller = graph.update,
            currentVersion = graph.appVersion,
            onDismiss = { showUpdate = false },
        )
    }
}

private const val TAG = "AppNavHost"

/** 读取外部文件内容（IO 线程），成功后回调到组合线程。 */
private fun loadForImport(
    context: android.content.Context,
    uri: Uri,
    scope: kotlinx.coroutines.CoroutineScope,
    onText: (String) -> Unit,
) {
    scope.launch {
        val text = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()
        }
        if (text != null) onText(text) else AppLog.warn(TAG, "无法读取导入文件：$uri")
    }
}
