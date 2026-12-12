package com.github.maplesukid.lreader.service

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.github.maplesukid.lreader.di.AppGraphProvider
import com.github.maplesukid.lreader.log.AppLog
import com.github.maplesukid.lreader.ui.MainActivity
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * 前台播放服务（Media3）。只做 Android 生命周期与 MediaSession 适配：
 * 播放状态/命令都转发给 AppGraph 里的会话，不在这里 new Repository。
 */
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val graph = AppGraphProvider.get(this)
        val exo = runCatching { graph.player.ensureExo() }.getOrNull()
        if (exo == null) {
            AppLog.warn(TAG, "播放器不可用，服务退出")
            stopSelf()
            return
        }
        val callback = object : MediaSession.Callback {
            override fun onCustomCommand(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
                customCommand: SessionCommand,
                args: android.os.Bundle,
            ): ListenableFuture<SessionResult> {
                when (customCommand.customAction) {
                    ACTION_TOGGLE -> graph.playbackSession.togglePlayPause()
                    ACTION_NEXT -> graph.playbackSession.nextChapter()
                    ACTION_PREV -> graph.playbackSession.previousChapter()
                }
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
        }
        mediaSession = runCatching {
            MediaSession.Builder(this, exo)
                .setCallback(callback)
                .setSessionActivity(
                    PendingIntent.getActivity(
                        this,
                        0,
                        Intent(this, MainActivity::class.java),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                )
                .build()
        }.onFailure { AppLog.error(TAG, "MediaSession 创建失败", it) }.getOrNull()
        if (mediaSession == null) stopSelf()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        runCatching { mediaSession?.release() }
        mediaSession = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "PlaybackService"
        private const val ACTION_TOGGLE = "lreader.toggle"
        private const val ACTION_NEXT = "lreader.next"
        private const val ACTION_PREV = "lreader.prev"

        /**
         * 启动服务：前台场景直接 startService；
         * Android 8+ 后台限制抛 IllegalStateException 时降级为 startForegroundService。
         */
        fun start(context: Context) {
            val intent = Intent(context, PlaybackService::class.java)
            runCatching { context.startService(intent) }
                .recoverCatching { ContextCompat.startForegroundService(context, intent) }
                .onFailure { AppLog.warn(TAG, "启动播放服务失败：${it.message}") }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, PlaybackService::class.java)) }
        }
    }
}
