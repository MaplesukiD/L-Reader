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

    /** 换书/关书：清掉章节级状态，书本身由调用方决定是否清 */
    fun resetChapter() {
        curCh = -1
        curSentences = emptyList()
        curRanges = emptyList()
        curParagraphs = emptyList()
        curCharOffsets = emptyList()
    }
}
