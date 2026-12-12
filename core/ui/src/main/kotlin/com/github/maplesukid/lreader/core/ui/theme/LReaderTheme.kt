package com.github.maplesukid.lreader.core.ui.theme

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext

/**
 * 主题到配色方案的唯一映射。
 * 纯输入输出：主题 key + 明暗 + 动态取色开关，不读取任何全局配置。
 */
@Composable
fun themeColorScheme(
    theme: ThemeKey,
    darkTheme: Boolean,
    context: Context = LocalContext.current,
): ColorScheme = when (theme) {
    ThemeKey.DEFAULT -> defaultTheme(darkTheme)
    ThemeKey.DYNAMIC_COLOR -> dynamicColorTheme(darkTheme, context)
    ThemeKey.GREEN -> greenTheme(darkTheme)
    ThemeKey.RED -> redTheme(darkTheme)
    ThemeKey.PINK -> pinkTheme(darkTheme)
    ThemeKey.BLUE -> blueTheme(darkTheme)
    ThemeKey.CYAN -> cyanTheme(darkTheme)
    ThemeKey.ORANGE -> orangeTheme(darkTheme)
    ThemeKey.PURPLE -> purpleTheme(darkTheme)
    ThemeKey.BROWN -> brownTheme(darkTheme)
    ThemeKey.GRAY -> grayTheme(darkTheme)
}

/**
 * 应用根主题。调用方（:app）负责提供主题与明暗状态，库内不持有配置。
 */
@Composable
fun LReaderTheme(
    theme: ThemeKey = ThemeKey.DEFAULT,
    darkTheme: Boolean = isSystemInDarkTheme(),
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colorScheme = themeColorScheme(theme = theme, darkTheme = darkTheme)
    MaterialTheme(
        colorScheme = colorScheme.derivedContainers(),
        typography = Typography,
    ) {
        Surface(modifier = modifier, color = MaterialTheme.colorScheme.background) {
            content()
        }
    }
}
