package com.github.maplesukid.lreader.conf

import com.funny.data_saver.core.DataSaverConverter.registerTypeConverters
import com.funny.data_saver.core.DataSaverPreferences
import com.funny.data_saver.core.mutableDataSaverStateOf
import com.github.maplesukid.lreader.app
import com.github.maplesukid.lreader.compose.theme.AppTheme

object AppConfig {
    init {
        registerTypeConverters(
            save = { it.id },
            restore = { value ->
                AppTheme.values().find { it.id == value } ?: AppTheme.DEFAULT
            }
        )
    }

    private val dataSaverPref = DataSaverPreferences(app.getSharedPreferences("app", 0))

    val theme = mutableDataSaverStateOf(
        dataSaverInterface = dataSaverPref,
        key = "theme",
        initialValue = AppTheme.DEFAULT
    )
}
