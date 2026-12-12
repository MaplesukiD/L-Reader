package com.github.maplesukid.lreader

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.maplesukid.lreader.feature.settings.SettingsScreen
import com.github.maplesukid.lreader.feature.settings.SettingsUiState
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w411dp-h891dp")
class SettingsScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun settings() {
        composeRule.setContent {
            MaterialTheme {
                SettingsScreen(
                    state = SettingsUiState(),
                    onBack = {},
                    onFontSize = {},
                    onLineHeight = {},
                    onParagraphGap = {},
                    onThemeIndex = {},
                    onThemeAuto = {},
                    onReadMode = {},
                    onAutoPage = {},
                    onSpeed = {},
                    onSkipBrackets = {},
                    onAutoNext = {},
                    onPrefetchAhead = {},
                    onPoolChapters = {},
                    onCheckUpdate = {},
                )
            }
        }
        composeRule.onRoot().captureRoboImage()
    }
}
