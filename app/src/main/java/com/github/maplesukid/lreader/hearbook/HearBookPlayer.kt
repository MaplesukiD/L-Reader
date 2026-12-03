package com.github.maplesukid.lreader.hearbook

import android.content.Context
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * 组级播放器：一组一个 wav，边合成边 append 进播放列表。
 * 所有 ExoPlayer 操作都塞到主线程队列，调用顺序即执行顺序。
 * 带音频焦点 + 拔耳机自动暂停，不会再和别的 App 抢声音。
 */
class HearBookPlayer(context: Context) {

    private val ctx = context.applicationContext
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var player: ExoPlayer? = null
    private var pollJob: Job? = null
    private var needPrepare = true

    private val _playing = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = _playing

    private val _curGroup = MutableStateFlow(0)
    val curGroup: StateFlow<Int> = _curGroup

    /** 当前组内已播毫秒数 */
    private val _positionMs = MutableStateFlow(0)
    val positionMs: StateFlow<Int> = _positionMs

    private val _speed = MutableStateFlow(1f)
    val speed: StateFlow<Float> = _speed

    /** 本章最后一条播完（后面没有更多条目了） */
    var onEnded: (() -> Unit)? = null

    /** 组切换（高亮用） */
    var onGroupChanged: ((Int) -> Unit)? = null

    /** 播放出错（文件损坏 / 解码失败），别静默 */
    var onError: ((String) -> Unit)? = null

    fun setSpeed(speed: Float) {
        _speed.value = speed
        main.launch { runCatching { player?.setPlaybackSpeed(speed) } }
    }

    /** 音量（睡眠定时渐弱用），0f..1f */
    fun setVolume(volume: Float) {
        val v = volume.coerceIn(0f, 1f)
        main.launch { runCatching { player?.volume = v } }
    }

    /** 换章：清空列表但保留播放器 */
    fun reset() {
        main.launch {
            pollJob?.cancel()
            pollJob = null
            val p = player
            if (p != null) {
                runCatching {
                    p.pause()
                    p.clearMediaItems()
                    p.stop()
                }
            }
            needPrepare = true
            _curGroup.value = 0
            _positionMs.value = 0
            _playing.value = false
        }
    }

    fun append(file: File, metadata: MediaMetadata? = null) {
        main.launch {
            val p = ensurePlayer()
            runCatching {
                val item = MediaItem.Builder()
                    .setUri(Uri.fromFile(file))
                    .apply { if (metadata != null) setMediaMetadata(metadata) }
                    .build()
                p.addMediaItem(item)
                if (needPrepare) {
                    p.prepare()
                    needPrepare = false
                }
            }
        }
    }

    fun play() {
        main.launch {
            val p = ensurePlayer()
            runCatching {
                if (p.mediaItemCount <= 0) return@runCatching
                if (p.playbackState == Player.STATE_ENDED) return@runCatching
                p.play()
            }
        }
    }

    fun pause() {
        main.launch { runCatching { player?.pause() } }
    }

    fun seekToGroup(group: Int) {
        main.launch {
            val p = player ?: return@launch
            runCatching {
                if (p.mediaItemCount <= 0) return@runCatching
                val target = group.coerceIn(0, p.mediaItemCount - 1)
                p.seekTo(target, 0L)
                _curGroup.value = target
                _positionMs.value = 0
            }
        }
    }

    /** 组内定位（拖进度条用），offsetMs 会被夹到该组时长内 */
    fun seekInGroup(group: Int, offsetMs: Long) {
        main.launch {
            val p = player ?: return@launch
            runCatching {
                if (p.mediaItemCount <= 0) return@runCatching
                val target = group.coerceIn(0, p.mediaItemCount - 1)
                p.seekTo(target, offsetMs.coerceAtLeast(0L))
                _curGroup.value = target
            }
        }
    }

    fun itemCount(): Int = player?.mediaItemCount ?: 0

    fun currentGroup(): Int = player?.currentMediaItemIndex ?: 0

    /** 停止并释放播放器 */
    fun stop() {
        main.launch {
            pollJob?.cancel()
            pollJob = null
            runCatching { player?.release() }
            player = null
            needPrepare = true
            _playing.value = false
            _curGroup.value = 0
            _positionMs.value = 0
        }
    }

    fun release() = stop()

    private fun ensurePlayer(): ExoPlayer {
        player?.let { return it }
        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()
        val p = ExoPlayer.Builder(ctx)
            .setAudioAttributes(attrs, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
        runCatching { p.setPlaybackSpeed(_speed.value) }
        p.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _playing.value = isPlaying
                // 位置轮询跟着播放状态走：播才轮询，暂停/停止后零唤醒
                if (isPlaying) startPolling(p) else {
                    pollJob?.cancel()
                    pollJob = null
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val idx = p.currentMediaItemIndex
                _curGroup.value = idx
                onGroupChanged?.invoke(idx)
            }

            override fun onPlayerError(error: PlaybackException) {
                onError?.invoke(error.errorCodeName + ": " + (error.message ?: ""))
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) {
                    if (p.currentMediaItemIndex >= p.mediaItemCount - 1) {
                        _playing.value = false
                        onEnded?.invoke()
                    }
                }
            }
        })
        player = p
        needPrepare = true
        startPolling(p)
        return p
    }

    /** 给 MediaSessionService 用：确保底层 ExoPlayer 已创建 */
    fun ensureExo(): ExoPlayer = ensurePlayer()

    /**
     * 位置轮询：只有正在播放时才跑。
     * 原来一旦创建播放器就永久每 250ms 醒一次（暂停、退出阅读页也不停），
     * 每次都推动会话层重发播放状态 → 整个阅读页 4 次/秒全量重组。
     */
    private fun startPolling(p: ExoPlayer) {
        pollJob?.cancel()
        if (!p.isPlaying) return
        pollJob = main.launch {
            while (p.isPlaying) {
                runCatching {
                    _curGroup.value = p.currentMediaItemIndex.coerceAtLeast(0)
                    _positionMs.value = p.currentPosition.coerceAtLeast(0L).toInt()
                }
                delay(250)
            }
        }
    }
}
