package com.github.maplesukid.lreader.hearbook.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 批量导入队列：纯状态机，不碰文件/数据库，可单测。
 *
 * 进度必须进 Compose 快照（mutableStateListOf + mutableStateOf）：
 * 原来是普通 var，status/done 改了界面收不到变更，
 * 进度条只会在最后 batchRunning 翻转时刷新一次。
 */
class BatchQueue {

    enum class Status { IDLE, GENERATING, DONE, FAILED, SKIPPED }

    class Item(
        val key: String,
        val name: String,
        status: Status = Status.IDLE,
    ) {
        var status by mutableStateOf(status)
        var done by mutableIntStateOf(0)
        var total by mutableIntStateOf(0)
        var error: String? by mutableStateOf(null)
        var chapters by mutableIntStateOf(0)
    }

    private val _items = mutableStateListOf<Item>()
    val items: List<Item> get() = _items

    var cancelled: Boolean by mutableStateOf(false)
        private set

    fun enqueue(entries: List<Pair<String, String>>) {
        _items.clear()
        cancelled = false
        entries.forEach { (key, name) -> _items.add(Item(key, name)) }
    }

    /** 下一个待处理的；已取消或没有返回 null */
    fun nextPending(): Item? =
        if (cancelled) null else _items.firstOrNull { it.status == Status.IDLE }

    /** 取消：剩下的 IDLE 直接标跳过，调用方不再取新任务 */
    fun cancelRest() {
        cancelled = true
        _items.filter { it.status == Status.IDLE }.forEach { it.status = Status.SKIPPED }
    }

    val doneCount: Int get() = _items.count { it.status == Status.DONE }
    val failedCount: Int get() = _items.count { it.status == Status.FAILED }

    fun clear() {
        _items.clear()
        cancelled = false
    }
}
