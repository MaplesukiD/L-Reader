package com.github.maplesukid.lreader.ui.view

import androidx.lifecycle.ViewModel

class ErrorDialogViewModel : ViewModel() {
    internal val throwableList = mutableMapOf<String, Throwable>()
}