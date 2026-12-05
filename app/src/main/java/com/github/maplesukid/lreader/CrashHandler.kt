package com.github.maplesukid.lreader

import android.content.Context
import android.os.Build
import com.github.maplesukid.common.utils.ClipboardUtils
import com.github.maplesukid.common.utils.longToast
import com.github.maplesukid.common.utils.runOnUI
import com.github.maplesukid.lreader.constant.AppConst
import timber.log.Timber
import java.time.LocalDateTime


class CrashHandler(val context: Context) : Thread.UncaughtExceptionHandler {
    companion object{
        const val TAG = "CrashHandler"
    }
    private var mDefaultHandler = Thread.getDefaultUncaughtExceptionHandler()

    init {
        Thread.setDefaultUncaughtExceptionHandler(this)
    }

    override fun uncaughtException(t: Thread, e: Throwable) {
        handleException(e)
        mDefaultHandler?.uncaughtException(t, e)
    }

    private fun handleException(e: Throwable) {
        val versionName = BuildConfig.VERSION_NAME
        val versionCode = BuildConfig.VERSION_CODE
        val brand = Build.BRAND
        val device = Build.DEVICE
        val androidVersion = Build.VERSION.RELEASE
        val modelName = Build.MODEL

        Timber.tag(TAG).e(e, "$brand / $device / $modelName / $androidVersion\n$versionName ($versionCode)")
        if (BuildConfig.DEBUG) return

        context.longToast("L-Reader 已崩溃，稍后会把日志复制到剪贴板")
        val log = "\n${LocalDateTime.now()}" +
                "\n版本代码：${AppConst.appInfo.versionCode}， 版本名称：${AppConst.appInfo.versionName}\n" +
                "崩溃详情：\n${e.stackTraceToString()}"

        runOnUI {
            ClipboardUtils.copyText("L-Reader 崩溃日志", log)
            context.longToast("已将日志复制到剪贴板")
        }
    }
}