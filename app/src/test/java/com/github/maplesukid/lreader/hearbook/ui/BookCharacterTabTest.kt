package com.github.maplesukid.lreader.hearbook.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.github.maplesukid.lreader.hearbook.audio.BookCharacterEntry
import com.github.maplesukid.lreader.hearbook.audio.CharacterGender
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

    @Test
    fun unknownTabSortsBySpeakerCountAndAliasDialogWorks() {
        val mergedCalls = mutableListOf<Pair<String, String>>()
        val splitCalls = mutableListOf<String>()
        var unspokenToggled = false
        val chars = listOf(
            BookCharacterEntry(
                name = "路人甲",
                role = DialogRole.MALE,
                isManual = false,
                speakerCount = 2,
                gender = CharacterGender.UNKNOWN,
            ),
            BookCharacterEntry(
                name = "褚澈",
                role = DialogRole.MALE,
                isManual = false,
                speakerCount = 12,
                gender = CharacterGender.UNKNOWN,
                aliases = listOf("阿澈"),
            ),
            BookCharacterEntry(
                name = "阿宝叔",
                role = DialogRole.MALE,
                isManual = false,
                speakerCount = 5,
                gender = CharacterGender.MALE,
            ),
        )
        composeRule.setContent {
            MaterialTheme {
                BookCharacterTab(
                    characters = chars,
                    scanning = false,
                    onScan = {},
                    onSetRole = { _, _ -> },
                    onClearOverride = {},
                    onRemove = {},
                    onToggleIncludeUnspoken = { unspokenToggled = it },
                    onMergeAlias = { a, t -> mergedCalls.add(a to t) },
                    onSplitAlias = { a -> splitCalls.add(a) },
                )
            }
        }

        // 切换到「待确认 2」，高发言主角 褚澈 应置顶且不显示已确认的 阿宝叔
        composeRule.onNodeWithText("待确认 2").performClick()
        val chuNode = composeRule.onNodeWithText("褚澈").fetchSemanticsNode()
        val passerNode = composeRule.onNodeWithText("路人甲").fetchSemanticsNode()
        assertTrue("高频待确认角色必须排在低频角色之前", chuNode.boundsInRoot.top < passerNode.boundsInRoot.top)
        assertEquals(0, composeRule.onAllNodesWithText("阿宝叔").fetchSemanticsNodes().size)

        // 点击「显示未开口」开关
        composeRule.onNodeWithText("显示未开口").performClick()
        assertTrue(unspokenToggled)

        // 打开别名管理弹窗并拆分「阿澈」
        composeRule.onNodeWithText("褚澈").performClick()
        composeRule.onNodeWithText("阿澈 ×").performClick()
        assertEquals(listOf("阿澈"), splitCalls)

        // 再次打开弹窗将「褚澈」合并到「主名甲」
        composeRule.onNodeWithText("褚澈").performClick()
        composeRule.onNodeWithText("输入目标主名以将「褚澈」并入").performTextInput("主名甲")
        composeRule.onNodeWithText("合并").performClick()
        assertEquals(listOf("褚澈" to "主名甲"), mergedCalls)
    }
}
