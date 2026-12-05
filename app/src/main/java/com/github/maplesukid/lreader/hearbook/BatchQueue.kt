package com.github.maplesukid.lreader.hearbook

/** 批量导入队列：纯状态机，不碰文件/数据库，可单测 */
class BatchQueue {

    enum class Status { IDLE, GENERATING, DONE, FAILED, SKIPPED }

    data class Item(
        val key: String,
        val name: String,
        var status: Status = Status.IDLE,
        var done: Int = 0,
        var total: Int = 0,
        var error: String? = null,
        var chapters: Int = 0,
    )

    private val _items = mutableListOf<Item>()
    val items: List<Item> get() = _items

    var cancelled: Boolean = false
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
