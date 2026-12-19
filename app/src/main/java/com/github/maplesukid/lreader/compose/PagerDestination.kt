package com.github.maplesukid.lreader.compose

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable

/**
 * 底部两个 tab：书架 / 我的。
 * 阅读流程收进书架：书架 → 目录 → 正文，返回逐级退回。
 * "我的"里是听书引擎、音频缓存/队列、日志、应用设置；阅读设置在正文抽屉里。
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

    /** 我的：代码里仍叫 Settings（路由/二级页都挂在这个名字下），只改用户看到的字 */
    object Settings : PagerDestination(1, "我的", {
        Icon(Icons.Filled.Person, contentDescription = null)
    })
}

/** 设置页里的二级入口 */
object SettingsSubPage {
    const val NONE = 0
    const val LOGS = 2
    const val APP = 3
    const val QUEUE = 4
    const val AUDIO = 5
    const val RULES = 6
    const val VOICES = 7
    const val CHARACTER_MODELS = 8
}
