package com.github.maplesukid.lreader.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * 阅读页窗口效果：亮度 / 屏幕方向 / 全屏 / 状态栏明暗。
 * 全部是窗口级属性，离开阅读页时逐项恢复，不污染系统设置与其他页面。
 */
@Composable
fun ReaderWindowEffects(
    brightness: Int,
    orientation: Int,
    fullscreen: Boolean,
    nightMode: Boolean,
) {
    val view = LocalView.current
    DisposableEffect(brightness, orientation, fullscreen, nightMode) {
        val window = (view.context as? android.app.Activity)?.window
            ?: return@DisposableEffect onDispose {}
        val attrs = window.attributes
        val oldBrightness = attrs.screenBrightness
        if (brightness >= 0) {
            attrs.screenBrightness = (brightness / 100f).coerceIn(0.05f, 1f)
            window.attributes = attrs
        }
        val activity = view.context as? android.app.Activity
        val oldOrientation = activity?.requestedOrientation
        activity?.requestedOrientation = when (orientation) {
            1 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            2 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            else -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        val controller = WindowCompat.getInsetsController(window, view)
        val oldBehavior = controller.systemBarsBehavior
        val oldLightStatus = controller.isAppearanceLightStatusBars
        val oldLightNav = controller.isAppearanceLightNavigationBars
        controller.isAppearanceLightStatusBars = !nightMode
        controller.isAppearanceLightNavigationBars = !nightMode
        if (fullscreen) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            val restored = window.attributes
            restored.screenBrightness = oldBrightness
            window.attributes = restored
            if (oldOrientation != null) activity?.requestedOrientation = oldOrientation
            controller.systemBarsBehavior = oldBehavior
            controller.isAppearanceLightStatusBars = oldLightStatus
            controller.isAppearanceLightNavigationBars = oldLightNav
            if (fullscreen) controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}
