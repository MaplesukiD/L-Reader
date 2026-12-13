package com.github.maplesukid.lreader.hearbook.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import timber.log.Timber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 听书运行日志：合成失败、引擎错误、播放错误、导入异常都往这里写，
 * 顶部导航的「日志」页直接读它，别再静默失败。
 */
object HearBookLog {

    enum class Level { INFO, WARN, ERROR }

    data class Entry(
        val time: Long,
        val level: Level,
        val tag: String,
        val message: String,
    ) {
        fun timeText(): String =
            SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(time))
    }

    private const val MAX = 300

    private val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())

    private fun dayOf(time: Long): String = synchronized(dayFmt) { dayFmt.format(Date(time)) }

    private val _entries = MutableStateFlow<List<Entry>>(emptyList())

    /** 新的在最前面 */
    val entries: StateFlow<List<Entry>> = _entries

    fun add(level: Level, tag: String, message: String) {
        val now = System.currentTimeMillis()
        val today = dayOf(now)
        val e = Entry(now, level, tag, message)
        _entries.update { list ->
            val retained = list.filter { it.level == Level.ERROR || dayOf(it.time) == today }
            (listOf(e) + retained).take(MAX)
        }
        // 同步写一份给 Timber（logcat + 环形文件）：日志页照旧读内存，这里只管落盘
        when (level) {
            Level.INFO -> Timber.tag(tag.ifBlank { "HearBook" }).i(message)
            Level.WARN -> Timber.tag(tag.ifBlank { "HearBook" }).w(message)
            Level.ERROR -> Timber.tag(tag.ifBlank { "HearBook" }).e(message)
        }
    }

    fun info(tag: String, message: String) = add(Level.INFO, tag, message)

    fun warn(tag: String, message: String) = add(Level.WARN, tag, message)

    fun error(tag: String, message: String) = add(Level.ERROR, tag, message)

    fun clearNormal() {
        _entries.update { list -> list.filter { it.level == Level.ERROR } }
    }

    fun clearErrors() {
        _entries.update { list -> list.filter { it.level != Level.ERROR } }
    }

    fun clear() {
        _entries.value = emptyList()
    }

    fun errorCount(): Int = _entries.value.count { it.level == Level.ERROR }
}
