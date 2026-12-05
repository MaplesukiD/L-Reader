package com.github.maplesukid.lreader.hearbook

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 听书/阅读的 UI 入口 ViewModel：只做转发，不存第二份状态。
 *
 * 状态本体仍在 HearBookSession（进程单例）与 ReadingSession 里，
 * 这里每个成员都是 1 行委托——UI 只认 ViewModel，不再直调单例：
 * 后续要把状态往 ViewModel 里搬（SavedStateHandle 持久化等），调用点不用再改。
 *
 * 类型（PlayState/OpenIntent/TaskState……）继续用 HearBookSession.* 原名，
 * 这里只转值与方法，不转类型。
 *
 * 拿不到 ViewModelStore 的地方（Application、MediaSessionService）继续直调
 * HearBookSession，那是同一份状态，只是少走一层转发。
 */
class HearBookViewModel(application: Application) : AndroidViewModel(application) {

    init {
        HearBookSession.init(application)
    }

    // ---------------- 状态（只读转发） ----------------

    val route: StateFlow<ReadingSession.ReaderRoute> get() = HearBookSession.route
    val book: StateFlow<BookMeta?> get() = HearBookSession.book
    val reader: StateFlow<HearBookSession.ReaderState?> get() = HearBookSession.reader
    val hearMode: StateFlow<Boolean> get() = HearBookSession.hearMode
    val bgPlay: StateFlow<Boolean> get() = HearBookSession.bgPlay
    val speed: StateFlow<Float> get() = HearBookSession.speed
    val play: StateFlow<HearBookSession.PlayState> get() = HearBookSession.play
    val playingChapter: StateFlow<Int> get() = HearBookSession.playingChapter
    val positionMs: StateFlow<Int> get() = HearBookSession.positionMs
    val curSentence: StateFlow<Int> get() = HearBookSession.curSentence
    val pageCountTick: StateFlow<Int> get() = HearBookSession.pageCountTick
    val tasks: StateFlow<Map<Int, HearBookSession.ChapterTask>> get() = HearBookSession.tasks
    val ready: StateFlow<Set<Int>> get() = HearBookSession.ready
    val status: StateFlow<String> get() = HearBookSession.status
    val sleepMinutes: StateFlow<Int> get() = HearBookSession.sleepMinutes
    val voice: StateFlow<HearBookSession.VoiceState> get() = HearBookSession.voice
    val voiceLabel: String get() = HearBookSession.voiceLabel
    val pageTurnRequests: MutableSharedFlow<Int> get() = HearBookSession.pageTurnRequests

    var pendingChapterTab: Int
        get() = HearBookSession.pendingChapterTab
        set(value) { HearBookSession.pendingChapterTab = value }

    var volumeKeysArmed: Boolean
        get() = HearBookSession.volumeKeysArmed
        set(value) { HearBookSession.volumeKeysArmed = value }

    fun anchorFor(chapter: Int): Int? = HearBookSession.anchorFor(chapter)
    fun voiceState(): Triple<String, Int, Int> = HearBookSession.voiceState()
    fun bumpPageCount() = HearBookSession.bumpPageCount()

    suspend fun readChapterForPrefetch(bookId: String, chapter: Int): HearChapter? =
        HearBookSession.readChapterForPrefetch(bookId, chapter)

    // ---------------- 意图（1 行转发） ----------------

    fun setHearMode(on: Boolean) = HearBookSession.setHearMode(on)
    fun setBgPlay(on: Boolean) = HearBookSession.setBgPlay(on)
    fun openBook(id: String) = HearBookSession.openBook(id)
    fun openBookChapter(id: String, chapter: Int) = HearBookSession.openBookChapter(id, chapter)
    fun playBookChapter(id: String, chapter: Int) = HearBookSession.playBookChapter(id, chapter)
    fun backToShelf() = HearBookSession.backToShelf()
    fun refreshBooksOnly() = HearBookSession.refreshBooksOnly()
    fun refreshChapters() = HearBookSession.refreshChapters()
    fun open(chapter: Int, intent: HearBookSession.OpenIntent) = HearBookSession.open(chapter, intent)
    fun openChapter(chapter: Int, autoPlayGroup: Int? = null, autoPlayOffsetMs: Int = 0) =
        HearBookSession.openChapter(chapter, autoPlayGroup, autoPlayOffsetMs)
    fun openChapterForReading(chapter: Int, atEnd: Boolean = false) =
        HearBookSession.openChapterForReading(chapter, atEnd)

    suspend fun jumpToOffset(chapter: Int, charOffset: Int, intent: HearBookSession.OpenIntent) =
        HearBookSession.jumpToOffset(chapter, charOffset, intent)

    suspend fun jumpTo(chapter: Int, sentence: Int, intent: HearBookSession.OpenIntent) =
        HearBookSession.jumpTo(chapter, sentence, intent)

    fun saveReadingPosition(chapter: Int, sentence: Int) =
        HearBookSession.saveReadingPosition(chapter, sentence)

    suspend fun switchScript(bookId: String, script: String) =
        HearBookSession.switchScript(bookId, script)

    fun closeReader() = HearBookSession.closeReader()
    fun playFromSentence(sentence: Int) = HearBookSession.playFromSentence(sentence)
    fun playFromGroup(group: Int, offsetMs: Int = 0) = HearBookSession.playFromGroup(group, offsetMs)
    fun resume() = HearBookSession.resume()
    fun pause() = HearBookSession.pause()
    fun togglePlayPause() = HearBookSession.togglePlayPause()
    fun nextChapter() = HearBookSession.nextChapter()
    fun prevChapter() = HearBookSession.prevChapter()
    fun seekTo(group: Int, offsetMs: Int) = HearBookSession.seekTo(group, offsetMs)
    fun seekGroup(group: Int) = HearBookSession.seekGroup(group)
    fun setSpeed(speed: Float) = HearBookSession.setSpeed(speed)
    fun stopAll() = HearBookSession.stopAll()
    fun setSleepTimer(minutes: Int) = HearBookSession.setSleepTimer(minutes)
    fun setVoice(model: String, voice: Int, dialog: Int) = HearBookSession.setVoice(model, voice, dialog)
    fun onAudioOptionChanged() = HearBookSession.onAudioOptionChanged()
    suspend fun quiesceAudioTasks() = HearBookSession.quiesceAudioTasks()
    fun clearAudioState() = HearBookSession.clearAudioState()
    fun batchChapters(indices: List<Int>) = HearBookSession.batchChapters(indices)
    fun cancelBatch() = HearBookSession.cancelBatch()
    fun panicStop() = HearBookSession.panicStop()
}
