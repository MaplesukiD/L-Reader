package com.github.maplesukid.lreader.hearbook.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.github.maplesukid.lreader.hearbook.audio.BookCharacterEntry
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.DialogRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BookCharacterTabTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun toggleGenderRestoreAndDeleteCallbacksFireAccurately() {
        var characters by mutableStateOf(
            listOf(
                BookCharacterEntry(
                    name = "林清寒",
                    role = DialogRole.FEMALE,
                    isManual = true,
                    strongFemale = 0,
                    strongMale = 2,
                    hasAutoVotes = true,
                ),
                BookCharacterEntry(
                    name = "洛青舟",
                    role = DialogRole.MALE,
                    isManual = false,
                    strongMale = 5,
                    hasAutoVotes = true,
                ),
            )
        )
        val setRoleCalls = mutableListOf<Pair<String, DialogRole>>()
        val clearCalls = mutableListOf<String>()
        val removeCalls = mutableListOf<String>()

        composeRule.setContent {
            MaterialTheme {
                BookCharacterTab(
                    characters = characters,
                    scanning = false,
                    onScan = {},
                    onSetRole = { n, r -> setRoleCalls.add(n to r) },
                    onClearOverride = { n -> clearCalls.add(n) },
                    onRemove = { n -> removeCalls.add(n) },
                )
            }
        }

        composeRule.onNodeWithText("林清寒").assertIsDisplayed()
        composeRule.onNodeWithText("洛青舟").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("洛青舟设为女声").performClick()
        assertEquals(listOf("洛青舟" to DialogRole.FEMALE), setRoleCalls)

        composeRule.onNodeWithText("还原").performClick()
        assertEquals(listOf("林清寒"), clearCalls)

        composeRule.onNodeWithContentDescription("删除洛青舟").performClick()
        assertEquals(listOf("洛青舟"), removeCalls)
    }

    @Test
    fun addCharacterDialogSavesNewCharacterWithSelectedGender() {
        val added = mutableListOf<Pair<String, DialogRole>>()
        var scanClicked = false

        composeRule.setContent {
            MaterialTheme {
                BookCharacterTab(
                    characters = emptyList(),
                    scanning = false,
                    onScan = { scanClicked = true },
                    onSetRole = { n, r -> added.add(n to r) },
                    onClearOverride = {},
                    onRemove = {},
                )
            }
        }

        composeRule.onNodeWithText("扫描提取角色").performClick()
        assertTrue(scanClicked)

        composeRule.onNodeWithText("手动添加").performClick()
        composeRule.onNodeWithContentDescription("角色名输入框").performTextInput("苏晚")
        composeRule.onNodeWithText("男声").performClick()
        composeRule.onNodeWithText("保存").performClick()

        assertEquals(listOf("苏晚" to DialogRole.MALE), added)
    }
}
