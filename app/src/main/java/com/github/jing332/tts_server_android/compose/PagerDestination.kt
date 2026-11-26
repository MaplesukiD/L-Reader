package com.github.jing332.tts_server_android.compose

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable

/**
 * 底部两个 tab：书架 / 设置。
 * 阅读流程收进书架：书架 → 目录 → 正文，返回逐级退回。
 */
sealed class PagerDestination(
    val index: Int,
    val label: String,
    val icon: @Composable () -> Unit = {},
) {
    companion object {
        val routes by lazy { listOf(Shelf, Settings) }
    }

    /** 书架：所有导入的书；打开后同一 tab 内进入目录 / 正文 */
    object Shelf : PagerDestination(0, "书架", {
        Icon(Icons.Filled.Home, contentDescription = null)
    })

    /** 设置 */
    object Settings : PagerDestination(1, "设置", {
        Icon(Icons.Filled.Settings, contentDescription = null)
    })
}

/** 设置页里的二级入口 */
object SettingsSubPage {
    const val NONE = 0
    const val TTS = 1
    const val LOGS = 2
    const val APP = 3
    const val QUEUE = 4
    const val AUDIO = 5
    const val OTHER = 6
}
