package com.github.jing332.tts

/**
 * 全链路追踪。
 * 既打到 logcat（`adb logcat -s HB`），也能被上层接走显示在 App 内日志页。
 *
 * 用途：定位"到底是谁在念"——`SPEAK` 那条会带上完整调用栈。
 */
object TtsTrace {

    /** 上层（App）可以挂一个 sink 把日志收进自己的列表里 */
    @Volatile
    var listener: ((String) -> Unit)? = null

    fun log(msg: String, throwable: Throwable? = null) {
        android.util.Log.e("HB", msg, throwable)
        val sink = listener ?: return
        runCatching {
            if (throwable == null) {
                sink(msg)
            } else {
                val frames = throwable.stackTrace
                    .take(8)
                    .joinToString("\n") { "    at $it" }
                sink("$msg\n$frames")
            }
        }
    }
}
