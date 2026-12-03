package com.github.maplesukid.lreader.hearbook

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 阅读会话状态：当前书、当前章、分句/分组/段落、阅读模式。
 *
 * 只负责「读到哪」，不碰播放器、不碰音频生成。
 * [HearBookSession] 通过属性代理读写这里的字段，播放与任务层只读它。
 */
class ReadingSession {
    /** 页面路由：书架 / 目录 / 正文。底栏与二级页显隐只看它 */
    enum class Screen { Shelf, Catalog, Reader }

    private val _screen = MutableStateFlow(Screen.Shelf)

    /** 单一页面路由：书架 / 目录 / 加载中 / 正文。不再用 book==null/reader==null/openingChapter 四处拼 */
    sealed interface ReaderRoute {
        data object Shelf : ReaderRoute
        data class Catalog(val bookId: String) : ReaderRoute
        data class Loading(val bookId: String) : ReaderRoute
        data class Reading(val bookId: String, val chapter: Int) : ReaderRoute
    }

    private val _route = MutableStateFlow<ReaderRoute>(ReaderRoute.Shelf)
    val route: StateFlow<ReaderRoute> = _route

    fun setRoute(r: ReaderRoute) {
        _route.value = r
    }

    // ---- 开章代次：每次开章/换书+1，异步结果回来先校验，过期就丢弃 ----
    private var openGen = 0

    fun beginOpen(): Int = synchronized(this) { ++openGen }

    fun isCurrentOpen(gen: Int): Boolean = synchronized(this) { openGen == gen }

    fun currentOpen(): Int = synchronized(this) { openGen }

    // ---- 阅读锚点：绑定 bookId，换书后不会读到上一本的位置 ----
    @Volatile private var anchorBookId: String = ""
    @Volatile private var anchorChapter: Int = -1
    @Volatile private var anchorSentence: Int = 0

    fun setAnchor(bookId: String, chapter: Int, sentence: Int) {
        anchorBookId = bookId
        anchorChapter = chapter
        anchorSentence = sentence
    }

    fun anchorFor(bookId: String, chapter: Int): Int? =
        if (anchorBookId == bookId && anchorChapter == chapter) anchorSentence else null

    /** 句下标 -> 章内字符偏移：落盘用，O(1) */
    fun offsetOfSentence(sentence: Int): Int =
        curSentenceStarts.getOrElse(sentence) { 0 }

    fun clearAnchor() {
        anchorBookId = ""
        anchorChapter = -1
        anchorSentence = 0
    }
    val screen: StateFlow<Screen> = _screen

    fun setScreen(s: Screen) {
        _screen.value = s
    }

    val book = MutableStateFlow<BookMeta?>(null)
    val reader = MutableStateFlow<HearBookSession.ReaderState?>(null)
    val openingChapter = MutableStateFlow(false)

    @Volatile
    var bookId: String = ""

    @Volatile
    var curCh: Int = -1

    @Volatile
    var curSentences: List<String> = emptyList()

    @Volatile
    var curRanges: List<IntRange> = emptyList()

    @Volatile
    var curParagraphs: List<IntRange> = emptyList()

    @Volatile
    var curCharOffsets: List<IntArray> = emptyList()

    /** 当前章每句的句首字符偏移：落盘与恢复都靠它，不再每次重读整章 */
    @Volatile
    var curSentenceStarts: IntArray = IntArray(0)

    @Volatile
    var groupSize: Int = 400

    @Volatile
    var firstGroupSize: Int = 120

    /** 只读打开一章：解析分句/分组，不碰播放器 */
    suspend fun openChapterForReading(
        chapter: Int,
        atEnd: Boolean,
        bookId: String,
        /** 上次读到的章内字符偏移（权威定位）；0 = 章首 */
        savedOffset: Int,
        gen: Int,
        loadChapter: suspend (Int) -> HearChapter?,
        touch: suspend (Int) -> Unit,
    ) {
        openingChapter.value = true
        try {
            val ch = loadChapter(chapter) ?: return
            if (!isCurrentOpen(gen)) return
            val parsed = ChapterLoader.parse(ch.title, ch.content, firstGroupSize, groupSize)
            if (!isCurrentOpen(gen)) return
            touch(chapter)
            curCh = chapter
            curSentences = parsed.sentences
            curRanges = parsed.ranges
            curParagraphs = parsed.paragraphs
            curSentenceStarts = parsed.sentenceStarts
            setAnchor(bookId, chapter, ChapterLoader.sentenceIndexAt(parsed.sentenceStarts, savedOffset))
            reader.value = HearBookSession.ReaderState(chapter, ch.title, parsed.sentences, parsed.ranges, parsed.paragraphs, atEnd = atEnd)
            setScreen(Screen.Reader)
            setRoute(ReaderRoute.Reading(bookId, chapter))
        } finally {
            // 只有自己仍是当前代次时才关 loading，别把后一次开章的 loading 关掉
            if (isCurrentOpen(gen)) openingChapter.value = false
        }
    }

    /** 关闭正文回到目录 */
    fun closeReader() {
        openingChapter.value = false
        reader.value = null
        setScreen(Screen.Catalog)
    }

    /** 从目录回到正文：复用已解析的分句 */
    fun showReader(bookId: String, title: String) {
        if (curCh < 0) return
        openingChapter.value = false
        if (anchorFor(bookId, curCh) == null) setAnchor(bookId, curCh, 0)
        reader.value = HearBookSession.ReaderState(curCh, title, curSentences, curRanges, curParagraphs)
        setScreen(Screen.Reader)
    }

    /** 缓存没有分句时，从库里重新解析后重建正文 */
    fun setChapterContent(
        chapter: Int,
        title: String,
        sentences: List<String>,
        ranges: List<IntRange>,
        paragraphs: List<IntRange>,
        charOffsets: List<IntArray>,
        sentenceStarts: IntArray,
    ) {
        curCh = chapter
        curSentences = sentences
        curRanges = ranges
        curParagraphs = paragraphs
        curCharOffsets = charOffsets
        curSentenceStarts = sentenceStarts
        reader.value = HearBookSession.ReaderState(chapter, title, sentences, ranges, paragraphs)
        openingChapter.value = false
        setScreen(Screen.Reader)
    }

    /** 换书/关书：清掉章节级状态，书本身由调用方决定是否清 */
    fun resetChapter() {
        curCh = -1
        curSentences = emptyList()
        curRanges = emptyList()
        curParagraphs = emptyList()
        curCharOffsets = emptyList()
    }
}
