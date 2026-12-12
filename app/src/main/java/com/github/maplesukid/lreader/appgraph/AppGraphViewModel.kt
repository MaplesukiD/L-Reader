package com.github.maplesukid.lreader.appgraph

import android.app.Application
import androidx.lifecycle.AndroidViewModel

/** Keeps the composition root alive across configuration changes. */
class AppGraphViewModel(application: Application) : AndroidViewModel(application) {
    val graph: AppGraph = AppGraphProvider.get(application)

    override fun onCleared() {
        // Application-scoped graph; do not close on configuration/activity teardown.
    }
}
