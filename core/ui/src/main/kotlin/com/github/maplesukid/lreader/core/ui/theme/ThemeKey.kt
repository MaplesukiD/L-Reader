package com.github.maplesukid.lreader.core.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * 主题标识：只保存稳定 key 与预览色，不携带任何字符串资源 ID。
 * 显示名由持有资源的模块（feature:settings）负责映射。
 */
enum class ThemeKey(val id: String, val swatch: Color) {
    DEFAULT("", green_seed),
    DYNAMIC_COLOR("dynamicColor", Color.Unspecified),
    GREEN("green", green_seed),
    RED("red", red_seed),
    PINK("pink", pink_seed),
    BLUE("blue", blue_seed),
    CYAN("cyan", cyan_seed),
    ORANGE("orange", orange_seed),
    PURPLE("purple", purple_seed),
    BROWN("brown", brown_seed),
    GRAY("gray", gray_seed);

    val index: Int get() = ordinal

    companion object {
        fun fromId(id: String): ThemeKey = entries.firstOrNull { it.id == id } ?: DEFAULT

        fun fromIndex(index: Int): ThemeKey = entries.getOrElse(index) { DEFAULT }

        /** 设置页选择列表使用的稳定顺序。 */
        fun ordered(): List<ThemeKey> = entries.toList()
    }
}
