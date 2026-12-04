package com.github.maplesukid.lreader.hearbook

import androidx.media3.common.MediaMetadata
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * 播放状态与播放器相关的可变字段集中在这里。
 *
 * 放进来的都是"状态分发"（player 回调 / 合成回调 → StateFlow 写值），
 * 不碰开书/开章/合成调度这些编排逻辑：
 * 播放列表从哪一组开始、下一章是什么，都由调用方（HearBookSession）决定，
 * 这里只负责把给定的值算好、写进流里。
 *
 * [PlaybackSnapshot] 是调用时的一次性快照：controller 不持有书/章/音频元数据，
 * 需要时由调用方传进来，避免在这里再镜像一份 Session 状态。
 */
class PlaybackController {

    // PlaybackPhase / PlayState / TaskState / ChapterTask 仍定义在 HearBookSession
    //（UI 大量引用 HearBookSession.X，全搬要改一堆调用点，收益为负）。
    // 这里只搬状态容器与分发函数，类型继续引用 Session 那一份。

    /**
     * publishPlay 需要的只读快照：调用时刻的章号、播放列表基址、
     * 每组时长、每组内字数前缀和、分组区间。
     */
    data class PlaybackSnapshot(
        val chapter: Int,
        val playBase: Int,
        val durations: List<Int>,
        val charOffsets: List<IntArray>,
        val ranges: List<IntRange>,
        val sampledStarts: Map<Int, IntArray> = emptyMap(),
    )

    val state: MutableStateFlow<HearBookSession.PlayState> =
        MutableStateFlow(HearBookSession.PlayState())

    val play: StateFlow<HearBookSession.PlayState> = state

    fun update(block: (HearBookSession.PlayState) -> HearBookSession.PlayState) {
        state.update(block)
    }

    /** 播放列表第 0 项对应的组号（跳段播放时前面的组不进列表） */
    @Volatile var base: Int = 0

    /** 播放列表里从 base 起连续可播的组数 */
    @Volatile var loaded: Int = 0

    /** 本章实际已生成的文件数（UI 进度用） */
    @Volatile var generated: Int = 0

    /** 已就绪到第几组（不含） */
    @Volatile var ready: Int = 0

    /** 待定位：(组, 组内毫秒)。合成还没到位时先记下，好了再跳过去 */
    @Volatile var pendingSeek: Pair<Int, Int>? = null

    /** 等下一章音频就绪后自动连播 */
    @Volatile var waitingNext: Boolean = false

    /** 每组时长（ms），索引与组号对齐 */
    @Volatile var durations: List<Int> = emptyList()

    /**
     * 每组每句起始毫秒采样表（组号 → 起点数组，长度 = 该组句数），对不上就没条目。
     * 开章后后台从组 wav 能量包络里量出来；没量出来之前高亮走线性插值。
     * 整章合并播也不影响：合并只是换了条目组织，组音频文件还是同一批。
     */
    @Volatile var sampledStarts: Map<Int, IntArray> = emptyMap()

    /** 本章锁屏/通知栏元数据：书 · 章，封面走 book/cover.jpg */
    @Volatile var mediaMeta: MediaMetadata? = null

    /** 各章生成任务：目录页/音频管理页订阅 */
    private val _tasks = MutableStateFlow<Map<Int, HearBookSession.ChapterTask>>(emptyMap())
    val tasks: StateFlow<Map<Int, HearBookSession.ChapterTask>> = _tasks

    /** 播放位置（组内毫秒）：4 次/秒连续变化，只有进度条/时间文字订阅它 */
    private val _positionMs = MutableStateFlow(0)
    val positionMs: StateFlow<Int> = _positionMs

    fun clearTasks() {
        _tasks.value = emptyMap()
    }

    /** 没开始生成的先标成排队中（已完成的不要动它的 done/total） */
    fun ensureQueued(chapter: Int) {
        if (_tasks.value[chapter]?.state != HearBookSession.TaskState.READY) {
            _tasks.update { m ->
                m + (chapter to (m[chapter] ?: HearBookSession.ChapterTask(chapter, 0, 0, HearBookSession.TaskState.QUEUED))
                    .copy(state = HearBookSession.TaskState.QUEUED))
            }
        }
    }

    /** 池淘汰后：只保留仍 READY 且仍在已完成集合里的章 */
    fun retainReady(alive: Set<Int>) {
        _tasks.update { m ->
            m.filterValues { it.state != HearBookSession.TaskState.READY || it.chapter in alive }
        }
    }

    /** 停止后：任务表只留已完成的（进行中的全部作废） */
    fun retainOnlyReady() {
        _tasks.update { m -> m.filterValues { it.state == HearBookSession.TaskState.READY } }
    }

    /**
     * 播放态分发：位置Tick只走 [positionMs]；
     * 组/句/播放态等结构变化才写 [state]，且内容没变不发射（StateFlow 按 equals 去重）。
     */
    fun publishPlay(mediaIndex: Int, pos: Int, playing: Boolean, snap: PlaybackSnapshot) {
        val st = state.value
        if (st.chapter != snap.chapter || snap.chapter < 0) return
        _positionMs.value = pos

        val group = snap.playBase + mediaIndex
        val durations = snap.durations
        // 句级高亮：优先用组 wav 里量出来的每句起点（停顿处不漂）；
        // 没量出来（后台还没算完/对不上）回退线性插值
        val dur = durations.getOrNull(group) ?: 0
        val offs = snap.charOffsets.getOrNull(group)
        val ranges = snap.ranges
        var sentence = -1
        val sampled = snap.sampledStarts[group]
        val r = ranges.getOrNull(group)
        if (sampled != null && r != null && sampled.size == r.last - r.first + 1 && sampled.isNotEmpty()) {
            val k = sampled.indexOfLast { it <= pos }.coerceIn(0, sampled.size - 1)
            sentence = r.first + k
        } else if (dur > 0 && offs != null && offs.size > 1 && r != null) {
            val charPos = (pos.toLong() * offs.last() / dur).toInt()
            val k = offs.indexOfLast { it <= charPos }.coerceIn(0, offs.size - 2)
            sentence = r.first + k
        }
        // 组之前的时长和只在换组时重算（组内Tick不重算）
        var baseMs = st.groupBaseMs
        if (group != st.curGroup) {
            baseMs = 0
            for (i in 0 until minOf(group, durations.size)) baseMs += durations[i]
        }

        val nextPhase = when {
            playing -> HearBookSession.PlaybackPhase.Playing
            st.phase == HearBookSession.PlaybackPhase.Playing -> HearBookSession.PlaybackPhase.Paused
            else -> st.phase
        }
        val next = st.copy(
            phase = nextPhase,
            curGroup = group,
            curSentence = sentence,
            groupBaseMs = baseMs,
        )
        if (next != st) state.value = next
    }

    fun publishTask(ch: Int, done: Int, total: Int, state: HearBookSession.TaskState) {
        _tasks.update { m ->
            val old = m[ch]
            val t = if (total > 0) total else (old?.total ?: 0)
            m + (ch to HearBookSession.ChapterTask(ch, done, t, state, null))
        }
    }

    fun publishTaskError(ch: Int, msg: String) {
        _tasks.update { m ->
            val old = m[ch] ?: HearBookSession.ChapterTask(ch, 0, 0, HearBookSession.TaskState.QUEUED)
            m + (ch to old.copy(state = HearBookSession.TaskState.FAILED, error = msg))
        }
    }

    /** 章完成：用已知的计划组数标 READY（不知道就标 0 组完成） */
    fun markReady(chapter: Int) {
        val total = _tasks.value[chapter]?.total ?: 0
        publishTask(chapter, total, total, HearBookSession.TaskState.READY)
    }
}
