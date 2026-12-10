package com.github.maplesukid.lreader.hearbook.session

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import com.github.maplesukid.lreader.hearbook.data.BookMeta
import com.github.maplesukid.lreader.hearbook.data.ChapterContent
import com.github.maplesukid.lreader.hearbook.data.ChapterLoader
import com.github.maplesukid.lreader.hearbook.audio.HearBookTts
import com.github.maplesukid.lreader.hearbook.data.HearChapter
import com.github.maplesukid.lreader.hearbook.data.ReplaceRule
import com.github.maplesukid.lreader.hearbook.reader.sentenceIndexAt

/**
 * 阅读会话状态：当前书、当前章、分句/分组/段落、阅读模式。
 *
 * 只负责「读到哪」，不碰播放器、不碰音频生成。
 * [HearBookSession] 通过属性代理读写这里的字段，播放与任务层只读它。
 */
class ReadingSession {
    /** 单一页面路由：书架 / 目录 / 加载中 / 正文。
     * 全工程只有这一个"在哪一屏"的状态（之前和 Screen 双轨并存，已合并）。
     * 底栏显隐、二级页、返回键、加载占位只看它，
     * 不再拼 book==null/reader==null，也不再另维护一套 enum。 */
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

    /** 分章缓存各章句首字符偏移（最多保留 6 章），防止滚动跨章后用上一章的句表折算新章偏移 */
    private val sentenceStartsByChapter = object : LinkedHashMap<Int, IntArray>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, IntArray>?): Boolean = size > 6
    }

    /** 句下标 -> 章内字符偏移：落盘用，O(1) */
    fun offsetOfSentence(sentence: Int): Int =
        offsetOfSentenceIn(curCh, sentence) ?: curSentenceStarts.getOrElse(sentence) { 0 }

    /** 按指定章号查找句首字符偏移；该章未缓存时返回 null，由调用方按章正文解析兜底 */
    fun offsetOfSentenceIn(chapter: Int, sentence: Int): Int? = synchronized(sentenceStartsByChapter) {
        sentenceStartsByChapter[chapter]?.getOrElse(sentence) { 0 }
    }

    /** 为无缝连续章节流登记已解析章节的句首偏移 */
    fun registerChapterSentences(chapter: Int, sentences: List<String>) {
        if (chapter < 0 || sentences.isEmpty()) return
        val starts = IntArray(sentences.size)
        var acc = 0
        for (i in sentences.indices) {
            starts[i] = acc
            acc += sentences[i].length
        }
        synchronized(sentenceStartsByChapter) {
            sentenceStartsByChapter[chapter] = starts
        }
    }

    /** 章内字符偏移 -> 句下标：进度条跨章跳回用 */
    fun sentenceIndexAt(offset: Int): Int =
        ChapterLoader.sentenceIndexAt(curSentenceStarts, offset)

    fun clearAnchor() {
        anchorBookId = ""
        anchorChapter = -1
        anchorSentence = 0
    }

    val book = MutableStateFlow<BookMeta?>(null)
    val reader = MutableStateFlow<HearBookSession.ReaderState?>(null)
    @Volatile
    var bookId: String = ""

    @Volatile
    var curCh: Int = -1

    private val _content = MutableStateFlow<ChapterContent?>(null)

    /** 当前章正文（不可变快照）：换章整体替换，不再五个字段各改各的 */
    val content: StateFlow<ChapterContent?> = _content

    fun setContent(chapter: Int, c: ChapterContent?) {
        curCh = chapter
        _content.value = c
        synchronized(sentenceStartsByChapter) {
            if (chapter >= 0 && c != null) {
                sentenceStartsByChapter[chapter] = c.sentenceStarts
            } else if (chapter < 0 && c == null) {
                sentenceStartsByChapter.clear()
            }
        }
    }

    val curSentences: List<String> get() = _content.value?.sentences ?: emptyList()
    val curRanges: List<IntRange> get() = _content.value?.ranges ?: emptyList()
    val curParagraphs: List<IntRange> get() = _content.value?.paragraphs ?: emptyList()
    val curCharOffsets: List<IntArray> get() = _content.value?.charOffsets ?: emptyList()
    /** 当前章每句的句首字符偏移：落盘与恢复都靠它，不再每次重读整章 */
    val curSentenceStarts: IntArray get() = _content.value?.sentenceStarts ?: IntArray(0)

    @Volatile
    var groupSize: Int = 140

    @Volatile
    var firstGroupSize: Int = HearBookTts.DEFAULT_FIRST_GROUP_SIZE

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
        rules: List<ReplaceRule> = emptyList(),
    ) {
        val ch = loadChapter(chapter) ?: return
        if (!isCurrentOpen(gen)) return
        val parsed = ChapterLoader.parse(ch.title, ch.content, firstGroupSize, groupSize, rules)
        if (!isCurrentOpen(gen)) return
        touch(chapter)
        setContent(chapter, parsed)
        setAnchor(bookId, chapter, ChapterLoader.sentenceIndexAt(parsed.sentenceStarts, savedOffset))
        reader.value = HearBookSession.ReaderState(chapter, ch.title, parsed.sentences, parsed.ranges, parsed.paragraphs, atEnd = atEnd)
        setRoute(ReaderRoute.Reading(bookId, chapter))
    }

    /** 关闭正文回到目录（路由由调用方按书设置，这里只清正文） */
    fun closeReader() {
        reader.value = null
    }

    /**
     * 无缝续读跨章：正文已经在 Pane 的连续章节流里，只更新当前章/锚点，
     * 不重载正文（不断流、不跳动）。进度落盘由调用方照常用 save 方法做。
     */
    fun setChapterWithoutReload(bookId: String, chapter: Int, sentence: Int = 0) {
        curCh = chapter
        setAnchor(bookId, chapter, sentence)
    }

    /** 换书/关书：清掉章节级状态，书本身由调用方决定是否清 */
    fun resetChapter() {
        setContent(-1, null)
    }
}
