package com.github.maplesukid.lreader.log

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
 * - 文件放在 filesDir（cache 会被系统清理，崩溃日志不能丢）；
 * - 文件是简单的环形追加（超 512KB 丢最旧的四分之一），卸载自动清；
 * - 诊断事件（core:diagnostics 的 sink）与崩溃模块都会写一份进来。
 */
object AppLog {

    private const val FILE_NAME = "lreader.log"
    private const val MAX_BYTES = 512 * 1024L
    private val HEADER_RE = Regex("""^(\d{2}-\d{2}) \d{2}:\d{2}:\d{2}\.\d{3} ([VDIWE?]) .*""")

    /** 落盘文件句柄与写锁：崩溃时 [recentLines] 与 FileTree.trim() 共用同一把锁 */
    @Volatile
    private var logFile: File? = null
    private val fileLock = Any()

    @Volatile
    private var lastPruneDay: String = ""

    private fun todayMmDd(): String =
        SimpleDateFormat("MM-dd", Locale.getDefault()).format(Date())

    private fun isRecordError(lines: List<String>): Boolean {
        val head = lines.firstOrNull() ?: return false
        val m = HEADER_RE.matchEntire(head)
        if (m != null && m.groupValues[2] == "E") return true
        return lines.any {
            it.contains(" E ") || it.contains("ERROR") ||
                it.contains("Exception") || it.contains("FATAL") ||
                it.contains("Caused by")
        }
    }

    private fun groupRecords(raw: List<String>): List<List<String>> {
        val records = ArrayList<MutableList<String>>()
        for (line in raw) {
            if (HEADER_RE.matches(line) || records.isEmpty()) {
                records.add(mutableListOf(line))
            } else {
                records.last().add(line)
            }
        }
        return records
    }

    private fun filterRecordsLocked(file: File, keep: (List<String>) -> Boolean) {
        if (!file.isFile) return
        val raw = runCatching { file.readLines() }.getOrNull() ?: return
        if (raw.isEmpty()) return

        var changed = false
        val kept = ArrayList<String>(raw.size)
        for (rec in groupRecords(raw)) {
            if (keep(rec)) {
                kept.addAll(rec)
            } else {
                changed = true
            }
        }
        if (changed) {
            runCatching {
                if (kept.isEmpty()) file.writeText("")
                else file.writeText(kept.joinToString("\n", postfix = "\n"))
            }
        }
    }

    /**
     * 清理跨日非错误日志：仅保留「今日」INFO/WARN 等普通日志，次日自动清除；
     * 历史 ERROR（含堆栈）永久保留不主动清理。
     */
    internal fun pruneHistoryNonErrorsLocked(file: File, today: String = todayMmDd()) {
        filterRecordsLocked(file) { rec ->
            val m = HEADER_RE.matchEntire(rec[0])
            val recDay = m?.groupValues?.getOrNull(1)
            isRecordError(rec) || recDay == null || recDay == today
        }
    }

    /** 仅清空普通日志（保留全部 ERROR/异常堆栈记录） */
    fun clearNormal(context: Context) {
        val f = logFile ?: File(context.applicationContext.filesDir, FILE_NAME).also { logFile = it }
        synchronized(fileLock) {
            filterRecordsLocked(f) { rec -> isRecordError(rec) }
        }
    }

    /** 仅清空错误日志（保留今日 INFO/WARN 普通日志） */
    fun clearErrors(context: Context) {
        val f = logFile ?: File(context.applicationContext.filesDir, FILE_NAME).also { logFile = it }
        synchronized(fileLock) {
            filterRecordsLocked(f) { rec -> !isRecordError(rec) }
        }
    }

    fun pruneIfNeeded(context: Context) {
        val f = logFile ?: File(context.applicationContext.filesDir, FILE_NAME).also { logFile = it }
        val today = todayMmDd()
        if (lastPruneDay != today) {
            synchronized(fileLock) {
                pruneHistoryNonErrorsLocked(f, today)
                lastPruneDay = today
            }
        }
    }

    fun init(context: Context) {
        pruneIfNeeded(context)
        if (Timber.forest().isNotEmpty()) return
        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }
        val f = logFile ?: File(context.applicationContext.filesDir, FILE_NAME).also { logFile = it }
        Timber.plant(
            FileTree(
                f,
                MAX_BYTES,
            ),
        )
    }

    fun file(context: Context): File = File(context.filesDir, FILE_NAME)

    /** 结构化日志入口：业务模块只依赖 core:diagnostics，app 侧负责落盘。 */
    fun info(tag: String, message: String) {
        Timber.tag(tag.ifBlank { "LReader" }).i(message)
    }

    fun warn(tag: String, message: String) {
        Timber.tag(tag.ifBlank { "LReader" }).w(message)
    }

    fun error(tag: String, message: String, error: Throwable? = null) {
        if (error == null) {
            Timber.tag(tag.ifBlank { "LReader" }).e(message)
        } else {
            Timber.tag(tag.ifBlank { "LReader" }).e(error, message)
        }
    }

    /**
     * 取日志文件最后 [n] 行（给 [CrashHandler] 拼崩溃上下文用）。
     * 文件不存在/读失败返回空列表，不抛。
     */
    fun recentLines(n: Int): List<String> {
        val f = logFile ?: return emptyList()
        if (n <= 0 || !f.isFile) return emptyList()
        return synchronized(fileLock) {
            runCatching {
                val lines = f.readLines()
                if (lines.size <= n) lines else lines.takeLast(n)
            }.getOrDefault(emptyList())
        }
    }

    class FileTree(
        private val file: File,
        private val maxBytes: Long,
    ) : Timber.Tree() {

        private val dateFmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.getDefault())

        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
            // SimpleDateFormat 非线程安全：Timber 不保证串行，格式化必须加锁
            val now = Date()
            val ts = synchronized(dateFmt) { dateFmt.format(now) }
            val today = ts.take(5)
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
            synchronized(fileLock) {
                runCatching {
                    file.parentFile?.mkdirs()
                    if (lastPruneDay != today) {
                        pruneHistoryNonErrorsLocked(file, today)
                        lastPruneDay = today
                    }
                    file.appendText(line)
                    if (file.length() > maxBytes) trim()
                }
            }
        }

        /** 超限优先淘汰最旧的非错误行，尽力保留历史 ERROR 记录 */
        private fun trim() {
            val lines = try {
                file.readLines()
            } catch (_: Exception) {
                return
            }
            if (lines.isEmpty()) return
            val records = groupRecords(lines)
            val dropTarget = (lines.size / 4).coerceAtLeast(1)
            var dropped = 0
            val out = ArrayList<String>(lines.size)
            for (rec in records) {
                if (dropped < dropTarget && !isRecordError(rec)) {
                    dropped += rec.size
                } else {
                    out.addAll(rec)
                }
            }
            val finalLines = if (dropped > 0) out else lines.drop(dropTarget)
            try {
                file.writeText(finalLines.joinToString("\n", postfix = "\n"))
            } catch (_: Exception) {
            }
        }
    }
}
