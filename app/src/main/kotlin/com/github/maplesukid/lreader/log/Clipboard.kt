package com.github.maplesukid.lreader.log

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

/**
 * 剪贴板写入：崩溃时同步调用，因此不依赖 Activity/主线程。
 */
object Clipboard {
    fun copyText(context: Context, label: String, text: CharSequence) {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        manager.setPrimaryClip(ClipData.newPlainText(label, text))
    }
}
