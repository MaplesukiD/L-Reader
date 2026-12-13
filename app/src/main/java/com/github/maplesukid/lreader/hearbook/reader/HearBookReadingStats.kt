package com.github.maplesukid.lreader.hearbook.reader

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import com.github.maplesukid.lreader.hearbook.data.HearBookProgress
import com.github.maplesukid.lreader.hearbook.session.HearBookViewModel

/**
 * 阅读 / 收听时长统计（秒表模型：区间结算，误差 ≤15 秒）。
 *
 * 从 ReaderPane 里抽出来，避免阅读页承担统计逻辑。
 * 规则：
 *  - 正在播放 → 计入「收听」
 *  - 没在播放但屏幕在前台 → 计入「阅读」
 *  - 退到后台先结算一次，避免统计串味
 *
 * 落库走 [HearBookProgress.addReadSeconds] / [HearBookProgress.addListenSeconds]，
 * 它们现在是 suspend（daily_stats 表），所以结算用组合作用域起协程，不阻塞 UI。
 */
@Composable
fun ReadingStatsTracker(bookId: String) {
    val vm: HearBookViewModel = viewModel()
    val context = LocalContext.current
    val progress = remember { HearBookProgress(context) }
    val scope = rememberCoroutineScope()

    var screenActive by remember { mutableStateOf(true) }
    var lastTick by remember { mutableStateOf(SystemClock.elapsedRealtime()) }

    val playState by vm.play.collectAsState()
    // 结算函数会被 15s 循环和 lifecycle 长期持有，必须读最新值而不是首次组合的闭包
    val playingNow = androidx.compose.runtime.rememberUpdatedState(playState.playing)

    fun settle() {
        val now = SystemClock.elapsedRealtime()
        val dt = ((now - lastTick) / 1000).toInt()
        lastTick = now
        if (dt <= 0) return
        val listening = playingNow.value
        val reading = screenActive
        scope.launch {
            if (listening) progress.addListenSeconds(bookId, dt)
            else if (reading) progress.addReadSeconds(bookId, dt)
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
    LaunchedEffect(playState.playing) { settle() }
}
