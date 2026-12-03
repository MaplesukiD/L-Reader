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

    @Volatile
    var groupSize: Int = 400

    @Volatile
    var firstGroupSize: Int = 120

    /** 只读打开一章：解析分句/分组，不碰播放器 */
    suspend fun openChapterForReading(
        chapter: Int,
        atEnd: Boolean,
        loadChapter: suspend (Int) -> HearChapter?,
        touch: suspend (Int) -> Unit,
    ) {
        openingChapter.value = true
        try {
            val ch = loadChapter(chapter) ?: return
            val (sents, paras) = TxtParser.splitByParagraph(ch.content)
            val ranges = TxtParser.groupSentencesAdaptive(sents, firstGroupSize, groupSize)
            touch(chapter)
            curCh = chapter
            curSentences = sents
            curRanges = ranges
            curParagraphs = paras
            reader.value = HearBookSession.ReaderState(chapter, ch.title, sents, ranges, paras, atEnd = atEnd)
            setScreen(Screen.Reader)
        } finally {
            openingChapter.value = false
        }
    }

    /** 关闭正文回到目录 */
    fun closeReader() {
        openingChapter.value = false
        reader.value = null
        setScreen(Screen.Catalog)
    }

    /** 从目录回到正文：复用已解析的分句 */
    fun showReader(title: String) {
        if (curCh < 0) return
        openingChapter.value = false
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
    ) {
        curCh = chapter
        curSentences = sentences
        curRanges = ranges
        curParagraphs = paragraphs
        curCharOffsets = charOffsets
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
