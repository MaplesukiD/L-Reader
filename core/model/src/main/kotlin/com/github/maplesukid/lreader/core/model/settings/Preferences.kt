package com.github.maplesukid.lreader.core.model.settings

/** Script conversion preference; storage uses [wireValue]. */
enum class Script(val wireValue: String) {
    ORIGINAL("orig"),
    SIMPLIFIED("hans"),
    TRADITIONAL("hant"),
    ;

    companion object {
        fun fromWire(value: String): Script =
            entries.firstOrNull { it.wireValue == value } ?: ORIGINAL
    }
}

/** Sleep timer mode; minutes/chapter/group are persisted as a preference value. */
enum class SleepMode {
    OFF,
    MINUTES,
    CHAPTER_END,
    GROUP_END,
}

/**
 * 阅读外观：渲染参数，不携带主题枚举/资源 ID。
 * feature:reader 只消费这些值，主题映射由 core:ui 完成。
 */
data class ReaderAppearance(
    val fontSize: Int = 18,
    val lineHeight: Int = 31,
    val paragraphGap: Int = 18,
    /** 0 = 内置默认，1 = 衬线，2 = 等宽；>2 = 已导入字体（配合 [fontPath]）。 */
    val fontFamily: Int = 0,
    val fontPath: String = "",
    /** 0 = 无纹理，1 = 柔光书页，2 = 宣纸微噪。 */
    val backgroundTexture: Int = 0,
    val textureOpacity: Int = 55,
    val backgroundImage: String = "",
    val backgroundOpacity: Int = 25,
    /** 1 覆盖 / 2 平移 / 3 无动画 / 4 上下 / 5 仿真。 */
    val pageMode: Int = 1,
    /** 0 = 滚动，1 = 分页。 */
    val readMode: Int = 0,
    val autoPage: Boolean = false,
    val autoPageSeconds: Int = 30,
    /** 亮度百分比 1..100；-1 = 跟随系统。 */
    val brightness: Int = -1,
    /** 0 跟随系统 / 1 竖屏 / 2 横屏。 */
    val orientation: Int = 0,
    val fullscreen: Boolean = false,
    val volumeKeys: Boolean = true,
    val themeIndex: Int = 1,
)

