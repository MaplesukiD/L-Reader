package com.github.maplesukid.lreader

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.os.StrictMode
import com.github.maplesukid.lreader.di.AppGraphProvider
import com.github.maplesukid.lreader.log.AppLog
import kotlin.properties.Delegates

val app: App
    inline get() = App.instance

class App : Application() {
    companion object {
        const val TAG = "App"

        var instance: App by Delegates.notNull()

        val context: Context by lazy { instance }
    }

    @SuppressLint("SdCardPath")
    override fun onCreate() {
        super.onCreate()
        instance = this
        AppLog.init(this)
        CrashHandler(this)
        // 组合根在进程启动时创建一次，Activity/Service 共享同一实例
        AppGraphProvider.get(this)

        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectAll()
                    .penaltyLog()
                    .build(),
            )
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder()
                    .detectAll()
                    .penaltyLog()
                    .build(),
            )
        }
    }
}
