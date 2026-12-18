package com.github.maplesukid.lreader.hearbook.audio

import androidx.media3.common.MediaMetadata
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.github.maplesukid.lreader.core.data.HearBookProgress
import com.github.maplesukid.lreader.hearbook.session.HearBookSession
import com.github.maplesukid.lreader.core.data.TxtParser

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
class PlaybackController(scope: CoroutineScope) {

    // PlaybackPhase / PlayState / TaskState / ChapterTask 仍定义在 HearBookSession
    //（UI 大量引用 HearBookSession.X，全搬要改一堆调用点，收益为负）。
    // 这里只搬状态容器与分发函数，类型继续引用 Session 那一份。

    /**
     * publishPlay 需要的只读快照：调用时刻的章号、播放列表基址、
     * 每组时长、每组内字数前缀和、分组区间。
     */
    data class JumpPart(
        val charStart: Int,
        val charLen: Int,
        val durMs: Int,
    )

    data class JumpSlice(
        val bookId: String,
        val chapter: Int,
        val group: Int,
        val startSentence: Int,
        val endSentence: Int,
        val relCharOffsets: IntArray = IntArray(0),
        val slices: Map<String, JumpPart> = emptyMap(),
    )

    data class PlaybackSnapshot(
        val chapter: Int,
        val playBase: Int,
        val durations: List<Int>,
        val charOffsets: List<IntArray>,
        val ranges: List<IntRange>,
        val sampledStarts: Map<Int, IntArray> = emptyMap(),
        val jumpSlice: JumpSlice? = null,
    )

    val state: MutableStateFlow<HearBookSession.PlayState> =
        MutableStateFlow(HearBookSession.PlayState())

    val play: StateFlow<HearBookSession.PlayState> = state

    /**
     * 当前播到第几句（句级高亮/跟读专用）：独立流，不进 PlayState。
     * 高亮只订阅它，不再订阅整个 play（phase/组号/进度变化不会重组正文）。
     */
    private val _curSentence = MutableStateFlow(-1)
    val curSentence: StateFlow<Int> = _curSentence.asStateFlow()

    /** 切章/清缓存：句号回到"没定位"，否则残留上一章的高亮 */
    fun resetSentence() {
        _curSentence.value = -1
        jumpSlice = null
    }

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

    /** 长按「从此句朗读」遇到未生成片段时，优先极速合成该句起头 10-20 字并从此处开播 */
    @Volatile var jumpTargetSentence: Triple<String, Int, Int>? = null
    @Volatile var jumpSlice: JumpSlice? = null

    /**
     * 播放控制意图需要的宿主能力。Session 实现它（只读自身字段 + 转发编排入口），
     * controller 里只有播放器/进度/合成调度，不碰开书开章。
     * 方法调用时显式传入，不在构造期持有，避免单例构造顺序问题。
     */
    interface ControlDeps {
        val player: HearBookPlayer?
        val progress: HearBookProgress?
        val scope: CoroutineScope
        val hearOn: Boolean
        val engineReady: Boolean
        val sig: String
        val bookId: String
        val curCh: Int
        /** 当前书总章数（上一章/下一章越界用） */
        val bookChapterCount: Int
        val curRanges: List<IntRange>
        val curDurations: List<Int>
        val curCharOffsets: List<IntArray>
        /** 上一章/下一章：从头自动开播 */
        fun openChapterAt(chapter: Int, autoPlayGroup: Int?)
        /** 往播放列表之前拖：重开本章，列表从该组开始 */
        fun reopenChapterAt(chapter: Int, autoPlayGroup: Int, offsetMs: Int)
        fun jumpStartInCurrentChapter(group: Int)
        fun hasGroupOnDisk(chapter: Int, group: Int): Boolean
        /** 扫描已落盘组内各句真实起播毫秒并缓存，点击跳转精确到句 */
        fun scanGroupStarts(chapter: Int, group: Int): IntArray? = null
        fun requestChapter(ch: Int, prio: AudioTaskManager.Prio, startFrom: Int)
        fun invalidateWorkers()
        fun ensureService()
        fun stopService()
        fun reportStatus(text: String)
        fun setSpeedValue(v: Float)
        fun disarmSleep()
        fun isModelMissing(): Boolean
    }

    /** 各章生成任务：目录页/音频管理页订阅 */
    private val _tasks = MutableStateFlow<Map<Int, HearBookSession.ChapterTask>>(emptyMap())
    val tasks: StateFlow<Map<Int, HearBookSession.ChapterTask>> = _tasks

    /** 播放位置（组内毫秒）：4 次/秒连续变化，只有进度条/时间文字订阅它 */
    private val _positionMs = MutableStateFlow(0)
    val positionMs: StateFlow<Int> = _positionMs

    fun clearTasks() {
        _tasks.value = emptyMap()
        jumpSlice = null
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
    fun publishPlay(mediaIndex: Int, tag: String, pos: Int, playing: Boolean, snap: PlaybackSnapshot) {
        val st = state.value
        if (st.chapter != snap.chapter || snap.chapter < 0) return
        _positionMs.value = pos

        val group = snap.playBase + mediaIndex
        val durations = snap.durations
        val offs = snap.charOffsets.getOrNull(group)
        val ranges = snap.ranges
        var sentence = -1
        val js = snap.jumpSlice?.takeIf { it.chapter == snap.chapter && it.group == group }
        val part = if (js != null && tag.isNotEmpty()) js.slices[tag] else null
        if (js != null && part != null && js.relCharOffsets.size > 1) {
            val relChar = if (part.durMs > 0) (pos.toLong() * part.charLen / part.durMs).toInt() else 0
            val charPos = part.charStart + relChar
            val k = js.relCharOffsets.indexOfLast { it <= charPos }
                .coerceIn(0, (js.endSentence - js.startSentence).coerceAtLeast(0))
            sentence = js.startSentence + k
        } else {
            val dur = durations.getOrNull(group) ?: 0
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
            groupBaseMs = baseMs,
        )
        if (next != st) state.value = next
        // 句位置走独立流：play 不再因每句变化发射，正文不跟着整页重组
        if (_curSentence.value != sentence) _curSentence.value = sentence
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

    // ---------------- 播放控制意图（从 HearBookSession 搬入，原样） ----------------

    fun playFromSentence(sentence: Int, deps: ControlDeps) {
        deps.disarmSleep()
        val groups = deps.curRanges
        if (groups.isEmpty()) return
        val g = TxtParser.groupIndexOf(groups, sentence)
        val ch = deps.curCh
        // 目标组在磁盘上还没有正式成品文件（未生成 / 仅极速跳播切片 / 仅首段预览）时，
        // 一律走极速句级跳播重建本组，绝不落入 resolveItemIndex 误跳回旧 L 条目循环朗读。
        if (ch >= 0 && !deps.hasGroupOnDisk(ch, g)) {
            if (!deps.hearOn) {
                deps.reportStatus("请先开启听书模式")
                return
            }
            if (deps.sig.isEmpty()) {
                deps.reportStatus("本书还没准备好音频签名，重开一次书试试")
                return
            }
            if (!deps.engineReady) {
                if (state.value.phase == HearBookSession.PlaybackPhase.Preparing ||
                    state.value.phase == HearBookSession.PlaybackPhase.WaitingAudio
                ) {
                    jumpTargetSentence = Triple(deps.bookId, ch, sentence)
                    pendingSeek = g to 0
                    update { it.copy(phase = HearBookSession.PlaybackPhase.WaitingAudio) }
                    deps.reportStatus("正在加载语音引擎，准备完成后从此处播放…")
                } else if (deps.isModelMissing()) {
                    deps.reportStatus("请先在设置中下载高清语音包或切换系统语音")
                } else {
                    jumpTargetSentence = Triple(deps.bookId, ch, sentence)
                    deps.reopenChapterAt(ch, g, 0)
                }
                return
            }
            jumpTargetSentence = Triple(deps.bookId, ch, sentence)
            if (state.value.chapter == ch && deps.curRanges.isNotEmpty()) {
                deps.jumpStartInCurrentChapter(g)
            } else {
                deps.reopenChapterAt(ch, g, 0)
            }
            return
        }
        jumpTargetSentence = null
        jumpSlice = null
        val idx = sentence - groups[g].first
        // 有采样起点就直接用（量出来的，不要估的）；未采样时若是组首句直接从 0ms 播，
        // 若是老缓存 .m4a 的组内后半句，直接走极速句级跳播重建，确保点击文字与实际出声 100% 一致
        val starts = sampledStarts[g] ?: deps.scanGroupStarts(ch, g)
        if (starts == null && idx > 0) {
            if (!deps.hearOn) {
                deps.reportStatus("请先开启听书模式")
                return
            }
            if (deps.sig.isEmpty()) {
                deps.reportStatus("本书还没准备好音频签名，重开一次书试试")
                return
            }
            if (!deps.engineReady) {
                jumpTargetSentence = Triple(deps.bookId, ch, sentence)
                if (state.value.phase == HearBookSession.PlaybackPhase.Preparing ||
                    state.value.phase == HearBookSession.PlaybackPhase.WaitingAudio
                ) {
                    pendingSeek = g to 0
                    update { it.copy(phase = HearBookSession.PlaybackPhase.WaitingAudio) }
                    deps.reportStatus("正在加载语音引擎，准备完成后从此处播放…")
                } else if (deps.isModelMissing()) {
                    deps.reportStatus("请先在设置中下载高清语音包或切换系统语音")
                } else {
                    deps.reopenChapterAt(ch, g, 0)
                }
                return
            }
            jumpTargetSentence = Triple(deps.bookId, ch, sentence)
            if (state.value.chapter == ch && deps.curRanges.isNotEmpty()) {
                deps.jumpStartInCurrentChapter(g)
            } else {
                deps.reopenChapterAt(ch, g, 0)
            }
            return
        }
        val offsetMs = starts?.getOrNull(idx) ?: 0
        playFromGroup(g, offsetMs, deps)
    }

    fun playFromGroup(group: Int, offsetMs: Int = 0, deps: ControlDeps) {
        if (!deps.hearOn) {
            deps.reportStatus("听书模式是关的，先打开开关")
            return
        }
        // 睡眠淡出中切句/选段播：恢复音量并取消正在跑的淡出
        deps.disarmSleep()
        if (deps.sig.isEmpty()) {
            deps.reportStatus("本书还没准备好音频签名，重开一次书试试")
            return
        }
        if (!deps.engineReady) {
            // 章节仍在 Preparing 加载模型时点播放，先挂起等待，引擎就绪后自动起播
            if (state.value.phase == HearBookSession.PlaybackPhase.Preparing ||
                state.value.phase == HearBookSession.PlaybackPhase.WaitingAudio
            ) {
                pendingSeek = group to offsetMs
                update { it.copy(phase = HearBookSession.PlaybackPhase.WaitingAudio) }
                deps.reportStatus("正在加载语音引擎，准备完成后自动播放…")
            } else if (deps.isModelMissing()) {
                deps.reportStatus("请先在设置中下载高清语音包或切换系统语音")
            } else {
                val chNow = deps.curCh
                if (chNow >= 0) deps.reopenChapterAt(chNow, group, offsetMs)
            }
            return
        }
        val ch = deps.curCh
        if (ch < 0) return

        // 播放器被停过 / 刚换章 / 目标组不在当前连续播放区间 [base, ready) 内：
        // 必须重开本章把播放列表基址对齐到该组，否则 onGroupReady 会因 group != base+loaded 丢弃回调导致永久挂起。
        if (state.value.chapter != ch || group !in base until ready) {
            deps.reopenChapterAt(ch, group, offsetMs)
            return
        }

        val bid = deps.bookId
        deps.scope.launch { deps.progress?.saveAudio(bid, ch, group) }
        deps.player?.seekInGroup(group - base, offsetMs.toLong())
        deps.player?.play()
        deps.ensureService()
        update { it.copy(phase = HearBookSession.PlaybackPhase.Playing) }
        deps.reportStatus("正在播放")
    }

    /** 仅同步待播起点（不触发合成与播放），用于阅读切听书时把待播位置对齐到当前视线 */
    fun syncStandbyPosition(chapter: Int, group: Int, totalGroups: Int) {
        val g = group.coerceAtLeast(0)
        base = g
        loaded = 0
        generated = 0
        ready = g
        pendingSeek = null
        waitingNext = false
        resetSentence()
        update {
            it.copy(
                chapter = chapter,
                playBase = g,
                curGroup = g,
                totalGroups = totalGroups.coerceAtLeast(0),
                readyGroups = g,
                generated = 0,
                phase = HearBookSession.PlaybackPhase.Paused,
            )
        }
    }

    fun resume(deps: ControlDeps) {
        val ch = deps.curCh
        if (ch < 0) return
        val st = state.value
        // 列表为空（续听点还没生成出来）时别调 play()，否则会无声结束
        if (st.chapter == ch && st.readyGroups > base) {
            // 睡眠淡出过程中手动恢复：立刻把音量拉回来，并让淡出循环停手
            deps.disarmSleep()
            deps.player?.play()
        } else {
            // playFromGroup 内部已 disarmSleep，避免重复取消淡出计时
            playFromGroup(st.curGroup.coerceAtLeast(base), 0, deps)
        }
        deps.ensureService()
    }

    fun pause(deps: ControlDeps) {
        // 清掉「等音频就绪后自动开播 / 连播」的意图，否则暂停后组准备好会自己响
        pendingSeek = null
        waitingNext = false
        deps.player?.pause()
        update {
            it.copy(phase = if (it.chapter >= 0) HearBookSession.PlaybackPhase.Paused else HearBookSession.PlaybackPhase.Idle)
        }
    }

    /** 通知栏/锁屏/拔耳机/来电触发的外部暂停：清掉自动起播意图，别在后续合成完后偷响 */
    fun onExternalPause() {
        pendingSeek = null
        waitingNext = false
        update { st ->
            when {
                st.chapter < 0 -> st.copy(phase = HearBookSession.PlaybackPhase.Idle)
                st.phase == HearBookSession.PlaybackPhase.Playing ||
                    st.phase == HearBookSession.PlaybackPhase.WaitingAudio ||
                    st.phase == HearBookSession.PlaybackPhase.Preparing ->
                    st.copy(phase = HearBookSession.PlaybackPhase.Paused)
                else -> st
            }
        }
    }

    /** 通知栏/锁屏：播放暂停一键切换 */
    fun togglePlayPause(deps: ControlDeps) {
        if (state.value.playing) pause(deps) else resume(deps)
    }

    /** 通知栏/锁屏：下一章（从头自动开播） */
    fun nextChapter(deps: ControlDeps) {
        val ch = deps.curCh
        if (ch >= 0 && ch + 1 < deps.bookChapterCount) deps.openChapterAt(ch + 1, 0)
    }

    /** 通知栏/锁屏：上一章（从头自动开播） */
    fun prevChapter(deps: ControlDeps) {
        val ch = deps.curCh
        if (ch - 1 >= 0) deps.openChapterAt(ch - 1, 0)
    }

    /** 组内定位：该组还没合成好就先记下来，好了再从 offsetMs 出声 */
    fun seekTo(group: Int, offsetMs: Int, deps: ControlDeps) {
        val ch = deps.curCh
        if (ch < 0) return
        if (!deps.engineReady) {
            // 章节仍在 Preparing 加载模型时点播放，先挂起等待，引擎就绪后自动起播
            if (state.value.phase == HearBookSession.PlaybackPhase.Preparing ||
                state.value.phase == HearBookSession.PlaybackPhase.WaitingAudio
            ) {
                pendingSeek = group to offsetMs
                update { it.copy(phase = HearBookSession.PlaybackPhase.WaitingAudio) }
                deps.reportStatus("正在加载语音引擎，准备完成后自动播放…")
            } else if (deps.isModelMissing()) {
                deps.reportStatus("请先在设置中下载高清语音包或切换系统语音")
            } else {
                val chNow = deps.curCh
                if (chNow >= 0) deps.reopenChapterAt(chNow, group, offsetMs)
            }
            return
        }
        if (group < base) {
            // 往播放列表之前拖：重开本章，列表从该组开始
            deps.reopenChapterAt(ch, group, offsetMs)
            return
        }
        if (group >= ready) {
            pendingSeek = group to offsetMs
            update { it.copy(phase = HearBookSession.PlaybackPhase.WaitingAudio) }
            deps.requestChapter(ch, AudioTaskManager.Prio.HIGH, group)
            return
        }
        deps.player?.seekInGroup(group - base, offsetMs.toLong())
        val bid = deps.bookId
        deps.scope.launch { deps.progress?.saveAudio(bid, ch, group) }
    }

    fun seekGroup(group: Int, deps: ControlDeps) {
        seekTo(group, 0, deps)
    }

    fun setSpeed(speed: Float, deps: ControlDeps) {
        deps.setSpeedValue(speed)
        deps.player?.setSpeed(speed)
        deps.progress?.setSpeed(speed)
    }

    /**
     * 停止：停声 + 停合成（当前这组做完就退）。保留章节，按播放键可以原地重来。
     * 播放器不释放（MediaSession 不断开），只暂停 + 丢掉当前章条目；
     * 其它章的条目保留，下次切章直接 seek，不用重建列表。
     */
    fun stopAll(deps: ControlDeps) {
        deps.invalidateWorkers()
        deps.player?.pause()
        deps.player?.dropChapter(HearBookPlayer.keyOf(deps.bookId, deps.curCh))
        // 停之前记下当前组：续播时 base/ready 对齐到该组，避免 onGroupReady 因 group != base+loaded 永久挂起
        val pos = state.value.curGroup.coerceAtLeast(base)
        base = pos
        pendingSeek = null
        waitingNext = false
        loaded = 0
        ready = pos
        // 停止就别在前台挂着了
        deps.stopService()
        state.value = HearBookSession.PlayState(
            chapter = deps.curCh,
            phase = HearBookSession.PlaybackPhase.Idle,
            // playBase 必须跟内部字段一致：抽屉进度按对外状态算，续播按字段算
            playBase = pos,
            curGroup = pos,
            totalGroups = deps.curRanges.size,
        )
        retainOnlyReady()
    }
}
