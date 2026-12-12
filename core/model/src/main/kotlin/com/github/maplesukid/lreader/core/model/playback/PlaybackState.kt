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
)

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
