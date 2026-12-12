package com.github.maplesukid.lreader.core.model.playback

enum class TaskState { QUEUED, RUNNING, READY, FAILED }

enum class PlaybackPhase { IDLE, PREPARING, PLAYING, PAUSED, WAITING_AUDIO, ENDED }

data class ChapterTask(
    val chapter: Int,
    val done: Int,
    val total: Int,
    val state: TaskState,
    val error: String? = null,
)

data class ReaderState(
    val chapter: Int,
    val title: String,
    val sentences: List<String>,
    val groups: List<IntRange>,
    val paragraphs: List<IntRange> = emptyList(),
    val charOffset: Int = 0,
    val atEnd: Boolean = false,
    /** 本章正文字符数，用于阅读进度百分比（不参与定位）。 */
    val sourceLength: Int = 0,
    /** 句首绝对字符偏移，用于 charOffset → 句号换算。 */
    val sentenceStarts: List<Int> = emptyList(),
) {
    /** 当前字符偏移落在第几句；空正文返回 0。 */
    val sentenceIndex: Int
        get() {
            if (sentenceStarts.isEmpty()) return 0
            val index = sentenceStarts.binarySearch(charOffset)
            return if (index >= 0) index else (-index - 2).coerceIn(0, sentenceStarts.lastIndex)
        }

    /** 章内进度 0f..1f；无正文时为 0f。 */
    val chapterPercent: Float
        get() = if (sourceLength <= 0) 0f else (charOffset.toFloat() / sourceLength).coerceIn(0f, 1f)
}

data class PlayState(
    val chapter: Int = -1,
    val phase: PlaybackPhase = PlaybackPhase.IDLE,
    val curGroup: Int = 0,
    val readyGroups: Int = 0,
    val generated: Int = 0,
    val playBase: Int = 0,
    val totalGroups: Int = 0,
    val groupBaseMs: Int = 0,
    val knownMs: Int = 0,
) {
    val playing: Boolean get() = phase == PlaybackPhase.PLAYING
    val preparing: Boolean
        get() = phase == PlaybackPhase.PREPARING || phase == PlaybackPhase.WAITING_AUDIO
}
