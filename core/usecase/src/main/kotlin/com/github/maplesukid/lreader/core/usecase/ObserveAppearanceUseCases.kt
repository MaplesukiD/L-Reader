package com.github.maplesukid.lreader.core.usecase

import com.github.maplesukid.lreader.core.data.api.SettingsStore
import com.github.maplesukid.lreader.core.model.settings.ReaderAppearance
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** 阅读外观参数（字号/行高/段距/翻页方式/自动翻页），供 feature:reader 消费。 */
class ObserveReaderAppearanceUseCase(
    private val settings: SettingsStore,
) {
    operator fun invoke(): Flow<ReaderAppearance> = settings.reader.map { reader ->
        ReaderAppearance(
            fontSize = reader.fontSize,
            lineHeight = reader.lineHeight,
            paragraphGap = reader.paragraphGap,
            readMode = reader.readMode,
            autoPage = reader.autoPage,
            autoPageSeconds = reader.autoPageSeconds,
        )
    }
}

/** 应用根主题：index 对应 core:ui 的 ThemeKey 顺序。 */
class ObserveThemeUseCase(
    private val settings: SettingsStore,
) {
    operator fun invoke(): Flow<ThemePreference> = settings.reader.map { reader ->
        ThemePreference(index = reader.themeIndex, followSystemDark = reader.themeAuto)
    }
}

data class ThemePreference(
    val index: Int,
    val followSystemDark: Boolean,
)
