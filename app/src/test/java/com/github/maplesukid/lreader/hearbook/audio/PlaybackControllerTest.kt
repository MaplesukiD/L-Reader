package com.github.maplesukid.lreader.hearbook.audio

import com.github.maplesukid.lreader.core.data.HearBookProgress
import com.github.maplesukid.lreader.hearbook.session.HearBookSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 播放控制器状态机回归测试：
 * 守住切听书待播同步（不自动起播、清零 loaded/generated/pendingSeek/sentence）、
 * 待播态点恢复按正确章节和组号重开，以及暂停清空待自动起播意图等核心不变量。
 */
class PlaybackControllerTest {

    private class FakeControlDeps(
        override val scope: CoroutineScope,
        override var curCh: Int = 5,
        override var hearOn: Boolean = true,
        override var engineReady: Boolean = true,
        override var sig: String = "sig-test",
    ) : PlaybackController.ControlDeps {
        override val player: HearBookPlayer? = null
        override val progress: HearBookProgress? = null
        override val bookId: String = "book-1"
        override val bookChapterCount: Int = 20
        override val curRanges: List<IntRange> = List(10) { i -> (i * 3)..(i * 3 + 2) }
        override val curDurations: List<Int> = List(10) { 3000 }
        override val curCharOffsets: List<IntArray> = emptyList()

        val reopenedCalls = mutableListOf<Triple<Int, Int, Int>>()
        var disarmCount = 0
        var ensureServiceCount = 0
        var lastStatus = ""

        override fun openChapterAt(chapter: Int, autoPlayGroup: Int?) {}
        override fun reopenChapterAt(chapter: Int, autoPlayGroup: Int, offsetMs: Int) {
            reopenedCalls.add(Triple(chapter, autoPlayGroup, offsetMs))
        }
        override fun jumpStartInCurrentChapter(group: Int) {}
        override fun hasGroupOnDisk(chapter: Int, group: Int): Boolean = false
        override fun requestChapter(ch: Int, prio: AudioTaskManager.Prio, startFrom: Int) {}
        override fun invalidateWorkers() {}
        override fun ensureService() { ensureServiceCount++ }
        override fun stopService() {}
        override fun reportStatus(text: String) { lastStatus = text }
        override fun setSpeedValue(v: Float) {}
        override fun disarmSleep() { disarmCount++ }
        override fun isModelMissing(): Boolean = false
    }

    @Test
    fun syncStandbyPositionResetsLoadedBaseReadyAndNeverStartsPlayback() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val controller = PlaybackController(scope)

        // 先模拟上一章听书残留的脏状态
        controller.base = 1
        controller.loaded = 4
        controller.generated = 4
        controller.ready = 5
        controller.pendingSeek = 3 to 500
        controller.waitingNext = true
        controller.update {
            it.copy(
                chapter = 2,
                phase = HearBookSession.PlaybackPhase.Playing,
                curGroup = 3,
                playBase = 1,
                readyGroups = 5,
                generated = 4,
            )
        }

        // 切到第 5 章第 2 组待播
        controller.syncStandbyPosition(chapter = 5, group = 2, totalGroups = 10)

        assertEquals(2, controller.base)
        assertEquals("切听书待播同步必须清零 loaded，维持 ready == base + loaded 不变量", 0, controller.loaded)
        assertEquals(0, controller.generated)
        assertEquals(2, controller.ready)
        assertNull(controller.pendingSeek)
        assertFalse(controller.waitingNext)
        assertEquals(-1, controller.curSentence.value)

        val st = controller.play.value
        assertEquals(5, st.chapter)
        assertEquals(2, st.playBase)
        assertEquals(2, st.curGroup)
        assertEquals(10, st.totalGroups)
        assertEquals(2, st.readyGroups)
        assertEquals(0, st.generated)
        assertEquals(HearBookSession.PlaybackPhase.Paused, st.phase)
        assertFalse("切入听书模式只同步待播起点，绝不自动进入播放态", st.playing)
    }

    @Test
    fun resumeFromStandbyPositionReopensChapterAtStandbyGroup() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val controller = PlaybackController(scope)
        val deps = FakeControlDeps(scope, curCh = 5)

        controller.syncStandbyPosition(chapter = 5, group = 3, totalGroups = 10)
        controller.resume(deps)

        assertEquals("待播态下点播放必须按对齐后的 (章=5, 组=3) 重开准备起播", listOf(Triple(5, 3, 0)), deps.reopenedCalls)
        assertEquals(1, deps.disarmCount)
    }

    @Test
    fun pauseClearsPendingSeekAndWaitingNext() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val controller = PlaybackController(scope)
        val deps = FakeControlDeps(scope, curCh = 5)

        controller.pendingSeek = 4 to 1200
        controller.waitingNext = true
        controller.update { it.copy(chapter = 5, phase = HearBookSession.PlaybackPhase.Playing) }

        controller.pause(deps)

        assertNull(controller.pendingSeek)
        assertFalse(controller.waitingNext)
        assertEquals(HearBookSession.PlaybackPhase.Paused, controller.play.value.phase)
    }
}
