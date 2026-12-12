package com.github.maplesukid.lreader.di

import android.content.Context
import com.github.maplesukid.lreader.log.AppLog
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
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.book.BookSummary
import com.github.maplesukid.lreader.core.model.playback.ReaderState
import com.github.maplesukid.lreader.core.session.PlaybackSession
import com.github.maplesukid.lreader.core.session.ReaderSession
import com.github.maplesukid.lreader.core.tts.AndroidSystemVoiceProvider
import com.github.maplesukid.lreader.core.tts.AndroidTtsEngineFactory
import com.github.maplesukid.lreader.core.tts.AndroidTtsPackManager
import com.github.maplesukid.lreader.core.update.AndroidUpdateController
import com.github.maplesukid.lreader.core.update.api.AppVersion
import com.github.maplesukid.lreader.core.usecase.AddAnnotationUseCase
import com.github.maplesukid.lreader.core.usecase.AddBookmarkUseCase
import com.github.maplesukid.lreader.core.usecase.BuildAudioSignatureUseCase
import com.github.maplesukid.lreader.core.usecase.CancelImportUseCase
import com.github.maplesukid.lreader.core.usecase.CommitImportUseCase
import com.github.maplesukid.lreader.core.usecase.DeleteAnnotationUseCase
import com.github.maplesukid.lreader.core.usecase.DeleteBookmarkUseCase
import com.github.maplesukid.lreader.core.usecase.DeleteReplaceRuleUseCase
import com.github.maplesukid.lreader.core.usecase.LoadChapterUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveAnnotationsUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveBookmarksUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveChaptersUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveReaderAppearanceUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveReadingStatsUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveReplaceRulesUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveSettingsUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveShelfUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveThemeUseCase
import com.github.maplesukid.lreader.core.usecase.OpenBookUseCase
import com.github.maplesukid.lreader.core.usecase.PreviewImportUseCase
import com.github.maplesukid.lreader.core.usecase.RecordListeningSecondsUseCase
import com.github.maplesukid.lreader.core.usecase.RecordReadingSecondsUseCase
import com.github.maplesukid.lreader.core.usecase.LoadBookCoverUseCase
import com.github.maplesukid.lreader.core.usecase.SaveBookCoverUseCase
import com.github.maplesukid.lreader.core.usecase.DeleteBookCoverUseCase
import com.github.maplesukid.lreader.core.usecase.RestoreProgressUseCase
import com.github.maplesukid.lreader.core.usecase.SaveListeningProgressUseCase
import com.github.maplesukid.lreader.core.usecase.SaveReadingProgressUseCase
import com.github.maplesukid.lreader.core.usecase.SaveReplaceRuleUseCase
import com.github.maplesukid.lreader.core.usecase.SearchBookUseCase
import com.github.maplesukid.lreader.core.usecase.SettingsCommands
import com.github.maplesukid.lreader.service.PlaybackService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 组合根：唯一把端口绑定到实现的地方。
 * 其余模块只通过接口引用这里构造出来的对象，不允许自己 new 实现。
 */
class AppGraph(context: Context) {

    private val appContext = context.applicationContext
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val data = DataGraphFactory.create(appContext)

    val diagnostics = DiagnosticSink { event: DiagnosticEvent -> logDiagnostic(event) }

    val appVersion = AppVersion(
        name = com.github.maplesukid.lreader.BuildConfig.VERSION_NAME,
        code = com.github.maplesukid.lreader.BuildConfig.VERSION_CODE.toLong(),
    )
    val update = AndroidUpdateController(appContext, appVersion, diagnostics = diagnostics)

    // ---- use cases ----
    val observeShelf = ObserveShelfUseCase(data.bookQueries)
    val observeChapters = ObserveChaptersUseCase(data.chapterQueries)
    val observeSettings = ObserveSettingsUseCase(data.settings)
    val observeAppearance = ObserveReaderAppearanceUseCase(data.settings)
    val observeTheme = ObserveThemeUseCase(data.settings)
    val settingsCommands = SettingsCommands(data.settings)
    val openBook = OpenBookUseCase(data.bookQueries, data.chapterQueries)
    val loadChapter = LoadChapterUseCase(data.bookQueries, data.chapterQueries, data.replaceRules)
    val saveReading = SaveReadingProgressUseCase(data.progress)
    val saveListening = SaveListeningProgressUseCase(data.progress)
    val restoreProgress = RestoreProgressUseCase(data.progress, data.bookQueries)
    val buildAudioSignature = BuildAudioSignatureUseCase(data.settings, data.replaceRules)
    val searchBook = SearchBookUseCase(data.bookQueries, data.replaceRules, data.search)
    val previewImport = PreviewImportUseCase()
    val commitImport = CommitImportUseCase(data.imports, data.searchIndex)
    val cancelImport = CancelImportUseCase(data.imports)
    val observeAnnotations = ObserveAnnotationsUseCase(data.annotations)
    val addAnnotation = AddAnnotationUseCase(data.annotations)
    val deleteAnnotation = DeleteAnnotationUseCase(data.annotations)
    val observeBookmarks = ObserveBookmarksUseCase(data.bookmarks)
    val addBookmark = AddBookmarkUseCase(data.bookmarks)
    val deleteBookmark = DeleteBookmarkUseCase(data.bookmarks)
    val observeReplaceRules = ObserveReplaceRulesUseCase(data.replaceRules)
    val observeReadingStats = ObserveReadingStatsUseCase(data.readingStats)
    val recordReadingSeconds = RecordReadingSecondsUseCase(data.readingStats)
    val recordListeningSeconds = RecordListeningSecondsUseCase(data.readingStats)
    val loadBookCover = LoadBookCoverUseCase(data.covers)
    val saveBookCover = SaveBookCoverUseCase(data.covers)
    val deleteBookCover = DeleteBookCoverUseCase(data.covers)
    val saveReplaceRule = SaveReplaceRuleUseCase(data.replaceRules)
    val deleteReplaceRule = DeleteReplaceRuleUseCase(data.replaceRules)

    // ---- sessions ----
    val readerSession = ReaderSession(loadChapter)

    val audioCache = AudioCache(appContext, data.audioMetadata)
    val player = HearBookPlayer(appContext)
    val sleepTimer = SleepTimer(
        scope = scope,
        deps = object : SleepTimer.Deps {
            override fun setPlayerVolume(volume: Float) = player.setVolume(volume)
            override fun pausePlayback() = player.pause()
            override fun reportStatus(text: String) = AppLog.info("SleepTimer", text)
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
        statusSink = { AppLog.info("播放", it) },
        listeningProvider = { data.settings.playback.value.backgroundPlay },
        replaceRulesProvider = { data.replaceRules.all() },
        ensureServiceCallback = { PlaybackService.start(appContext) },
        stopServiceCallback = { PlaybackService.stop(appContext) },
    )

    val playbackController = PlaybackController(scope, player, data.progress)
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
        playbackSession.setReopenChapterCallback { chapter, _, _ -> openForPlayback(chapter, null) }
        playbackSession.setGroupOnDiskResolver { chapter, group ->
            audioCache.existingGroups(playbackSession.bookId, chapter, playbackSession.signature).contains(group)
        }
        playbackSession.setGroupStartsResolver { chapter, group ->
            audioCache.readSentenceStarts(playbackSession.bookId, chapter, group, playbackSession.signature)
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

    /**
     * 阅读页打开一章后，把正文/组信息同步给播放会话。
     * 这段编排属于应用层，不放 UI，也不放 session（session 不依赖播放实现）。
     */
    fun bindPlaybackToChapter(state: ReaderState, summary: BookSummary?) {
        playbackSession.setChapter(state.chapter)
        playbackSession.setChapterContent(
            sentences = state.sentences,
            ranges = state.groups,
            groupSize = summary?.groupSize ?: 100,
            firstGroupSize = summary?.firstGroupSize ?: 50,
            prefetchAhead = data.settings.playback.value.prefetchAhead,
            poolChapters = data.settings.playback.value.poolChapters,
        )
    }

    fun requestChapterAudio(chapter: Int, startFromGroup: Int = 0) {
        playbackSession.requestChapter(
            chapter,
            com.github.maplesukid.lreader.core.audio.api.AudioPriority.HIGH,
            startFromGroup,
        )
    }

    /** 书籍摘要：打开书后供播放会话与页面共用，避免 UI 直接依赖 data 端口。 */
    suspend fun bookSummary(id: BookId): BookSummary? = data.bookQueries.book(id)?.summary

    private fun openForPlayback(chapter: Int, autoPlayGroup: Int?) {
        scope.launch {
            val id = BookId(playbackSession.bookId)
            if (!readerSession.open(id, chapter)) return@launch
            val summary = data.bookQueries.book(id)?.summary
            val state = readerSession.state.value ?: return@launch
            bindPlaybackToChapter(state, summary)
            requestChapterAudio(chapter, autoPlayGroup ?: 0)
            if (autoPlayGroup != null) playbackSession.playFromSentence(0)
        }
    }

    fun close() {
        runCatching { player.reset() }
        runCatching { data.close() }
    }

    private fun logDiagnostic(event: DiagnosticEvent) {
        val message = "${event.tag}: ${event.message}"
        when (event.level) {
            com.github.maplesukid.lreader.core.diagnostics.DiagnosticLevel.ERROR ->
                AppLog.error(event.tag, message, event.error)
            com.github.maplesukid.lreader.core.diagnostics.DiagnosticLevel.WARN ->
                AppLog.warn(event.tag, message)
            else -> AppLog.info(event.tag, message)
        }
    }
}
