package com.github.maplesukid.lreader.core.audio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.github.maplesukid.lreader.core.model.settings.SleepMode

/**
 * 睡眠定时：到点渐弱停止。原来散在 HearBookSession 里，
 * 状态（job/代号/剩余分钟）和播放器/暂停回调搅在一起。
 *
 * 只依赖 [Deps] 的三个动作，不碰开书开章；行为和原来逐行一致。
 */
class SleepTimer(
    private val scope: CoroutineScope,
    private val deps: Deps,
) : com.github.maplesukid.lreader.core.audio.api.SleepController {

    interface Deps {
        fun setPlayerVolume(volume: Float)
        fun pausePlayback()
        fun reportStatus(text: String)
    }

    private var sleepJob: Job? = null

    /** 睡眠淡出代号：用户恢复播放或重设定时会让正在跑的淡出立刻作废 */
    @Volatile
    private var fadeGuard = 0

    private val _sleepMinutes = MutableStateFlow(0)

    /** 剩余定时分钟数，0 = 未开启 */
    override val sleepMinutes: StateFlow<Int> = _sleepMinutes

    /** 睡眠模式：分钟倒计时 / 本章播完停 / 本段播完停 */
    private val _mode = MutableStateFlow(SleepMode.OFF)
    override val mode: StateFlow<SleepMode> = _mode

    /** 本段模式的起点组：播到别的组就停 */
    @Volatile
    private var groupStart = -1

    /** 用户手动恢复播放：淡出作废 + 音量拉回（原来 resume() 开头两行） */
    override fun disarmForResume() {
        fadeGuard++
        deps.setPlayerVolume(1f)
    }

    /** 本章播完就停：连播逻辑看到它会先停，不再接下一章 */
    override fun sleepAtChapterEnd() {
        sleepJob?.cancel()
        sleepJob = null
        fadeGuard++
        _sleepMinutes.value = 0
        _mode.value = SleepMode.CHAPTER_END
        deps.reportStatus("本章播完自动暂停")
    }

    /** 本段（组）播完就停：切到别的组即停 */
    override fun sleepAtGroupEnd(fromGroup: Int) {
        sleepJob?.cancel()
        sleepJob = null
        fadeGuard++
        _sleepMinutes.value = 0
        groupStart = fromGroup
        _mode.value = SleepMode.GROUP_END
        deps.reportStatus("播完本段自动暂停")
    }

    /**
     * 本章播完回调：定时吃掉就返回 true（调用方直接停，不再连播）。
     * 模式不对返回 false，调用方走正常连播。
     */
    fun consumeChapterEnd(): Boolean {
        if (_mode.value != SleepMode.CHAPTER_END) return false
        _mode.value = SleepMode.OFF
        return true
    }

    /** 切组回调：本段模式下组变了就返回 true（调用方暂停），否则 false */
    fun consumeGroupChange(newGroup: Int): Boolean {
        if (_mode.value != SleepMode.GROUP_END) return false
        if (newGroup == groupStart) return false
        _mode.value = SleepMode.OFF
        groupStart = -1
        return true
    }

    /** minutes <= 0 表示取消 */
    override fun setSleepTimer(minutes: Int) {
        sleepJob?.cancel()
        sleepJob = null
        fadeGuard++
        deps.setPlayerVolume(1f)
        _mode.value = if (minutes > 0) SleepMode.MINUTES else SleepMode.OFF
        if (minutes <= 0) {
            _sleepMinutes.value = 0
            deps.reportStatus("已取消睡眠定时")
            return
        }
        _sleepMinutes.value = minutes
        deps.reportStatus("睡眠定时：$minutes 分钟后暂停")
        val myFade = ++fadeGuard
        sleepJob = scope.launch {
            var remainingMin = minutes
            val totalMs = minutes * 60_000L
            // 最后 30 秒逐渐把音量降下来，不要突然掐断
            val fadeMs = 30_000L
            if (totalMs > fadeMs) {
                var waitMs = totalMs - fadeMs
                while (waitMs > 0L) {
                    val step = minOf(60_000L, waitMs)
                    delay(step)
                    waitMs -= step
                    if (fadeGuard != myFade) return@launch
                    if (step >= 60_000L && remainingMin > 1) {
                        remainingMin--
                        _sleepMinutes.value = remainingMin
                    }
                }
                val steps = 30
                for (i in 1..steps) {
                    // 用户中途恢复播放/重设定时：淡出作废，别再往下压音量
                    if (fadeGuard != myFade) return@launch
                    deps.setPlayerVolume(1f - i.toFloat() / steps)
                    delay(fadeMs / steps)
                }
            } else {
                delay(totalMs)
            }
            withContext(Dispatchers.Main) {
                if (fadeGuard != myFade) return@withContext
                deps.pausePlayback()
                deps.setPlayerVolume(1f)
                _sleepMinutes.value = 0
                _mode.value = SleepMode.OFF
                deps.reportStatus("睡眠定时结束，已暂停")
            }
        }
    }
}
