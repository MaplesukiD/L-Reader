package com.github.maplesukid.lreader.appgraph

import android.content.Context
import android.util.Log
import com.github.maplesukid.lreader.core.audio.AudioCache
import com.github.maplesukid.lreader.core.audio.GenerationCoordinator
import com.github.maplesukid.lreader.core.audio.GenerationScheduler
import com.github.maplesukid.lreader.core.audio.HearBookPlayer
import com.github.maplesukid.lreader.core.audio.HearBookTts
import com.github.maplesukid.lreader.core.audio.PlaybackController
import com.github.maplesukid.lreader.core.audio.PlaybackCoordinator
import com.github.maplesukid.lreader.core.audio.SentenceStartsCache
import com.github.maplesukid.lreader.core.audio.SleepTimer
import com.github.maplesukid.lreader.core.data.DataGraphFactory
import com.github.maplesukid.lreader.core.diagnostics.DiagnosticEvent
import com.github.maplesukid.lreader.core.diagnostics.DiagnosticSink
import com.github.maplesukid.lreader.core.update.AndroidUpdateController
import com.github.maplesukid.lreader.core.update.api.AppVersion
import com.github.maplesukid.lreader.core.session.PlaybackSession
import com.github.maplesukid.lreader.core.session.ReaderSession
import com.github.maplesukid.lreader.core.tts.AndroidSystemVoiceProvider
import com.github.maplesukid.lreader.core.tts.AndroidTtsEngineFactory
import com.github.maplesukid.lreader.core.tts.AndroidTtsPackManager
import com.github.maplesukid.lreader.core.usecase.AddAnnotationUseCase
import com.github.maplesukid.lreader.core.usecase.AddBookmarkUseCase
import com.github.maplesukid.lreader.core.usecase.BuildAudioSignatureUseCase
import com.github.maplesukid.lreader.core.usecase.DeleteAnnotationUseCase
import com.github.maplesukid.lreader.core.usecase.DeleteBookmarkUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveAnnotationsUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveBookmarksUseCase
import com.github.maplesukid.lreader.core.usecase.CancelImportUseCase
import com.github.maplesukid.lreader.core.usecase.CommitImportUseCase
import com.github.maplesukid.lreader.core.usecase.DeleteReplaceRuleUseCase
import com.github.maplesukid.lreader.core.usecase.LoadChapterUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveChaptersUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveReplaceRulesUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveSettingsUseCase
import com.github.maplesukid.lreader.core.usecase.SettingsCommands
import com.github.maplesukid.lreader.core.usecase.ObserveShelfUseCase
import com.github.maplesukid.lreader.core.usecase.OpenBookUseCase
import com.github.maplesukid.lreader.core.usecase.PreviewImportUseCase
import com.github.maplesukid.lreader.core.usecase.RestoreProgressUseCase
import com.github.maplesukid.lreader.core.usecase.SaveListeningProgressUseCase
import com.github.maplesukid.lreader.core.usecase.SaveReadingProgressUseCase
import com.github.maplesukid.lreader.core.usecase.SaveReplaceRuleUseCase
import com.github.maplesukid.lreader.core.usecase.SearchBookUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Composition root for the migrated product graph.
 *
 * The legacy `HearBookSession` graph is still alive while app screens migrate;
 * this graph is the only place allowed to bind implementations to ports.
 */
class AppGraph(context: Context) {

    private val appContext = context.applicationContext
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val data = DataGraphFactory.create(appContext)
    val books = data.bookQueries
    val bookmarks = data.bookmarks
    val annotations = data.annotations
    val progress = data.progress
    val replaceRules = data.replaceRules
    val search = data.search
    val imports = data.imports
    val searchIndex = data.searchIndex
    val audioMetadata = data.audioMetadata
    val settings = data.settings

    val diagnostics = DiagnosticSink { event: DiagnosticEvent ->
        val message = "${event.tag}: ${event.message}"
        when (event.level) {
            com.github.maplesukid.lreader.core.diagnostics.DiagnosticLevel.ERROR ->
                Log.e("LReader", message, event.error)
            com.github.maplesukid.lreader.core.diagnostics.DiagnosticLevel.WARN ->
                Log.w("LReader", message, event.error)
            else -> Log.i("LReader", message)
        }
    }

    val appVersion = AppVersion(
        name = com.github.maplesukid.lreader.BuildConfig.VERSION_NAME,
        code = com.github.maplesukid.lreader.BuildConfig.VERSION_CODE.toLong(),
    )
    val update = AndroidUpdateController(appContext, appVersion, diagnostics = diagnostics)

    val observeShelf = ObserveShelfUseCase(books)
    val observeSettings = ObserveSettingsUseCase(settings)
    val settingsCommands = SettingsCommands(settings)
    val observeChapters = ObserveChaptersUseCase(data.chapterQueries)
    val openBook = OpenBookUseCase(data.bookQueries, data.chapterQueries)
    val loadChapter = LoadChapterUseCase(data.bookQueries, data.chapterQueries, replaceRules)
    val saveReading = SaveReadingProgressUseCase(progress)
    val saveListening = SaveListeningProgressUseCase(progress)
    val restoreProgress = RestoreProgressUseCase(progress, books)
    val buildAudioSignature = BuildAudioSignatureUseCase(settings, replaceRules)
    val searchBook = SearchBookUseCase(books, replaceRules, search)
    val previewImport = PreviewImportUseCase()
    val commitImport = CommitImportUseCase(imports, searchIndex)
    val cancelImport = CancelImportUseCase(imports)
    val observeAnnotations = ObserveAnnotationsUseCase(annotations)
    val addAnnotation = AddAnnotationUseCase(annotations)
    val deleteAnnotation = DeleteAnnotationUseCase(annotations)
    val observeBookmarks = ObserveBookmarksUseCase(bookmarks)
    val addBookmark = AddBookmarkUseCase(bookmarks)
    val deleteBookmark = DeleteBookmarkUseCase(bookmarks)
    val observeReplaceRules = ObserveReplaceRulesUseCase(replaceRules)
    val saveReplaceRule = SaveReplaceRuleUseCase(replaceRules)
    val deleteReplaceRule = DeleteReplaceRuleUseCase(replaceRules)

    val readerSession = ReaderSession(loadChapter)

    val audioCache = AudioCache(appContext, audioMetadata)
    val player = HearBookPlayer(appContext)
    val sleepTimer = SleepTimer(
        scope = scope,
        deps = object : SleepTimer.Deps {
            override fun setPlayerVolume(volume: Float) = player.setVolume(volume)
            override fun pausePlayback() = player.pause()
            override fun reportStatus(text: String) {
                Log.i("LReader", "SleepTimer: $text")
            }
        },
    )
    val packManager = AndroidTtsPackManager(appContext)
    val sleepController: com.github.maplesukid.lreader.core.audio.api.SleepController = sleepTimer
    val tts = HearBookTts(
        engines = AndroidTtsEngineFactory(appContext),
        packManager = packManager,
        voiceProvider = AndroidSystemVoiceProvider(appContext),
        diagnostics = diagnostics,
    )

    val playbackSession = PlaybackSession(
        listeningProvider = { settings.playback.value.backgroundPlay },
        replaceRulesProvider = { replaceRules.all() },
        ensureServiceCallback = { MigratedPlaybackService.start(appContext) },
        stopServiceCallback = { MigratedPlaybackService.stop(appContext) },
    )

    val playbackController = PlaybackController(scope, player, progress)
    val generationScheduler = GenerationScheduler(
        scope = scope,
        playback = playbackController,
        host = playbackSession,
        audioCache = audioCache,
        ttsEngine = tts,
        audioPlayer = player,
        chapterQueries = data.chapterQueries,
        diagnosticSink = diagnostics,
        startsCache = SentenceStartsCache(),
    )

    init {
        playbackSession.setDisarmSleepAction { sleepTimer.disarmForResume() }
        playbackSession.setChapterFinishedAction { if (sleepTimer.consumeChapterEnd()) player.pause() }
        playbackSession.setOpenChapterCallback { chapter, autoPlayGroup ->
            openForPlayback(chapter, autoPlayGroup)
        }
        playbackSession.setReopenChapterCallback { chapter, _, _ ->
            openForPlayback(chapter, null)
        }
        playbackSession.setGroupOnDiskResolver { chapter, group ->
            audioCache.existingGroups(
                playbackSession.bookId,
                chapter,
                playbackSession.signature,
            ).contains(group)
        }
        playbackSession.setGroupStartsResolver { chapter, group ->
            audioCache.readSentenceStarts(
                playbackSession.bookId,
                chapter,
                group,
                playbackSession.signature,
            )
        }
        playbackSession.attachCoordinators(
            audio = PlaybackCoordinator(playbackController, playbackSession),
            generation = GenerationCoordinator(generationScheduler),
        )
        scope.launch {
            playbackSession.setEngineReady(tts.ensure())
            data.imports.cleanupIncomplete(System.currentTimeMillis() - 24 * 60 * 60 * 1000L)
        }
    }

    private fun openForPlayback(chapter: Int, autoPlayGroup: Int?) {
        scope.launch {
            val id = com.github.maplesukid.lreader.core.model.book.BookId(playbackSession.bookId)
            if (readerSession.open(id, chapter)) {
                val summary = books.book(id)?.summary
                readerSession.state.value?.let { state ->
                    playbackSession.setChapter(chapter)
                    playbackSession.setChapterContent(
                        sentences = state.sentences,
                        ranges = state.groups,
                        groupSize = summary?.groupSize ?: 100,
                        firstGroupSize = summary?.firstGroupSize ?: 50,
                        prefetchAhead = settings.playback.value.prefetchAhead,
                        poolChapters = settings.playback.value.poolChapters,
                    )
                    playbackSession.requestChapter(
                        chapter,
                        com.github.maplesukid.lreader.core.audio.api.AudioPriority.HIGH,
                        autoPlayGroup ?: 0,
                    )
                    if (autoPlayGroup != null) {
                        playbackSession.playFromSentence(0)
                    }
                }
            }
        }
    }

    fun close() {
        runCatching { player.reset() }
        runCatching { data.close() }
    }
}
