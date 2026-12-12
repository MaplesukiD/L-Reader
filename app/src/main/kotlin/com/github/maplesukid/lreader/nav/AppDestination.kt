package com.github.maplesukid.lreader.nav

/**
 * 应用内唯一导航状态。
 *
 * 用可序列化字符串保存（rememberSaveable），进程重建后可以恢复到同一本书/章；
 * 路由定义留在 :app，feature 只接收回调。
 */
sealed interface AppDestination {

    data object Shelf : AppDestination

    data class Reader(val bookId: String) : AppDestination

    data class Listen(val bookId: String) : AppDestination

    data object Settings : AppDestination

    companion object {
        private const val SHELF = "shelf"
        private const val SETTINGS = "settings"
        private const val READER = "reader:"
        private const val LISTEN = "listen:"

        fun encode(destination: AppDestination): String = when (destination) {
            Shelf -> SHELF
            Settings -> SETTINGS
            is Reader -> READER + destination.bookId
            is Listen -> LISTEN + destination.bookId
        }

        fun decode(raw: String?): AppDestination {
            val value = raw.orEmpty()
            return when {
                value.startsWith(READER) -> Reader(value.removePrefix(READER))
                value.startsWith(LISTEN) -> Listen(value.removePrefix(LISTEN))
                value == SETTINGS -> Settings
                else -> Shelf
            }
        }
    }
}
