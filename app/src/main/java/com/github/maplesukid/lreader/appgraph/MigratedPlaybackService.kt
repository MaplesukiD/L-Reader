package com.github.maplesukid.lreader.appgraph

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/** New playback service backed by AppGraph / PlaybackSession, not HearBookSession. */
class MigratedPlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val graph = AppGraphProvider.get(this)
        val exo = graph.player.ensureExo()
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
        mediaSession = MediaSession.Builder(this, exo)
            .setCallback(callback)
            .setSessionActivity(
                PendingIntent.getActivity(
                    this,
                    0,
                    Intent(this, MigratedActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            )
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }

    companion object {
        private const val ACTION_TOGGLE = "lreader.toggle"
        private const val ACTION_NEXT = "lreader.next"
        private const val ACTION_PREV = "lreader.prev"

        fun start(context: Context) {
            context.startService(Intent(context, MigratedPlaybackService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MigratedPlaybackService::class.java))
        }
    }
}
