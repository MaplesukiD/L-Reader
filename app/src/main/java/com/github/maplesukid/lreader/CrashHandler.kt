package com.github.maplesukid.lreader

import android.content.Context
import android.os.Build
import com.github.maplesukid.common.utils.ClipboardUtils
import com.github.maplesukid.lreader.hearbook.data.AppLog
import timber.log.Timber
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 全局崩溃捕获：先同步落盘，再同步复制到剪贴板，最后交回默认 handler。
 *
 * 落盘位置（filesDir，cache 会被系统清理，不能放 cache）：
 * - crash-last.txt：本次崩溃全文，覆盖写；
 * - crash-history.log：最近 5 次崩溃，追加写（分隔符切分，超了丢最旧的）。
 *
 * 崩溃时进程马上死：不能 post 到主线程（runOnUI 来不及执行），
 * 所以复制剪贴板也是同步调用；全部包 runCatching，落盘失败也不能挡住默认 handler。
 */
class CrashHandler(val context: Context) : Thread.UncaughtExceptionHandler {
    companion object {
        const val TAG = "CrashHandler"
        const val CRASH_LAST = "crash-last.txt"
        const val CRASH_HISTORY = "crash-history.log"
        /** history 里保留的最近崩溃次数 */
        const val HISTORY_KEEP = 5
        /** history 条目分隔符（正文里不会出现的前缀） */
        const val HISTORY_SEP = "\n===== CRASH =====\n"
    }

    private var mDefaultHandler = Thread.getDefaultUncaughtExceptionHandler()

    init {
        Thread.setDefaultUncaughtExceptionHandler(this)
    }

    override fun uncaughtException(t: Thread, e: Throwable) {
        handleException(t, e)
        mDefaultHandler?.uncaughtException(t, e)
    }

    private fun handleException(t: Thread, e: Throwable) {
        val versionName = BuildConfig.VERSION_NAME
        val versionCode = BuildConfig.VERSION_CODE
        val brand = Build.BRAND
        val device = Build.DEVICE
        val androidVersion = Build.VERSION.RELEASE
        val modelName = Build.MODEL

        Timber.tag(TAG).e(e, "$brand / $device / $modelName / $androidVersion\n$versionName ($versionCode)")

        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
        val body = buildString {
            appendLine("时间：$ts")
            appendLine("版本：$versionName ($versionCode)")
            appendLine("设备：$brand / $device / $modelName / Android $androidVersion")
            appendLine("线程：${t.name}")
            appendLine("崩溃详情：")
            appendLine(e.stackTraceToString())
            appendLine("---- 崩溃前最后 50 行日志 ----")
            val tail = runCatching { AppLog.recentLines(50) }.getOrDefault(emptyList())
            if (tail.isEmpty()) appendLine("（无）") else tail.forEach { appendLine(it) }
        }

        // 同步落盘：覆盖写本次 + 追加历史（只留最近 5 次）
        runCatching {
            File(context.filesDir, CRASH_LAST).writeText(body)
        }
        runCatching {
            val f = File(context.filesDir, CRASH_HISTORY)
            val old = if (f.isFile) runCatching { f.readText() }.getOrDefault("") else ""
            val entries = if (old.isBlank()) mutableListOf()
            else old.split(HISTORY_SEP).filter { it.isNotBlank() }.toMutableList()
            entries += body
            while (entries.size > HISTORY_KEEP) entries.removeAt(0)
            f.writeText(entries.joinToString(HISTORY_SEP))
        }

        // 同步复制到剪贴板：不投递到主线程（进程马上死，来不及执行）
        runCatching {
            ClipboardUtils.copyText("L-Reader 崩溃日志", body)
        }
    }
}
