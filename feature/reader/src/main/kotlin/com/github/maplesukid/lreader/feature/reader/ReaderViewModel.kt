package com.github.maplesukid.lreader.feature.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.maplesukid.lreader.core.model.annotation.Annotation
import com.github.maplesukid.lreader.core.model.annotation.Bookmark
import com.github.maplesukid.lreader.core.model.annotation.TextRange
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.book.BookSummary
import com.github.maplesukid.lreader.core.model.chapter.ChapterSummary
import com.github.maplesukid.lreader.core.model.playback.ReaderState
import com.github.maplesukid.lreader.core.model.progress.ReadingPosition
import com.github.maplesukid.lreader.core.model.settings.ReaderAppearance
import com.github.maplesukid.lreader.core.session.ReaderSession
import com.github.maplesukid.lreader.core.text.RangeMath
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
import com.github.maplesukid.lreader.core.usecase.SettingsCommands
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ReaderUiState(
    val bookTitle: String = "",
    val chapterTitle: String = "",
    val sentences: List<String> = emptyList(),
    val paragraphs: List<IntRange> = emptyList(),
    val paragraphTexts: List<String> = emptyList(),
    val chapters: List<ChapterSummary> = emptyList(),
    val searchResults: List<SearchBookUseCase.Hit> = emptyList(),
    val bookmarks: List<Bookmark> = emptyList(),
    val annotations: List<Annotation> = emptyList(),
    val chapterIndex: Int = 0,
    val initialCharOffset: Int = 0,
    val appearance: ReaderAppearance = ReaderAppearance(),
    val selection: Selection? = null,
    val playing: Boolean = false,
    val speed: Float = 1f,
    val loading: Boolean = false,
    val error: String? = null,
) {
    /** 选区端点：段落下标 + 段内字符偏移。 */
    data class Selection(val start: RangeMath.Pos, val end: RangeMath.Pos)
}

/**
 * 阅读页状态：只做“会话快照 → 页面状态”的映射与用户动作分发。
 * 排版/分页/手势在 Composable 内，选区数学在 core:text，业务动作走 usecase。
 */
class ReaderViewModel(
    private val bookId: BookId,
    private val session: ReaderSession,
    private val saveReading: SaveReadingProgressUseCase,
    private val observeChapters: ObserveChaptersUseCase,
    private val openBook: OpenBookUseCase,
    private val restoreProgress: RestoreProgressUseCase,
    private val searchBook: SearchBookUseCase,
    private val observeBookmarksUseCase: ObserveBookmarksUseCase,
    private val addBookmarkUseCase: AddBookmarkUseCase,
    private val deleteBookmarkUseCase: DeleteBookmarkUseCase,
    private val observeAnnotationsUseCase: ObserveAnnotationsUseCase,
    private val addAnnotationUseCase: AddAnnotationUseCase,
    private val deleteAnnotationUseCase: DeleteAnnotationUseCase,
    appearance: Flow<ReaderAppearance>,
    private val settingsCommands: SettingsCommands,
    private val onChapterLoaded: (ReaderState, BookSummary?) -> Unit,
) : ViewModel() {

    private val _ui = MutableStateFlow(ReaderUiState())
    val ui: StateFlow<ReaderUiState> = _ui.asStateFlow()

    private var chapter = 0
    private var summary: BookSummary? = null
    private var lastSavedOffset = -1

    init {
        viewModelScope.launch {
            session.state.collect { state ->
                if (state == null) return@collect
                onChapterLoaded(state, summary)
                persistProgress(state)
                val paragraphs = state.paragraphs.ifEmpty { listOf(state.sentences.indices) }
                _ui.update {
                    it.copy(
                        chapterTitle = state.title,
                        chapterIndex = state.chapter,
                        initialCharOffset = state.charOffset,
                        sentences = state.sentences,
                        paragraphs = paragraphs,
                        paragraphTexts = paragraphs.map { range ->
                            range.mapNotNull { i -> state.sentences.getOrNull(i) }.joinToString("")
                        },
                        selection = null,
                    )
                }
            }
        }
        viewModelScope.launch {
            appearance.collect { value -> _ui.update { it.copy(appearance = value) } }
        }
        viewModelScope.launch {
            runCatching { openBook(bookId) }.getOrNull()?.let { opened ->
                summary = opened.book.summary
                _ui.update { it.copy(bookTitle = opened.book.summary.title, chapters = opened.chapters) }
            }
        }
        viewModelScope.launch {
            val restored = runCatching { restoreProgress(bookId) }.getOrNull()
            open(restored?.reading?.chapterIndex ?: 0, restored?.reading?.charOffset ?: 0)
        }
    }

    fun open(index: Int, charOffset: Int = 0) {
        chapter = index
        lastSavedOffset = -1
        _ui.update { it.copy(loading = true, error = null, selection = null) }
        viewModelScope.launch {
            val result = runCatching {
                withSummary()
                session.open(bookId, index, charOffset)
            }
            _ui.update {
                it.copy(
                    loading = false,
                    error = result.exceptionOrNull()?.message
                        ?: if (result.getOrDefault(false)) null else "无法打开章节",
                )
            }
            refreshSideData()
        }
    }

    private suspend fun withSummary() {
        if (summary != null) return
        summary = runCatching { openBook(bookId) }.getOrNull()?.book?.summary
    }

    /** 章内位置变化：写进度（偏移 / 句号 / 百分比一起写）。 */
    fun onPositionChanged(charOffset: Int) {
        val state = session.state.value ?: return
        if (charOffset == lastSavedOffset) return
        lastSavedOffset = charOffset
        session.updateOffset(charOffset)
        viewModelScope.launch { persistProgress(session.state.value ?: state) }
    }

    private suspend fun persistProgress(state: ReaderState) {
        runCatching {
            saveReading(
                ReadingPosition(bookId, state.chapter, state.charOffset),
                sentenceIndex = state.sentenceIndex,
                chapterPercent = state.chapterPercent,
                nowEpochMillis = System.currentTimeMillis(),
            )
        }
    }

    // ---- 选区 ----

    fun startSelection(pos: RangeMath.Pos) {
        val ui = _ui.value
        if (pos.paragraph !in ui.paragraphs.indices) return
        val (start, end) = RangeMath.sentenceSelectionAt(
            pos.paragraph,
            pos.char,
            ui.paragraphs,
            ui.sentences,
        )
        _ui.update { it.copy(selection = ReaderUiState.Selection(start, end)) }
    }

    fun dragSelection(isStart: Boolean, pos: RangeMath.Pos) {
        _ui.update { ui ->
            val current = ui.selection ?: return@update ui
            ui.copy(
                selection = if (isStart) current.copy(start = pos) else current.copy(end = pos),
            )
        }
    }

    fun clearSelection() = _ui.update { it.copy(selection = null) }

    fun selectAll() {
        val ui = _ui.value
        val lastPara = ui.paragraphs.lastIndex
        if (lastPara < 0) return
        val lastLen = ui.paragraphTexts.getOrElse(lastPara) { "" }.length
        val endOffset = (lastLen - 1).coerceAtLeast(0)
        _ui.update {
            it.copy(
                selection = ReaderUiState.Selection(
                    start = RangeMath.Pos(0, 0),
                    end = RangeMath.Pos(lastPara, endOffset),
                ),
            )
        }
    }

    /** 选区起点所在的句子下标（用于“从此句朗读”）。 */
    fun firstSelectedSentence(): Int? = selectionRange()?.startSentence

    /** 选区 → 持久化区间；无选区返回 null。 */
    fun selectionRange(): TextRange? {
        val ui = _ui.value
        val selection = ui.selection ?: return null
        return RangeMath.toSentenceRange(
            chapterIndex = ui.chapterIndex,
            start = selection.start,
            end = selection.end,
            paras = ui.paragraphs,
            sentences = ui.sentences,
        )
    }

    fun selectionText(): String {
        val ui = _ui.value
        val selection = ui.selection ?: return ""
        return RangeMath.posRangesInParas(selection.start, selection.end, ui.paragraphs, ui.sentences)
            .joinToString("\n") { (pi, range) ->
                ui.paragraphTexts.getOrElse(pi) { "" }
                    .substring(range.first.coerceAtLeast(0), range.last.coerceAtMost(ui.paragraphTexts.getOrElse(pi) { "" }.length) + 1)
            }
    }

    fun selectionCharCount(): Int {
        val ui = _ui.value
        val selection = ui.selection ?: return 0
        return RangeMath.posRangesInParas(selection.start, selection.end, ui.paragraphs, ui.sentences)
            .sumOf { (_, range) -> range.last - range.first + 1 }
    }

    fun underlineSelection() {
        val range = selectionRange() ?: return
        val text = selectionText()
        viewModelScope.launch {
            runCatching { addAnnotationUseCase(bookId, Annotation(range = range, text = text)) }
            clearSelection()
            refreshSideData()
        }
    }

    fun bookmarkSelection() {
        val ui = _ui.value
        val range = selectionRange()
        val sentence = range?.startSentence ?: return
        val state = session.state.value ?: return
        val charOffset = state.sentenceStarts.getOrElse(sentence) { state.charOffset }
        val snippet = ui.sentences.getOrElse(sentence) { ui.chapterTitle }
        viewModelScope.launch {
            runCatching {
                addBookmarkUseCase(
                    bookId,
                    Bookmark(chapterIndex = ui.chapterIndex, charOffset = charOffset, snippet = snippet),
                )
            }
            clearSelection()
            refreshSideData()
        }
    }

    fun removeAnnotation(id: Long) {
        viewModelScope.launch {
            runCatching { deleteAnnotationUseCase(id) }
            refreshSideData()
        }
    }

    fun removeBookmark(id: Long) {
        viewModelScope.launch {
            runCatching { deleteBookmarkUseCase(id) }
            refreshSideData()
        }
    }

    fun search(query: String) {
        if (query.isBlank()) {
            _ui.update { it.copy(searchResults = emptyList()) }
            return
        }
        viewModelScope.launch {
            val hits = runCatching { searchBook.hits(bookId, query) }.getOrDefault(emptyList())
            _ui.update { it.copy(searchResults = hits) }
        }
    }

    // ---- 抽屉里的快捷设置 ----

    fun setFontSize(value: Int) {
        viewModelScope.launch { settingsCommands.setFontSize(value) }
    }

    fun setLineHeight(value: Int) {
        viewModelScope.launch { settingsCommands.setLineHeight(value) }
    }

    fun setParagraphGap(value: Int) {
        viewModelScope.launch { settingsCommands.setParagraphGap(value) }
    }

    fun setPageMode(value: Int) {
        viewModelScope.launch { settingsCommands.setPageMode(value) }
    }

    fun setReadMode(value: Int) {
        viewModelScope.launch { settingsCommands.setReadMode(value) }
    }

    fun setThemeIndex(value: Int) {
        viewModelScope.launch { settingsCommands.setThemeIndex(value) }
    }

    fun setBrightness(value: Int) {
        viewModelScope.launch { settingsCommands.setBrightness(value) }
    }

    fun setOrientation(value: Int) {
        viewModelScope.launch { settingsCommands.setOrientation(value) }
    }

    fun setFullscreen(value: Boolean) {
        viewModelScope.launch { settingsCommands.setFullscreen(value) }
    }

    fun setVolumeKeys(value: Boolean) {
        viewModelScope.launch { settingsCommands.setVolumeKeys(value) }
    }

    fun previousChapter() {
        if (chapter > 0) open(chapter - 1)
    }

    fun nextChapter() = open(chapter + 1)

    private fun refreshSideData() {
        viewModelScope.launch {
            val chapterIndex = _ui.value.chapterIndex
            val bookmarks = runCatching { observeBookmarksUseCase(bookId) }.getOrDefault(emptyList())
            val annotations = runCatching { observeAnnotationsUseCase(bookId, chapterIndex) }
                .getOrDefault(emptyList())
            _ui.update { it.copy(bookmarks = bookmarks, annotations = annotations) }
        }
    }

    fun close() {
        session.close()
    }

    override fun onCleared() {
        session.close()
    }
}
