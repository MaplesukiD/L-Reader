package com.github.maplesukid.lreader.appgraph

import android.content.Context

/** Application-scoped graph shared by activities and the playback service. */
object AppGraphProvider {
    @Volatile
    private var instance: AppGraph? = null

    fun get(context: Context): AppGraph = instance ?: synchronized(this) {
        instance ?: AppGraph(context.applicationContext).also { instance = it }
    }

    fun peek(): AppGraph? = instance

    fun close() {
        synchronized(this) {
            instance?.close()
            instance = null
        }
    }
}
