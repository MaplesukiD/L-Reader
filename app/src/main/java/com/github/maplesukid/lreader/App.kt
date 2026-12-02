package com.github.maplesukid.lreader

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Process
import androidx.core.content.ContextCompat
import androidx.core.content.ContextCompat.startActivity
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.asImage
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.request.SuccessResult
import coil3.request.crossfade
import com.github.maplesukid.compose.widgets.AsyncCircleImageSettings
import com.github.maplesukid.database.hearbook.HearBookDatabase
import com.github.maplesukid.lreader.App.Companion.context
import com.github.maplesukid.lreader.constant.AppConst
import com.github.maplesukid.lreader.hearbook.HearBookSession
import com.petterp.floatingx.FloatingX
import com.petterp.floatingx.compose.enableComposeSupport
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlin.properties.Delegates
import kotlin.text.lowercase


val app: App
    inline get() = App.instance

@Suppress("DEPRECATION")
class App : Application() {
    companion object {
        const val TAG = "App"
        var instance: App by Delegates.notNull()
        val context: Context by lazy { instance }
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base.apply { AppLocale.setLocale(base) })
    }

    @SuppressLint("SdCardPath")
    @OptIn(DelicateCoroutinesApi::class, DelicateCoilApi::class)
    override fun onCreate() {
        super.onCreate()
        instance = this
        CrashHandler(this)

        // 一期不兼容旧数据：一次性清掉旧的 systts.db 与文件时代的 hearbook 目录
        HearBookDatabase.cleanupLegacy(this)

        // 上次进程被杀留下的半成品导入（chapterCount == 0）在这里清掉
        GlobalScope.launch {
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

    @SuppressLint("UnspecifiedImmutableFlag")
    fun restart() {
        val intent = packageManager.getLaunchIntentForPackage(packageName)!!
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
        startActivity(intent);
        //杀掉以前进程
        Process.killProcess(Process.myPid());
    }
}