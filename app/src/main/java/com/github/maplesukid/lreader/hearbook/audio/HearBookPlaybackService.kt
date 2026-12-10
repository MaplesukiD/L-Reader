package com.github.maplesukid.lreader.hearbook.audio

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.github.maplesukid.lreader.hearbook.session.HearBookSession

/**
 * 听书前台服务（Media3 的 MediaSessionService）。
 *
 * 通知栏、锁屏、耳机线控共用同一个 MediaSession，不会出现两条通知。
 *
 * 按钮语义：
 *   - 上一章 / 下一章：自定义命令，直接调 HearBookSession
 *   - 播放 / 暂停：走播放器本身
 *   - 屏蔽了「上一首 / 下一首音频片段」（ExoPlayer 里那是"下一组几百字"，
 *     对用户没意义）
 */
@OptIn(UnstableApi::class)
class HearBookPlaybackService : MediaSessionService() {

    companion object {
        private const val ACTION_PREV_CHAPTER = "hearbook.cmd.PREV_CHAPTER"
        private const val ACTION_NEXT_CHAPTER = "hearbook.cmd.NEXT_CHAPTER"
        private const val ACTION_STOP_PLAYBACK = "hearbook.cmd.STOP_PLAYBACK"

        fun start(context: Context) {
            val intent = Intent(context, HearBookPlaybackService::class.java)
            try {
                context.startService(intent)
            } catch (_: IllegalStateException) {
                // 后台连播或锁屏切章时 startService 会受 Android 8+ 后台限制，降级为前台服务启动
                runCatching { androidx.core.content.ContextCompat.startForegroundService(context, intent) }
            } catch (_: Throwable) {
            }
        }

        fun stopService(context: Context) {
            runCatching {
                context.stopService(Intent(context, HearBookPlaybackService::class.java))
            }
        }
    }

    private var session: MediaSession? = null

    private val chapterCommands: List<CommandButton> by lazy {
        listOf(
            CommandButton.Builder()
                .setDisplayName("上一章")
                .setIconResId(android.R.drawable.ic_media_previous)
                .setSessionCommand(SessionCommand(ACTION_PREV_CHAPTER, Bundle.EMPTY))
                .build(),
            CommandButton.Builder()
                .setDisplayName("下一章")
                .setIconResId(android.R.drawable.ic_media_next)
                .setSessionCommand(SessionCommand(ACTION_NEXT_CHAPTER, Bundle.EMPTY))
                .build(),
            CommandButton.Builder()
                .setDisplayName("关闭")
                .setIconResId(android.R.drawable.ic_menu_close_clear_cancel)
                .setSessionCommand(SessionCommand(ACTION_STOP_PLAYBACK, Bundle.EMPTY))
                .build(),
        )
    }

    override fun onCreate() {
        super.onCreate()
        if (!HearBookSession.isInited) {
            HearBookSession.init(applicationContext)
        }
        val exo = HearBookSession.exoPlayerForService()
        if (exo == null) {
            // 播放器还没建好：先退出，等下次 ensureService() 再拉起来
            stopSelf()
            return
        }

        val callback = object : MediaSession.Callback {
            override fun onConnect(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
            ): MediaSession.ConnectionResult {
                // 去掉"上一首/下一首音频片段"，只留章节级按钮
                val playerCommands = Player.Commands.Builder()
                    .addAllCommands()
                    .remove(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .remove(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    .remove(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .remove(Player.COMMAND_SEEK_TO_NEXT)
                    .build()

                return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailablePlayerCommands(playerCommands)
                    .setCustomLayout(chapterCommands)
                    .build()
            }

            override fun onCustomCommand(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
                customCommand: SessionCommand,
                args: Bundle,
            ): ListenableFuture<SessionResult> {
                when (customCommand.customAction) {
                    ACTION_PREV_CHAPTER -> HearBookSession.prevChapter()
                    ACTION_NEXT_CHAPTER -> HearBookSession.nextChapter()
                    ACTION_STOP_PLAYBACK -> {
                        HearBookSession.stopAll()
                        stopSelf()
                    }
                }
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
        }

        session = runCatching {
            MediaSession.Builder(this, exo)
                .setCallback(callback)
                .setSessionActivity(
                    android.app.PendingIntent.getActivity(
                        this, 0,
                        android.content.Intent(this, com.github.maplesukid.lreader.compose.MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                                android.app.PendingIntent.FLAG_IMMUTABLE
                    )
                )
                .build()
        }.getOrNull()

        if (session == null) stopSelf()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 用户从最近任务划掉：还在播就继续，停了就退出
        if (!HearBookSession.play.value.playing) stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        runCatching { session?.release() }
        session = null
        super.onDestroy()
    }
}
