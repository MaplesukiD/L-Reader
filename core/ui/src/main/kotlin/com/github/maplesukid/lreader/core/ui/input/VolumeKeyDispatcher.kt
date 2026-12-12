package com.github.maplesukid.lreader.core.ui.input

import android.view.KeyEvent

/**
 * 音量键翻页总线：由阅读页注册当前翻页回调，Activity.onKeyDown 优先分发。
 * 离开阅读页或暂停条件不满足时自动注销，不拦截其他页面的系统音量键。
 */
object VolumeKeyDispatcher {
    @Volatile
    private var handler: ((delta: Int) -> Boolean)? = null

    fun register(onTurnPage: (delta: Int) -> Boolean) {
        handler = onTurnPage
    }

    fun unregister() {
        handler = null
    }

    fun dispatch(keyCode: Int): Boolean {
        val h = handler ?: return false
        return when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> h(-1)
            KeyEvent.KEYCODE_VOLUME_DOWN -> h(1)
            else -> false
        }
    }
}
