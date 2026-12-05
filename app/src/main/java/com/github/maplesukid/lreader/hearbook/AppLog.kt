package com.github.maplesukid.lreader.hearbook

import android.content.Context
import android.util.Log
import com.github.maplesukid.lreader.BuildConfig
import timber.log.Timber
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 应用日志后端：Timber + 环形文件，替代 logback-android。
 *
 * - debug：logcat（DebugTree）+ 文件；
 * - release：只写文件（logcat 不刷用户设备日志）；
 * - 文件是简单的环形追加（超 512KB 丢最旧的四分之一），卸载自动清；
 * - [HearBookLog] 的每条记录都会顺手写一份进来，日志页照旧读内存。
 */
object AppLog {

    private const val FILE_NAME = "hearbook.log"
    private const val MAX_BYTES = 512 * 1024L

    fun init(context: Context) {
        if (Timber.forest().isNotEmpty()) return
        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }
        Timber.plant(
            FileTree(
                File(context.cacheDir, FILE_NAME),
                MAX_BYTES,
            ),
        )
    }

    fun file(context: Context): File = File(context.cacheDir, FILE_NAME)

    class FileTree(
        private val file: File,
        private val maxBytes: Long,
    ) : Timber.Tree() {

        private val dateFmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.getDefault())

        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
            // SimpleDateFormat 非线程安全：Timber 不保证串行，格式化必须加锁
            val ts = synchronized(dateFmt) { dateFmt.format(Date()) }
            val line = buildString {
                append(ts)
                append(' ')
                append(
                    when (priority) {
                        Log.VERBOSE -> 'V'
                        Log.DEBUG -> 'D'
                        Log.INFO -> 'I'
                        Log.WARN -> 'W'
                        Log.ERROR -> 'E'
                        else -> '?'
                    },
                )
                append(' ')
                append(tag ?: "-")
                append(": ")
                append(message)
                if (t != null) {
                    append('\n')
                    append(Log.getStackTraceString(t))
                }
                append('\n')
            }
            synchronized(this) {
                runCatching {
                    file.parentFile?.mkdirs()
                    file.appendText(line)
                    if (file.length() > maxBytes) trim()
                }
            }
        }

        /** 超限就把最旧的四分之一行丢掉：实现简单，崩溃前最后几百行一定在 */
        private fun trim() {
            val lines = try {
                file.readLines()
            } catch (_: Exception) {
                return
            }
            if (lines.isEmpty()) return
            val keep = lines.drop((lines.size / 4).coerceAtLeast(1))
            try {
                file.writeText(keep.joinToString("\n", postfix = "\n"))
            } catch (_: Exception) {
            }
        }
    }
}
