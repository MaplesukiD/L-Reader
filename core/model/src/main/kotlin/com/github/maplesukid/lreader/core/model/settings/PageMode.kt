package com.github.maplesukid.lreader.core.model.settings

/** 翻页方式：与设置项 `pageMode` 一一对应。 */
enum class PageMode(val value: Int) {
    COVER(1),
    SLIDE(2),
    NONE(3),
    VERTICAL(4),
    CURL(5),
    ;

    companion object {
        fun of(value: Int): PageMode = entries.firstOrNull { it.value == value } ?: COVER
    }
}
