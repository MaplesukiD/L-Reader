package com.github.maplesukid.lreader

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.os.StrictMode
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.request.crossfade
import com.github.maplesukid.lreader.applog.AppLog
import com.github.maplesukid.lreader.appgraph.AppGraphProvider
import kotlin.properties.Delegates

val app: App
    inline get() = App.instance

@Suppress("DEPRECATION")
class App : Application() {
    companion object {
        const val TAG = "App"
        var instance: App by Delegates.notNull()
        val context: Context by lazy { instance }
    }

    @SuppressLint("SdCardPath")
    @OptIn(DelicateCoilApi::class)
    override fun onCreate() {
        super.onCreate()
        instance = this
        AppLog.init(this)
        CrashHandler(this)
        AppGraphProvider.get(this)

        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectAll()
                    .penaltyLog()
                    .build()
            )
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder()
                    .detectAll()
                    .penaltyLog()
                    .build()
            )
        }

        SingletonImageLoader.setUnsafe(
            ImageLoader.Builder(context)
                .crossfade(true)
                .build()
        )
    }
}
