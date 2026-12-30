package com.github.maplesukid.lreader.hearbook.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.github.maplesukid.lreader.hearbook.audio.BookCharacterEntry
import com.github.maplesukid.lreader.hearbook.audio.CharacterGender
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.DialogRole
import com.github.maplesukid.tts.local.TtsModels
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

        composeRule.setContent {
            MaterialTheme {
                BookCharacterTab(
                    characters = emptyList(),
                    onSetRole = { n, r -> added.add(n to r) },
                    onClearOverride = {},
                    onRemove = {},
                )
            }
        }

        assertEquals(0, composeRule.onAllNodesWithText("扫描提取角色").fetchSemanticsNodes().size)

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
        val chars = listOf(
            BookCharacterEntry(
                name = "路人甲",
                role = null,
                isManual = false,
                speakerCount = 2,
                gender = CharacterGender.UNKNOWN,
            ),
            BookCharacterEntry(
                name = "褚澈",
                role = null,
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
                    onSetRole = { _, _ -> },
                    onClearOverride = {},
                    onRemove = {},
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
        assertEquals("不再展示冗余的显示未开口开关", 0, composeRule.onAllNodesWithText("显示未开口").fetchSemanticsNodes().size)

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

    @Test
    fun characterVoiceBindingDialogAndRegenerateBannerWork() {
        val voiceCalls = mutableListOf<Pair<String, String?>>()
        var regenCount = 0
        var dismissCount = 0
        val chars = listOf(
            BookCharacterEntry(
                name = "许七安",
                role = DialogRole.MALE,
                isManual = true,
                speakerCount = 20,
                voiceModelId = null,
            ),
            BookCharacterEntry(
                name = "林清寒",
                role = DialogRole.FEMALE,
                isManual = true,
                speakerCount = 8,
                voiceModelId = TtsModels.FEMALE_YOUNG,
            ),
        )
        composeRule.setContent {
            MaterialTheme {
                BookCharacterTab(
                    characters = chars,
                    onSetRole = { _, _ -> },
                    onClearOverride = {},
                    onRemove = {},
                    availableVoices = listOf(
                        TtsModels.MALE_EMOTION to "情绪男声",
                        TtsModels.FEMALE_YOUNG to "清亮女声",
                    ),
                    onSetVoice = { n, m -> voiceCalls.add(n to m) },
                    regenerateChapterIndex = 4,
                    onRegenerateChapter = { regenCount++ },
                    onDismissRegenerate = { dismissCount++ },
                )
            }
        }

        // 已绑定专属音色的角色行应展示「专属：清亮女声」
        composeRule.onNodeWithText("专属：清亮女声 · 已手动添加").assertIsDisplayed()

        // 顶部一键重合成当前章提示条应展示并响应点击
        composeRule.onNodeWithText("角色表已更新 · 重合成第 5 章？").assertIsDisplayed()
        composeRule.onNodeWithText("立即刷新").performClick()
        assertEquals(1, regenCount)
        composeRule.onNodeWithText("稍后").performClick()
        assertEquals(1, dismissCount)

        // 打开「许七安」设置弹窗绑定专属情绪男声，再切回跟随默认
        composeRule.onNodeWithText("许七安").performClick()
        composeRule.onNodeWithText("情绪男声").performClick()
        composeRule.onNodeWithText("跟随默认").performClick()
        assertEquals(
            listOf("许七安" to TtsModels.MALE_EMOTION, "许七安" to null),
            voiceCalls,
        )
    }

    @Test
    fun minorFilterOneTapCleanAndQuickAliasMergeChipsWork() {
        val batchRemoved = mutableListOf<List<String>>()
        val mergedCalls = mutableListOf<Pair<String, String>>()
        val chars = listOf(
            BookCharacterEntry(
                name = "许七安",
                role = DialogRole.MALE,
                isManual = false,
                speakerCount = 15,
                mentionCount = 30,
                isMinor = false,
            ),
            BookCharacterEntry(
                name = "许宁宴",
                role = null,
                isManual = false,
                speakerCount = 3,
                mentionCount = 5,
                gender = CharacterGender.UNKNOWN,
                isMinor = false,
            ),
            BookCharacterEntry(
                name = "白衣少女",
                role = DialogRole.FEMALE,
                isManual = false,
                speakerCount = 0,
                mentionCount = 1,
                isMinor = true,
            ),
            BookCharacterEntry(
                name = "大管家",
                role = null,
                isManual = false,
                speakerCount = 0,
                mentionCount = 2,
                gender = CharacterGender.UNKNOWN,
                kind = "ROLE",
                isMinor = true,
            ),
        )
        composeRule.setContent {
            MaterialTheme {
                BookCharacterTab(
                    characters = chars,
                    onSetRole = { _, _ -> },
                    onClearOverride = {},
                    onRemove = {},
                    onMergeAlias = { a, t -> mergedCalls.add(a to t) },
                    onRemoveBatch = { names -> batchRemoved.add(names) },
                )
            }
        }

        // 默认仅展示 2 名核心角色，隐藏 2 条未开口次要条目
        composeRule.onNodeWithText("核心 2").assertIsDisplayed()
        composeRule.onNodeWithText("许七安").assertIsDisplayed()
        composeRule.onNodeWithText("许宁宴").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithText("白衣少女").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("大管家").fetchSemanticsNodes().size)

        // 点击「次要 2」展开查看次要条目，再点「隐藏次要 2」收起
        composeRule.onNodeWithText("次要 2").performClick()
        composeRule.onNodeWithText("白衣少女").assertIsDisplayed()
        // 第二条次要项位于测试视口下方，滚动 LazyColumn 后应可见
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("大管家"))
        composeRule.onNodeWithText("大管家").assertIsDisplayed()
        composeRule.onNodeWithText("隐藏次要 2").performClick()
        assertEquals(0, composeRule.onAllNodesWithText("白衣少女").fetchSemanticsNodes().size)

        // 点击「许宁宴」弹窗，直接点快捷主名 Chip「许七安」一键合并（免手打）
        composeRule.onNodeWithText("许宁宴").performClick()
        composeRule.onNodeWithText("快捷选择并入主名：").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("快捷并入许七安").performClick()
        composeRule.onNodeWithText("合并").performClick()
        assertEquals(listOf("许宁宴" to "许七安"), mergedCalls)

        // 点击「清理次要」弹窗确认，触发批量屏蔽回调
        composeRule.onNodeWithText("清理次要").performClick()
        composeRule.onNodeWithText("一键清理次要条目").assertIsDisplayed()
        composeRule.onNodeWithText("确认清理").performClick()
        assertEquals(listOf(listOf("白衣少女", "大管家")), batchRemoved)
    }
}
