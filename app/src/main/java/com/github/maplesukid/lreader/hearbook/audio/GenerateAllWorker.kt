package com.github.maplesukid.lreader.hearbook.audio

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.github.maplesukid.tts.local.TtsModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import com.github.maplesukid.lreader.hearbook.data.HearBookLog
import com.github.maplesukid.lreader.hearbook.data.HearBookProgress
import com.github.maplesukid.lreader.hearbook.data.HearBookRepository
import com.github.maplesukid.lreader.hearbook.session.HearBookSession
import com.github.maplesukid.lreader.hearbook.data.ReplaceRule

/**
 * 整本预生成（WorkManager）：退出 App 后继续跑，可取消，可断点续跑。
 *
 * - 逐章跳过已就绪章节（按当前签名），中断后重新进入从断点继续；
 * - 取消立即生效（已生成的保留，下次跳过）；
 * - 播放期仍走 GenerationScheduler：同一进程里正在听/正在生成的章直接跳过，
 *   不和前台抢（前台播完自然会触发预取补上）；
 * - 进度通过 setProgress 上报，设置页轮询展示。
 */
class GenerateAllWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    companion object {
        private const val WORK_NAME_PREFIX = "generate-all-"
        const val KEY_BOOK_ID = "bookId"
        const val PROGRESS_DONE = "done"
        const val PROGRESS_TOTAL = "total"
        const val PROGRESS_CURRENT = "current"
        private const val CHANNEL_ID = "generate_all"
        private const val NOTIF_ID = 2001

        /** 每章最多等 15 分钟（超长章/引擎卡住就跳过，别整本卡死） */
        private const val PER_CHAPTER_TIMEOUT_MS = 15 * 60_000L

        fun workName(bookId: String) = WORK_NAME_PREFIX + bookId

        fun enqueue(context: Context, bookId: String) {
            val req = OneTimeWorkRequestBuilder<GenerateAllWorker>()
                .setInputData(workDataOf(KEY_BOOK_ID to bookId))
                .addTag("generate-all")
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(workName(bookId), ExistingWorkPolicy.KEEP, req)
        }

        fun cancel(context: Context, bookId: String) {
            WorkManager.getInstance(context).cancelUniqueWork(workName(bookId))
        }

        fun cancelAll(context: Context) {
            WorkManager.getInstance(context).cancelAllWorkByTag("generate-all")
        }

        /** 下一批要生成的章：跳过已就绪和正热的（调用方保证顺序） */
        fun nextChaptersToGenerate(
            total: Int,
            ready: Set<Int>,
            hot: Set<Int>,
        ): List<Int> = (0 until total).filter { it !in ready && it !in hot }

        /**
         * 当前章及预取窗口是热区：worker 让路，不抢。
         * 前台预取到 cur+prefetchAhead（设置可调，默认 5），worker 多让 1 章余量，
         * 否则两边同时生成同一章：多算一遍，还会互踩 beginChapterAudio。
         */
        fun isHotChapter(chapter: Int, curChapter: Int, ahead: Int = 2): Boolean =
            curChapter >= 0 && chapter in curChapter..(curChapter + ahead)
    }

    private fun notification(text: String): ForegroundInfo {
        val mgr = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                mgr.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "整本生成", NotificationManager.IMPORTANCE_LOW),
                )
            }
        }
        val n = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("正在生成整本音频")
            .setContentText(text)
            .setOngoing(true)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIF_ID, n,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            ForegroundInfo(NOTIF_ID, n)
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = notification("准备中…")

    override suspend fun doWork(): Result {
        val bookId = inputData.getString(KEY_BOOK_ID) ?: return Result.failure()
        setForeground(notification("准备中…"))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repo = HearBookRepository(applicationContext)
        val progress = HearBookProgress(applicationContext)
        // 前台引擎已就绪且配置一致就复用：同进程不加载两份模型（Kokoro 约 181MB）。
        // 拿不到（没初始化/配置不同）才自己建，用完即弃。
        val needModel = progress.ttsModel()
        val needVoice = progress.ttsVoice()
        val needDialog = progress.dialogVoice()
        val sharedEngine = HearBookSession.sharedTtsFor(needModel, needVoice, needDialog)
        val tts: HearBookTts = sharedEngine ?: HearBookTts(applicationContext)
        try {
            val meta = repo.readMeta(bookId) ?: return Result.failure()
            val total = meta.chapterCount
            if (total <= 0) return Result.failure()

            // 必须先 configure + ensure 让引擎学到真实采样率（如系统 TTS 24kHz），再算签名
            tts.configure(needModel, needVoice, needDialog, progress.skipBrackets())
            if (!tts.ensure()) {
                HearBookLog.error("批量", "引擎不可用，整本生成中止")
                return Result.failure()
            }

            // 签名和在线听书完全一致：同一套引擎/音色/分组/脚本/规则
            val sig = HearBookRepository.signature(
                modelId = needModel,
                voiceId = needVoice,
                dialogVoiceId = needDialog,
                sampleRate = tts.sampleRate.takeIf { it > 0 }
                    ?: TtsModels.byId(needModel).sampleRate,
                firstSize = meta.firstGroupSize,
                restSize = meta.groupSize,
                skipBrackets = progress.skipBrackets(),
                script = meta.script,
                rulesV = repo.rulesVersion(),
            )

            val playback = PlaybackController(scope)
            val cache = SentenceStartsCache()
            val deps = WorkerDeps(repo, tts, progress, bookId, sig, meta.groupSize, meta.firstGroupSize, total)
            val scheduler = GenerationScheduler(scope, playback, deps, cache)
            scheduler.refreshReady()

            // 热区按前台预取窗口算：读设置，不写死 2 章
            val hotAhead = progress.prefetchAhead() + 1
            for (ch in 0 until total) {
                if (isStopped) return Result.success()
                // 同进程正在听的热区跳过：不和前台抢；退出重进或听完后再说
                if (isHotChapter(ch, HearBookSession.curCh, hotAhead)) continue
                if (repo.isChapterReady(bookId, ch, sig)) {
                    setProgress(workDataOf(PROGRESS_DONE to ch + 1, PROGRESS_TOTAL to total, PROGRESS_CURRENT to ch))
                    continue
                }
                // 共用前台引擎时，若前台正在紧急等起播音频，先让路避免争抢 native 合成锁
                while (sharedEngine != null && !isStopped && HearBookSession.isForegroundPlaybackWaiting()) {
                    delay(400)
                }
                if (isStopped) return Result.success()
                scheduler.request(ch, AudioTaskManager.Prio.LOW)
                val deadline = System.currentTimeMillis() + PER_CHAPTER_TIMEOUT_MS
                while (!repo.isChapterReady(bookId, ch, sig) && !isStopped &&
                    System.currentTimeMillis() < deadline
                ) {
                    if (playback.tasks.value[ch]?.state == HearBookSession.TaskState.FAILED) break
                    setProgress(workDataOf(PROGRESS_DONE to ch, PROGRESS_TOTAL to total, PROGRESS_CURRENT to ch))
                    delay(1_000)
                }
                if (isStopped) {
                    scheduler.quiesce()
                    return Result.success()
                }
                setProgress(workDataOf(PROGRESS_DONE to ch + 1, PROGRESS_TOTAL to total, PROGRESS_CURRENT to ch))
            }
            return Result.success()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            HearBookLog.error("批量", "整本生成失败：${e.message}")
            // 模型缺失这类持久错误会每次都炸：重试 2 次还不行就认失败，别无限退避
            return if (runAttemptCount >= 2) Result.failure() else Result.retry()
        } finally {
            // 自建的引擎自己关：共享的不动（前台还在用），否则模型常驻到进程被杀。
            // 硬取消会把协程置为 cancelled：套 NonCancellable，否则 close 里的 withLock 直接抛，
            // 模型还是留到进程被杀。
            withContext(NonCancellable) {
                if (sharedEngine == null) {
                    try {
                        tts.close()
                    } catch (ignored: Exception) {
                    }
                }
            }
            scope.cancel()
        }
    }

    /** Worker 侧的调度器依赖：只读Repo/TTS/设置，不碰播放器与 UI */
    private class WorkerDeps(
        repo: HearBookRepository,
        engine: HearBookTts,
        progress: HearBookProgress,
        bookId: String,
        sig: String,
        groupSize: Int,
        firstGroupSize: Int,
        total: Int,
    ) : GenerationScheduler.Deps {
        override val repo: HearBookRepository? = repo
        override val tts: HearBookTts? = engine
        override val player: HearBookPlayer? = null
        override val progress: HearBookProgress? = progress
        override val hearOn: Boolean = true
        override val engineReady: Boolean = true
        override val bookId: String = bookId
        override val sig: String = sig
        override val groupSize: Int = groupSize
        override val firstGroupSize: Int = firstGroupSize
        override val curCh: Int get() = HearBookSession.curCh
        override val curSentences: List<String> = emptyList()
        override val curRanges: List<IntRange> = emptyList()
        override val chapterCount: Int = total
        override suspend fun replaceRules(): List<ReplaceRule> =
            this.repo?.replaceRules() ?: emptyList()
        override fun reportStatus(text: String) = HearBookLog.info("批量", text)
        override fun ensurePlaybackService() = Unit
    }
}
