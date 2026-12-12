package com.github.maplesukid.lreader.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.github.maplesukid.lreader.di.AppGraphProvider
import com.github.maplesukid.lreader.nav.AppNavHost
import com.github.maplesukid.lreader.core.ui.input.VolumeKeyDispatcher
import com.github.maplesukid.lreader.core.ui.theme.LReaderTheme
import com.github.maplesukid.lreader.core.ui.theme.ThemeKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 唯一 Activity：组装主题与导航壳，业务状态在 AppGraph 里。
 * 同时接收外部 text/plain 打开（VIEW/SEND）。
 */
class MainActivity : ComponentActivity() {

    private val incomingUri = MutableStateFlow<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val graph = AppGraphProvider.get(this)
        incomingUri.value = extractUri(intent)
        val incoming: StateFlow<Uri?> = incomingUri.asStateFlow()

        setContent {
            val themeFlow = remember(graph) { graph.observeTheme() }
            val theme by themeFlow.collectAsState(initial = null)
            val darkTheme = theme?.followSystemDark == true && isSystemInDarkTheme()
            LReaderTheme(
                theme = ThemeKey.fromIndex(theme?.index ?: ThemeKey.DEFAULT.index),
                darkTheme = darkTheme,
            ) {
                AppNavHost(graph = graph, incoming = incoming)
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (VolumeKeyDispatcher.dispatch(keyCode)) return true
        return super.onKeyDown(keyCode, event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        incomingUri.value = extractUri(intent)
    }

    private fun extractUri(intent: Intent?): Uri? = when (intent?.action) {
        Intent.ACTION_VIEW -> intent.data
        Intent.ACTION_SEND -> @Suppress("DEPRECATION")
        intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
        else -> null
    }
}
