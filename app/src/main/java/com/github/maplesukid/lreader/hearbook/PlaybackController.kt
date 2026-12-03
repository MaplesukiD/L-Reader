package com.github.maplesukid.lreader.hearbook

import androidx.media3.common.MediaMetadata
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.StateFlow

/**
 * 播放状态与播放器持有的唯一位置（A-1 拆分的第 1 步：先把状态搬出来）。
 *
 * 之前 `_play` 和 playBase / loadedCount / readyGroups / generatedCount /
 * pendingSeek / waitingNext / curDurations / curMediaMeta 散在 HearBookSession
 * 的字段列表里，合成线程、播放器回调、界面各改各的，很难看出谁在什么时机写。
 *
 * 现在这些状态只在这里定义，Session 通过属性代理读写，行为保持不变；
 * 下一步才把 play/pause/seek 这些**方法**也搬进来。
 */
class PlaybackController {

    val state: MutableStateFlow<HearBookSession.PlayState> =
        MutableStateFlow(HearBookSession.PlayState())

    val play: StateFlow<HearBookSession.PlayState> = state

    /** 播放列表第 0 项对应的组号（跳段播放时前面的组不进列表） */
    @Volatile var base: Int = 0

    /** 播放列表里从 base 起连续可播的组数 */
    @Volatile var loaded: Int = 0

    /** 本章实际已生成的文件数（UI 进度用） */
    @Volatile var generated: Int = 0

    /** 已就绪到第几组（不含） */
    @Volatile var ready: Int = 0

    /** 待定位：(组, 组内偏移毫秒)。合成还没到位时先记下，好了再跳过去 */
    @Volatile var pendingSeek: Pair<Int, Int>? = null

    /** 等下一章音频就绪后自动连播 */
    @Volatile var waitingNext: Boolean = false

    /** 每组时长（ms），索引与组号对齐 */
    @Volatile var durations: List<Int> = emptyList()

    /** 本章锁屏/通知栏元数据：书 · 章，封面走 book/cover.jpg */
    @Volatile var mediaMeta: MediaMetadata? = null

    fun update(block: (HearBookSession.PlayState) -> HearBookSession.PlayState) {
        state.update(block)
    }
}
