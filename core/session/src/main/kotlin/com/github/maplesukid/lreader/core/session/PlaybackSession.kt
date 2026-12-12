package com.github.maplesukid.lreader.core.session

import com.github.maplesukid.lreader.core.audio.api.AudioCoordinator
import com.github.maplesukid.lreader.core.audio.api.AudioGenerationCoordinator
import com.github.maplesukid.lreader.core.audio.api.AudioGenerationHost
import com.github.maplesukid.lreader.core.audio.api.AudioPriority
import com.github.maplesukid.lreader.core.audio.api.PlaybackControlHost
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.playback.ChapterTask
import com.github.maplesukid.lreader.core.model.playback.PlayState
import com.github.maplesukid.lreader.core.model.settings.ReplaceRule
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Long-lived playback state and the host contract consumed by core:audio.
 * It does not import core:audio; the app wires the audio implementation to it.
 */
class PlaybackSession(
    private val statusSink: (String) -> Unit = {},
    private val ensureServiceCallback: () -> Unit = {},
    private val chapterFinished: (Int) -> Unit = {},
    private val listeningProvider: () -> Boolean = { true },
    private val replaceRulesProvider: suspend () -> List<ReplaceRule> = { emptyList() },
    audio: AudioCoordinator? = null,
    generation: AudioGenerationCoordinator? = null,
    private val stopServiceCallback: () -> Unit = {},
    private val speedChanged: (Float) -> Unit = {},
    private val openChapter: (Int, Int?) -> Unit = { _, _ -> },
    private val reopenChapter: (Int, Int, Int) -> Unit = { _, _, _ -> },
    private val groupOnDisk: (Int, Int) -> Boolean = { _, _ -> false },
    private val groupStarts: (Int, Int) -> IntArray? = { _, _ -> null },
    private val modelMissing: () -> Boolean = { false },
    private val disarmSleepCallback: () -> Unit = {},
) : AudioGenerationHost, PlaybackControlHost {

    private var audio: AudioCoordinator? = audio
    private var generation: AudioGenerationCoordinator? = generation
    private var groupOnDiskResolver: (Int, Int) -> Boolean = groupOnDisk
    private var groupStartsResolver: (Int, Int) -> IntArray? = groupStarts
    private var openChapterCallback: (Int, Int?) -> Unit = openChapter
    private var disarmSleepAction: () -> Unit = disarmSleepCallback
    private var chapterFinishedAction: (Int) -> Unit = chapterFinished
    private var reopenChapterCallback: (Int, Int, Int) -> Unit = reopenChapter

    fun setDisarmSleepAction(action: () -> Unit) {
        disarmSleepAction = action
    }

    fun setChapterFinishedAction(action: (Int) -> Unit) {
        chapterFinishedAction = action
    }

    fun setOpenChapterCallback(callback: (Int, Int?) -> Unit) {
        openChapterCallback = callback
    }

    fun setReopenChapterCallback(callback: (Int, Int, Int) -> Unit) {
        reopenChapterCallback = callback
    }

    fun setGroupOnDiskResolver(resolver: (Int, Int) -> Boolean) {
        groupOnDiskResolver = resolver
    }

    fun setGroupStartsResolver(resolver: (Int, Int) -> IntArray?) {
        groupStartsResolver = resolver
    }

    fun attachCoordinators(audio: AudioCoordinator?, generation: AudioGenerationCoordinator?) {
        this.audio = audio
        this.generation = generation
    }

    private val _play = MutableStateFlow(PlayState())
    val play: StateFlow<PlayState> get() = audio?.play ?: _play.asStateFlow()

    val tasks: StateFlow<Map<Int, ChapterTask>> get() = audio?.tasks ?: emptyTasks
    val positionMs: StateFlow<Int> get() = audio?.positionMs ?: zeroPosition
    val currentSentence: StateFlow<Int> get() = audio?.currentSentence ?: zeroSentence
    val readyChapters: StateFlow<Set<Int>> get() = generation?.ready ?: emptyReady

    fun isChapterReady(chapter: Int): Boolean = readyChapters.value.contains(chapter)

    private val emptyTasks = MutableStateFlow<Map<Int, ChapterTask>>(emptyMap()).asStateFlow()
    private val zeroPosition = MutableStateFlow(0).asStateFlow()
    private val zeroSentence = MutableStateFlow(0).asStateFlow()
    private val emptyReady = MutableStateFlow<Set<Int>>(emptySet()).asStateFlow()

    private var boundBookId: String = ""
    private var boundChapter: Int = -1
    private var boundSignature: String = ""
    private var boundChapterCount: Int = 0
    private var engineReadyValue: Boolean = false
    private var groupSizeValue: Int = 100
    private var firstGroupSizeValue: Int = 50
    private var sentencesValue: List<String> = emptyList()
    private var rangesValue: List<IntRange> = emptyList()
    private var prefetchAheadValue: Int = 5
    private var poolChaptersValue: Int = 20
    private var durationsValue: List<Int> = emptyList()
    private var charOffsetsValue: List<IntArray> = emptyList()

    override val bookId: String get() = boundBookId
    override val chapter: Int get() = boundChapter
    override val signature: String get() = boundSignature
    override val chapterCount: Int get() = boundChapterCount
    override val engineReady: Boolean get() = engineReadyValue
    override val listening: Boolean get() = listeningProvider()
    override val groupSize: Int get() = groupSizeValue
    override val firstGroupSize: Int get() = firstGroupSizeValue
    override val currentSentences: List<String> get() = sentencesValue
    override val currentRanges: List<IntRange> get() = rangesValue
    override val prefetchAhead: Int get() = prefetchAheadValue
    override val poolChapters: Int get() = poolChaptersValue
    override val currentChapter: Int get() = boundChapter
    override val bookChapterCount: Int get() = boundChapterCount
    override val currentDurations: List<Int> get() = durationsValue
    override val currentCharOffsets: List<IntArray> get() = charOffsetsValue

    fun bind(bookId: BookId, chapter: Int, signature: String, chapterCount: Int) {
        boundBookId = bookId.value
        boundChapter = chapter
        boundSignature = signature
        boundChapterCount = chapterCount
        _play.update {
            it.copy(chapter = chapter, phase = com.github.maplesukid.lreader.core.model.playback.PlaybackPhase.IDLE)
        }
    }

    fun setEngineReady(ready: Boolean) {
        engineReadyValue = ready
    }

    fun setChapter(index: Int) {
        boundChapter = index
        _play.update { it.copy(chapter = index) }
    }

    fun setChapterContent(
        sentences: List<String>,
        ranges: List<IntRange>,
        groupSize: Int,
        firstGroupSize: Int,
        prefetchAhead: Int,
        poolChapters: Int,
    ) {
        sentencesValue = sentences
        rangesValue = ranges
        groupSizeValue = groupSize
        firstGroupSizeValue = firstGroupSize
        prefetchAheadValue = prefetchAhead
        poolChaptersValue = poolChapters
    }

    fun setPlaybackMetrics(durations: List<Int>, charOffsets: List<IntArray>) {
        durationsValue = durations
        charOffsetsValue = charOffsets
    }

    override suspend fun replaceRules(): List<ReplaceRule> = replaceRulesProvider()

    override fun onSpeedChanged(speed: Float) = speedChanged(speed)

    override fun openChapterAt(chapter: Int, autoPlayGroup: Int?) = openChapterCallback(chapter, autoPlayGroup)

    override fun reopenChapterAt(chapter: Int, autoPlayGroup: Int, offsetMs: Int) =
        reopenChapterCallback(chapter, autoPlayGroup, offsetMs)

    override fun jumpStartInCurrentChapter(group: Int) {
        audio?.seekToGroup(group, 0)
    }

    override fun hasGroupOnDisk(chapter: Int, group: Int): Boolean = groupOnDiskResolver(chapter, group)

    override fun scanGroupStarts(chapter: Int, group: Int): IntArray? = groupStartsResolver(chapter, group)

    override fun requestChapter(chapter: Int, priority: AudioPriority, startFromGroup: Int) {
        generation?.request(chapter, priority, startFromGroup)
    }

    override fun invalidateWorkers() {
        generation?.invalidate()
    }

    override fun ensureService() = ensureServiceCallback()

    override fun stopService() = stopServiceCallback()

    override fun setSpeedValue(speed: Float) {
        audio?.setSpeed(speed)
    }

    override fun disarmSleep() = disarmSleepAction()

    override fun isModelMissing(): Boolean = modelMissing()

    fun update(transform: (PlayState) -> PlayState) {
        _play.update(transform)
    }

    fun togglePlayPause() {
        audio?.togglePlayPause()
    }

    fun requestChapter(chapter: Int, startFromGroup: Int = 0) {
        generation?.request(chapter, AudioPriority.HIGH, startFromGroup)
    }

    fun playFromSentence(sentence: Int) {
        audio?.playFromSentence(sentence)
    }

    fun nextChapter() {
        audio?.nextChapter()
    }

    fun previousChapter() {
        audio?.previousChapter()
    }

    fun seekToGroup(group: Int, offsetMs: Int = 0) {
        audio?.seekToGroup(group, offsetMs)
    }

    fun setSpeed(speed: Float) {
        audio?.setSpeed(speed)
    }

    fun stopAll() {
        audio?.stopAll()
    }

    fun requestBatch(chapters: List<Int>) {
        generation?.requestBatch(chapters)
    }

    override fun reportStatus(text: String) = statusSink(text)

    override fun ensurePlaybackService() = ensureServiceCallback()

    override fun onChapterFinished(chapter: Int) = chapterFinishedAction(chapter)
}
