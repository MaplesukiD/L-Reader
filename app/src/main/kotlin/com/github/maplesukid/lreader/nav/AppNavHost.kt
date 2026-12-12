package com.github.maplesukid.lreader.nav

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.maplesukid.lreader.di.AppGraph
import com.github.maplesukid.lreader.log.AppLog
import com.github.maplesukid.lreader.core.audio.api.AudioPriority
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.book.BookSummary
import com.github.maplesukid.lreader.core.model.playback.PlaybackPhase
import com.github.maplesukid.lreader.core.model.settings.Script
import com.github.maplesukid.lreader.core.text.ChapterCatalog
import com.github.maplesukid.lreader.core.text.TocParser
import com.github.maplesukid.lreader.core.tts.api.TtsModels
import com.github.maplesukid.lreader.core.usecase.ImportOptions
import com.github.maplesukid.lreader.core.usecase.ImportPreview
import com.github.maplesukid.lreader.feature.listen.ListenRoute
import com.github.maplesukid.lreader.feature.reader.ReaderRoute
import com.github.maplesukid.lreader.feature.settings.CachedAudioEntry
import com.github.maplesukid.lreader.feature.settings.SettingsRoute
import com.github.maplesukid.lreader.feature.settings.VoicePackInfo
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
    val settingsFlow = remember(graph) { graph.observeSettings() }
    val settings by settingsFlow.collectAsState(initial = null)
    var importPreview by remember { mutableStateOf<ImportPreview?>(null) }
    var pendingImportText by remember { mutableStateOf<String?>(null) }
    var tocRules by remember { mutableStateOf(TocParser.defaultTocGroup()) }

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

    val playState by graph.playbackSession.play.collectAsState()
    val showBottomNav = destination == AppDestination.Shelf || destination == AppDestination.Settings
    val showPill = destination !is AppDestination.Listen &&
        playState.chapter >= 0 &&
        playState.phase != PlaybackPhase.IDLE

    Box(Modifier.fillMaxSize()) {
    when (destination) {
        AppDestination.Shelf -> ShelfRoute(
            observeShelf = graph.observeShelf,
            observeChapters = graph.observeChapters,
            onBookClick = { book -> route = AppDestination.encode(AppDestination.Reader(book.id.value)) },
            onOpenListen = { book -> route = AppDestination.encode(AppDestination.Listen(book.id.value)) },
            onOpenSettings = { route = AppDestination.encode(AppDestination.Settings) },
            onImportClick = { picker.launch(arrayOf("text/plain")) },
            loadCover = { id -> graph.loadBookCover(id) },
            onSaveCover = { id, bytes -> graph.saveBookCover(id, bytes) },
            onDeleteCover = { id -> graph.deleteBookCover(id) },
            onRenameBook = { id, title -> graph.data.bookCommands.rename(id, title) },
            onSetBookScript = { id, script -> graph.data.bookCommands.setScript(id, script) },
            onDeleteBook = { id ->
                graph.data.bookCommands.delete(id)
                graph.audioCache.clearBook(id)
                graph.deleteBookCover(id)
            },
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
            settingsCommands = graph.settingsCommands,
            observeStats = graph.observeReadingStats,
            recordReadingSeconds = graph.recordReadingSeconds,
            play = graph.playbackSession.play.collectAsState().value,
            currentSentence = graph.playbackSession.currentSentence.collectAsState().value,
            speed = settings?.speed ?: 1f,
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
            onSpeed = { value ->
                graph.playbackSession.setSpeed(value)
                scope.launch { graph.settingsCommands.setSpeed(value) }
            },
            onSleepMinutes = { minutes -> graph.sleepController.setSleepTimer(minutes) },
            onSleepChapterEnd = { graph.sleepController.sleepAtChapterEnd() },
            onSleepGroupEnd = { graph.sleepController.sleepAtGroupEnd(graph.playbackSession.play.value.curGroup) },
            onOpenListen = {
                route = AppDestination.encode(AppDestination.Listen(destination.bookId))
            },
            onPlayFromSentence = { sentence ->
                graph.playbackSession.playFromSentence(sentence)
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
            loadChapter = graph.loadChapter,
            onBack = { route = AppDestination.encode(AppDestination.Shelf) },
        )

        AppDestination.Settings -> {
            val packProgress by graph.packManager.progress.collectAsState()
            var audioBytes by remember { mutableStateOf(0L) }
            var modelBytes by remember { mutableStateOf(0L) }
            var voicePacks by remember { mutableStateOf<List<VoicePackInfo>>(emptyList()) }
            var refreshTick by remember { mutableStateOf(0) }

            LaunchedEffect(refreshTick, packProgress) {
                withContext(Dispatchers.IO) {
                    audioBytes = graph.audioCache.totalBytes()
                    modelBytes = graph.packManager.totalBytes()
                    voicePacks = TtsModels.all.map { m ->
                        val isSys = m.id == TtsModels.SYSTEM
                        VoicePackInfo(
                            modelId = m.id,
                            name = m.name,
                            summary = m.summary,
                            sizeMb = m.sizeMb,
                            ready = isSys || graph.packManager.isReady(m.id),
                            modelBytes = if (isSys) 0L else graph.packManager.bytes(m.id),
                            audioBytes = if (isSys) 0L else graph.audioCache.modelAudioBytes(m.id),
                        )
                    }
                }
            }

            SettingsRoute(
                observeSettings = graph.observeSettings,
                observeRules = graph.observeReplaceRules,
                saveRule = graph.saveReplaceRule,
                deleteRule = graph.deleteReplaceRule,
                commands = graph.settingsCommands,
                onBack = { route = AppDestination.encode(AppDestination.Shelf) },
                onCheckUpdate = { showUpdate = true },
                voicePacks = voicePacks,
                packProgress = packProgress,
                audioBytes = audioBytes,
                modelBytes = modelBytes,
                onRefreshCacheInfo = { refreshTick++ },
                onSelectModel = { id ->
                    scope.launch {
                        graph.data.settings.updateTts {
                            it.copy(modelId = id, voiceId = TtsModels.defaultVoiceId(id), dialogVoiceId = -1)
                        }
                    }
                },
                onDownloadModel = { id -> graph.packManager.startDownload(id) },
                onCancelDownload = { id -> graph.packManager.cancelDownload(id) },
                onDeleteVoiceAndAudio = { id ->
                    scope.launch {
                        graph.packManager.cancelDownload(id)
                        withContext(Dispatchers.IO) {
                            graph.packManager.delete(id)
                            graph.audioCache.clearModelAudio(id)
                        }
                        if (settings?.ttsModelId == id) {
                            graph.playbackSession.stopAll()
                            graph.data.settings.updateTts {
                                it.copy(modelId = TtsModels.SYSTEM, voiceId = 0, dialogVoiceId = -1)
                            }
                        }
                        refreshTick++
                    }
                },
                onClearAudioOnly = {
                    scope.launch {
                        graph.playbackSession.stopAll()
                        withContext(Dispatchers.IO) { graph.audioCache.clearAll() }
                        refreshTick++
                    }
                },
                onClearAllCache = {
                    scope.launch {
                        graph.playbackSession.stopAll()
                        withContext(Dispatchers.IO) {
                            graph.audioCache.clearAll()
                            graph.packManager.deleteAll()
                        }
                        graph.data.settings.updateTts {
                            it.copy(modelId = TtsModels.SYSTEM, voiceId = 0, dialogVoiceId = -1)
                        }
                        refreshTick++
                    }
                },
                loadCachedAudio = {
                    withContext(Dispatchers.IO) {
                        val raw = graph.audioCache.listCachedChapters()
                        val bookCache = HashMap<String, Pair<String, ChapterCatalog?>>()
                        raw.map { entry ->
                            val (bookTitle, cat) = bookCache.getOrPut(entry.bookId) {
                                val details = graph.data.bookQueries.book(BookId(entry.bookId))
                                if (details == null) {
                                    "未知书籍" to null
                                } else {
                                    val chs = graph.data.chapterQueries.chapters(BookId(entry.bookId))
                                    details.summary.title to ChapterCatalog.forBook(details.summary, chs.map { it.title })
                                }
                            }
                            CachedAudioEntry(
                                bookId = entry.bookId,
                                bookTitle = bookTitle,
                                chapter = entry.chapter,
                                chapterTitle = cat?.displayTitle(entry.chapter) ?: "第 ${entry.chapter + 1} 章",
                                count = entry.count,
                                bytes = entry.bytes,
                            )
                        }
                    }
                },
                onDeleteChapterAudio = { bid, ch ->
                    withContext(Dispatchers.IO) { graph.audioCache.clearChapter(BookId(bid), ch) }
                },
                loadLogs = { withContext(Dispatchers.IO) { AppLog.recentLines(200) } },
                onClearLogs = { withContext(Dispatchers.IO) { AppLog.clearNormal(context) } },
            )
        }
    }

    if (showBottomNav) {
        NavigationBar(modifier = Modifier.align(Alignment.BottomCenter)) {
            NavigationBarItem(
                selected = destination == AppDestination.Shelf,
                onClick = { route = AppDestination.encode(AppDestination.Shelf) },
                icon = { Icon(Icons.AutoMirrored.Rounded.MenuBook, contentDescription = "书架") },
                label = { Text("书架") },
            )
            NavigationBarItem(
                selected = destination == AppDestination.Settings,
                onClick = { route = AppDestination.encode(AppDestination.Settings) },
                icon = { Icon(Icons.Rounded.Settings, contentDescription = "设置") },
                label = { Text("设置") },
            )
        }
    }

    if (showPill) {
        val pillBookId = graph.playbackSession.bookId.ifEmpty {
            (destination as? AppDestination.Reader)?.bookId.orEmpty()
        }
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            shadowElevation = 6.dp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(
                    horizontal = 16.dp,
                    vertical = when {
                        showBottomNav -> 82.dp
                        destination is AppDestination.Reader -> 64.dp
                        else -> 14.dp
                    },
                )
                .clickable(enabled = pillBookId.isNotEmpty()) {
                    route = AppDestination.encode(AppDestination.Listen(pillBookId))
                },
        ) {
            Row(
                Modifier.padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    Icons.Rounded.Headphones,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(2.dp))
                Column(Modifier.weight(1f, fill = false)) {
                    Text(
                        text = if (playState.playing) "正在听书 · 第 ${playState.chapter + 1} 章"
                        else "已暂停 · 第 ${playState.chapter + 1} 章",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = { graph.playbackSession.togglePlayPause() },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        if (playState.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (playState.playing) "暂停" else "播放",
                    )
                }
                IconButton(
                    onClick = { graph.playbackSession.stopAll() },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "停止听书",
                    )
                }
            }
        }
    }
    }

    importPreview?.let { preview ->
        ImportPreviewDialog(
            preview = preview,
            currentRuleId = tocRules.id,
            onRuleChange = { newRule ->
                tocRules = newRule
                val text = pendingImportText
                if (text != null) {
                    importPreview = graph.previewImport(text, newRule)
                }
            },
            onConfirmEdited = { editedTitle, editedChapters ->
                scope.launch {
                    runCatching {
                        graph.commitImport.commitChapters(
                            editedChapters,
                            ImportOptions(
                                title = editedTitle.ifBlank { preview.bookTitle },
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
            },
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
