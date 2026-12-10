package com.github.maplesukid.lreader

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.os.StrictMode
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.request.crossfade
import com.github.maplesukid.compose.widgets.AsyncCircleImageSettings
import com.github.maplesukid.database.hearbook.HearBookDatabase
import com.github.maplesukid.lreader.hearbook.session.HearBookSession
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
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
    @OptIn(DelicateCoroutinesApi::class, DelicateCoilApi::class)
    override fun onCreate() {
        super.onCreate()
        instance = this
        // 日志后端先装好：后面的初始化日志都要落盘
        com.github.maplesukid.lreader.hearbook.data.AppLog.init(this)
        CrashHandler(this)

        // debug 才开：主线程 IO/网络、泄漏的 closeable 全记 logcat。
        // penaltyLog 不弹窗不崩：真机走查时按日志修，修到 0 为止。
        // （LeakCanary 2.x 自动初始化，无需代码接入，debugImplementation 即生效）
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

        // 一期不兼容旧数据：一次性清掉旧的 systts.db 与文件时代的 hearbook 目录
        // 上次进程被杀留下的半成品导入（chapterCount == 0）在这里清掉
        GlobalScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { com.github.maplesukid.lreader.hearbook.data.AppSettings.get(this@App) }
            runCatching { HearBookDatabase.get(this@App).dao().cleanupIncompleteImports() }
        }

        // 退到后台：没开「后台播放」就暂停，别让声音在后台继续
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                HearBookSession.onAppBackgrounded()
            }
        })

        AsyncCircleImageSettings.interceptor = AsyncImageInterceptor

        SingletonImageLoader.setUnsafe(
            ImageLoader
                .Builder(context)
                .crossfade(true)
                .build()
        )
    }
}