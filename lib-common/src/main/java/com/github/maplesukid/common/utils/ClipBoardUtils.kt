package com.github.maplesukid.common.utils

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import splitties.init.appCtx

@Suppress("unused")
object ClipboardUtils {
    fun copyText(text: CharSequence?) {
        val cm = appCtx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(appCtx.packageName, text))
    }

    fun copyText(label: CharSequence?, text: CharSequence?) {
        val cm = appCtx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    fun clear() {
        val cm = appCtx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(null, ""))
    }

    val text: CharSequence
        get() {
            val cm =
                appCtx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = cm.primaryClip
            if (clip != null && clip.itemCount > 0) {
                val text = clip.getItemAt(0).coerceToText(appCtx)
                if (text != null) {
                    return text
                }
            }
            return ""
        }
}
