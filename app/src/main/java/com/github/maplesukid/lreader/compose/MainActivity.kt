package com.github.maplesukid.lreader.compose

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.github.maplesukid.common.utils.toast
import com.github.maplesukid.lreader.R
import com.github.maplesukid.lreader.compose.theme.AppTheme
import com.github.maplesukid.lreader.hearbook.session.HearBookViewModel

class MainActivity : ComposeActivity() {
    private val vm: HearBookViewModel by viewModels()

    /**
     * 音量键翻页：仅在纯阅读模式且正文无遮挡时（[vm.volumeKeysArmed]）于 dispatchKeyEvent 优先拦截，
     * 同时吞掉 ACTION_DOWN 与 ACTION_UP，避免 ComposeView/系统音频服务抢走或弹出音量条；
     * 听书模式 / 菜单打开时放行交还系统调媒体音量。
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if ((code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_UP) &&
            vm.volumeKeysArmed
        ) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                vm.pageTurnRequests.tryEmit(if (code == KeyEvent.KEYCODE_VOLUME_DOWN) 1 else -1)
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /**
     * 文件管理器/微信「用其他应用打开」：text/plain 直接导入（不弹预览，导完回书架）。
     * singleTask 下二次打开走 onNewIntent。
     */
    @Suppress("DEPRECATION")
    private fun handleOpenIntent(intent: Intent?) {
        val uri = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
            else -> null
        } ?: return
        vm.importExternal(uri)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOpenIntent(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        handleOpenIntent(intent)

        setContent {
            AppTheme {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) { // A13
                    val notificationLauncher = rememberLauncherForActivityResult(
                        contract = ActivityResultContracts.RequestPermission(),
                    ) {}
                    LaunchedEffect(Unit) {
                        if (ContextCompat.checkSelfPermission(
                                this@MainActivity,
                                Manifest.permission.POST_NOTIFICATIONS,
                            ) != PackageManager.PERMISSION_GRANTED
                        ) {
                            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                }

                MainScreen { finish() }
            }
        }
    }
}

@Composable
private fun MainScreen(finish: () -> Unit) {
    val context = LocalContext.current

    var lastBackDownTime by remember { mutableLongStateOf(0L) }
    BackHandler(enabled = true) {
        val duration = 2000
        SystemClock.elapsedRealtime().let {
            if (it - lastBackDownTime <= duration) {
                finish()
            } else {
                lastBackDownTime = it
                context.toast(R.string.app_down_again_to_exit)
            }
        }
    }
    MainPager()
}