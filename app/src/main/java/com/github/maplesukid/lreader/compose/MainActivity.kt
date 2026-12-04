@file:Suppress("DEPRECATION")

package com.github.maplesukid.lreader.compose

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import android.view.KeyEvent
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.github.maplesukid.lreader.hearbook.HearBookViewModel
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.github.maplesukid.common.utils.toast
import com.github.maplesukid.lreader.R
import com.github.maplesukid.lreader.compose.theme.AppTheme
import com.github.maplesukid.lreader.conf.AppConfig
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberPermissionState
import io.github.oshai.kotlinlogging.KotlinLogging


fun Context.asAppCompatActivity(): AppCompatActivity {
    return this as? AppCompatActivity ?: error("Context is not an AppCompatActivity")
}

fun Context.asActivity(): Activity {
    return this as? Activity ?: error("Context is not an Activity")
}


class MainActivity : ComposeActivity() {
    private val vm: HearBookViewModel by viewModels()

    companion object {
        private const val TAG = "MainActivity"
        private val logger = KotlinLogging.logger(TAG)
    }

    /**
     * 音量键翻页：阅读页独占，不再依赖正文里的 focusRequester（搜索框、
     * 二级页打开时焦点在哪都能翻，以前是焦点丢了就失灵）。
     * 只有阅读页"认领"时才消费（[vm.volumeKeysArmed]），
     * 其他时候交还系统调音量。
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if ((keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP) &&
            vm.volumeKeysArmed
        ) {
            lifecycleScope.launch {
                vm.pageTurnRequests.emit(
                    if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) 1 else -1
                )
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    @OptIn(ExperimentalPermissionsApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            AppTheme {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) { // A13
                    val notificationPermission =
                        rememberPermissionState(permission = Manifest.permission.POST_NOTIFICATIONS)
                    if (!notificationPermission.status.isGranted) {
                        LaunchedEffect(notificationPermission) {
                            notificationPermission.launchPermissionRequest()
                        }
                    }
                }

                val excludeFromRecent by AppConfig.isExcludeFromRecent
                LaunchedEffect(excludeFromRecent) {
                    (application.getSystemService(ACTIVITY_SERVICE) as ActivityManager).let { manager ->
                        manager.appTasks.forEach { task ->
                            task?.setExcludeFromRecents(excludeFromRecent)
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