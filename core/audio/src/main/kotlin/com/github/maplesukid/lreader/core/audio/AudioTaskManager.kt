package com.github.maplesukid.lreader.core.audio

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import com.github.maplesukid.lreader.core.diagnostics.DiagnosticSink
import com.github.maplesukid.lreader.core.diagnostics.NoopDiagnosticSink
import com.github.maplesukid.lreader.core.diagnostics.warn

/**
 * 音频生成任务管理：排队、优先级、抢占、取消。
 *
 * 只决定「生成哪一章、从第几组开始、什么时候作废」，不碰播放器、不碰合成实现。
 * 具体合成由 [onRun] 回调执行；任务是否仍有效由 [shouldAbort] 在组边界判断。
 */
class AudioTaskManager(
    private val scope: CoroutineScope,
    private val canRun: () -> Boolean,
    private val onRun: suspend (chapter: Int, req: Req) -> Unit,
    private val cancelNative: () -> Unit = {},
    private val diagnostics: DiagnosticSink = NoopDiagnosticSink,
) {
    enum class Prio { HIGH, NORMAL, LOW }

    /** 一次排队：优先级 + 从第几组开始（跳段时前面的组不生成） */
    data class Req(val prio: Prio, val startFrom: Int)

    private val lock = Any()
    /** 保证同一时刻只有一个 runChapter；invalidate 后旧 worker 不会和新 worker 并发 */
    private val runMutex = Mutex()
    private val pending = LinkedHashMap<Int, Req>()
    private var runningChapter = -1
    private var runningPrio: Prio? = null
    private var workerJob: Job? = null
    private var generation = 0

    fun request(chapter: Int, prio: Prio, startFrom: Int = 0) {
        if (!canRun()) return
        synchronized(lock) {
            val old = pending[chapter]
            if (old == null || prio.ordinal <= old.prio.ordinal) {
                // HIGH 是用户主动跳段，以它为准；其余取更靠前的位置
                val start = if (prio == Prio.HIGH) startFrom
                else minOf(old?.startFrom ?: startFrom, startFrom)
                pending[chapter] = Req(prio, start)
            }
        }
        kick()
    }

    fun cancelLowPriority() {
        synchronized(lock) {
            val it = pending.entries.iterator()
            while (it.hasNext()) if (it.next().value.prio == Prio.LOW) it.remove()
        }
    }

    /** 让所有在途任务作废：切书、停止、清缓存、改朗读选项时调用 */
    fun invalidate() {
        val oldJob = synchronized(lock) {
            generation += 1
            pending.clear()
            runningPrio = null
            val j = workerJob
            workerJob = null
            j
        }
        oldJob?.cancel()
        // 打断正在跑的 native 合成，别等它把这一组念完
        cancelNative()
    }

    /** 作废并等 worker 真正退出（给清缓存用，避免删文件时还被写） */
    suspend fun invalidateAndAwait(timeoutMs: Long = 2_000) {
        val job = synchronized(lock) { workerJob }
        invalidate()
        if (job != null) withTimeoutOrNull(timeoutMs) { job.join() }
    }

    fun generation(): Int = synchronized(lock) { generation }

    fun contains(chapter: Int): Boolean = synchronized(lock) { pending.containsKey(chapter) }

    /** 当前正在合成的章不是 [chapter]（用户主动开章时用来抢占） */
    fun isRunningOther(chapter: Int): Boolean = synchronized(lock) {
        runningChapter >= 0 && runningChapter != chapter
    }

    fun beginRun(chapter: Int, prio: Prio): Int = synchronized(lock) {
        runningChapter = chapter
        runningPrio = prio
        generation
    }

    fun endRun() {
        synchronized(lock) {
            runningChapter = -1
            runningPrio = null
        }
    }

    /**
     * 每个组边界调用。返回 true 表示当前任务应当退出：
     * 会话已重置、被更高优先级抢占、或同一章要求从更靠后的位置重新开始。
     */
    fun shouldAbort(myGen: Int, chapter: Int, curGroup: Int): Boolean = synchronized(lock) {
        if (generation != myGen) {
            diagnostics.warn("合成", "第${chapter + 1}章 中断：会话已重置")
            return true
        }
        val best = pickBest() ?: return false
        val bestKey = best.first
        val bestReq = best.second
        if (bestKey == runningChapter) {
            // 用户主动调整到同章另一起点（无论前跳或后跳）：立即让出 worker 从新起点重启，防止吞掉请求
            if (bestReq.startFrom > curGroup + 1 ||
                (bestReq.prio == Prio.HIGH && bestReq.startFrom != curGroup && bestReq.startFrom != curGroup + 1)
            ) {
                return true
            }
            pending.remove(bestKey)
            runningPrio = bestReq.prio
            return false
        }
        val cur = runningPrio ?: return false
        if (bestReq.prio.ordinal < cur.ordinal) {
            diagnostics.warn(
                "合成",
                "第${chapter + 1}章 中断：被第${bestKey + 1}章抢占（${bestReq.prio} > $cur）"
            )
            return true
        }
        false
    }

    private fun kick() {
        if (!canRun()) return
        synchronized(lock) {
            if (workerJob?.isActive == true) return
            workerJob = scope.launch { workerLoop() }
        }
    }

    private suspend fun workerLoop() {
        val myJob = currentCoroutineContext()[Job]
        while (true) {
            val next = synchronized(lock) {
                val n = pickNext()
                if (n == null) {
                    if (workerJob === myJob) workerJob = null
                    null
                } else n
            } ?: return
            try {
                // 单飞：旧 worker 卡在 native 合成时，新 worker 必须等它退出
                runMutex.withLock { onRun(next.first, next.second) }
            } catch (e: CancellationException) {
                synchronized(lock) {
                    if (workerJob === myJob) workerJob = null
                }
                throw e
            } catch (_: Exception) {
                // 单章失败不影响后面的任务
            }
        }
    }

    private fun pickNext(): Pair<Int, Req>? {
        val best = pickBest() ?: return null
        pending.remove(best.first)
        return best
    }

    /** 队列里优先级最高、同优先级章节号最小的请求 */
    private fun pickBest(): Pair<Int, Req>? {
        var bestKey = -1
        var bestReq: Req? = null
        for ((k, v) in pending) {
            val bp = bestReq
            val better = bp == null || v.prio.ordinal < bp.prio.ordinal ||
                    (v.prio.ordinal == bp.prio.ordinal && bestKey >= 0 && k < bestKey)
            if (better) {
                bestKey = k
                bestReq = v
            }
        }
        val p = bestReq ?: return null
        return bestKey to p
    }
}
