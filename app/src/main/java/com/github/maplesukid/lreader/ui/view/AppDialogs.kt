package com.github.maplesukid.lreader.ui.view

import android.content.Context
import com.github.maplesukid.common.utils.runOnUI
import com.github.maplesukid.lreader.R

object AppDialogs {
    fun Context.displayErrorDialog(t: Throwable, title: String = getString(R.string.error)) {
        runOnUI {
            ErrorDialogActivity.start(this, title, t = t)
        }
    }
}