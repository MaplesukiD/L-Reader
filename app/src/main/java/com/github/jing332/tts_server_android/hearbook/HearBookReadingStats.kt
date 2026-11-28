package com.github.jing332.tts_server_android.hearbook

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.map

/**
 * 阅读 / 收听时长统计（秒表模型：区间结算，误差 ≤15 秒）。
 *
 * 从 ReaderPane 里抽出来，避免阅读页承担统计逻辑。
 * 规则：
 *  - 正在播放 → 计入「收听」
 *  - 没在播放但屏幕在前台 → 计入「阅读」
 *  - 退到后台先结算一次，避免统计串味
 */
@Composable
fun ReadingStatsTracker(bookId: String) {
    val context = LocalContext.current
    val progress = remember { HearBookProgress(context) }

    var screenActive by remember { mutableStateOf(true) }
    var lastTick by remember { mutableStateOf(SystemClock.elapsedRealtime()) }

    val playing by HearBookSession.play
        .map { it.playing }
        .collectAsState(initial = false)

    fun settle() {
        val now = SystemClock.elapsedRealtime()
        val dt = ((now - lastTick) / 1000).toInt()
        lastTick = now
        if (dt <= 0) return
        if (playing) {
            progress.addListenSeconds(bookId, dt)
        } else if (screenActive) {
            progress.addReadSeconds(bookId, dt)
        }
    }

    val lifecycleOwner = context as? androidx.lifecycle.LifecycleOwner
    DisposableEffect(Unit) {
        val owner = lifecycleOwner
        if (owner == null) return@DisposableEffect onDispose { }
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> {
                    settle()
                    screenActive = false
                }

                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> {
                    lastTick = SystemClock.elapsedRealtime()
                    screenActive = true
                }

                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { runCatching { owner.lifecycle.removeObserver(observer) } }
    }

    // 每 15 秒结算一次
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(15_000)
            settle()
        }
    }

    // 播放 ↔ 暂停切换时立刻结算，避免阅读时间和收听时间混算
    LaunchedEffect(playing) { settle() }
}
