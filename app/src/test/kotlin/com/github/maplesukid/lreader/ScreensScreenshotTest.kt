package com.github.maplesukid.lreader

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.book.BookSummary
import com.github.maplesukid.lreader.core.model.chapter.ChapterSummary
import com.github.maplesukid.lreader.core.model.playback.PlayState
import com.github.maplesukid.lreader.core.model.playback.PlaybackPhase
import com.github.maplesukid.lreader.core.model.settings.ReaderAppearance
import com.github.maplesukid.lreader.core.ui.theme.LReaderTheme
import com.github.maplesukid.lreader.feature.listen.ListenScreen
import com.github.maplesukid.lreader.feature.listen.ListenUiState
import com.github.maplesukid.lreader.feature.reader.ReaderScreen
import com.github.maplesukid.lreader.feature.reader.ReaderUiState
import com.github.maplesukid.lreader.feature.settings.SettingsScreen
import com.github.maplesukid.lreader.feature.settings.SettingsUiState
import com.github.maplesukid.lreader.feature.shelf.ShelfScreen
import com.github.maplesukid.lreader.feature.shelf.ShelfUiState
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 四个主页面截图基线：迁移/重构不应改变这些页面的结构与可读性。
 * 记录基线：./gradlew recordRoborazziAppDebug
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w411dp-h891dp")
class ScreensScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val books = listOf(
        BookSummary(
            id = BookId("b1"),
            title = "长夜余火",
            author = "爱潜水的乌贼",
            chapterCount = 312,
            totalChars = 1_284_000,
            group = "玄幻",
        ),
        BookSummary(
            id = BookId("b2"),
            title = "诡秘之主",
            author = "爱潜水的乌贼",
            chapterCount = 1432,
            totalChars = 4_600_000,
        ),
    )

    private val chapters = listOf(
        ChapterSummary(index = 0, title = "第一章 起点", chars = 3200, plannedGroups = 9),
        ChapterSummary(index = 1, title = "第二章 远行", chars = 3600, plannedGroups = 10),
    )

    private val playing = PlayState(chapter = 0, phase = PlaybackPhase.PLAYING)

    private fun capture(block: @Composable () -> Unit) {
        composeRule.setContent { LReaderTheme { block() } }
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    fun shelf() {
        capture {
            ShelfScreen(
                state = ShelfUiState(books = books, groups = listOf("玄幻")),
                onBookClick = {},
                onGroupSelected = {},
                onImportClick = {},
                onRefresh = {},
                onOpenSettings = {},
                onBookDetails = {},
            )
        }
    }

    @Test
    fun reader() {
        capture {
            ReaderScreen(
                state = ReaderUiState(
                    bookTitle = "长夜余火",
                    chapterTitle = "第一章 起点",
                    sentences = listOf(
                        "灰烬落在铁皮屋顶上，发出细碎的响声。",
                        "他抬头看向天边，那里有一道裂缝正在扩大。",
                    ),
                    paragraphs = listOf(0..0, 1..1),
                    paragraphTexts = listOf(
                        "灰烬落在铁皮屋顶上，发出细碎的响声。",
                        "他抬头看向天边，那里有一道裂缝正在扩大。",
                    ),
                    chapters = chapters,
                    appearance = ReaderAppearance(),
                    playing = true,
                ),
                currentSentence = 0,
                onBack = {},
                onPreviousChapter = {},
                onNextChapter = {},
                onChapterSelected = {},
                onPositionChanged = {},
                onSearch = {},
                onTogglePlay = {},
                onStartSelection = {},
                onDragSelection = { _, _ -> },
                onClearSelection = {},
                onUnderlineSelection = {},
                onCopySelection = {},
                onBookmarkSelection = {},
                onRemoveBookmark = {},
                onRemoveAnnotation = {},
            )
        }
    }

    @Test
    fun listen() {
        capture {
            ListenScreen(
                state = ListenUiState(
                    bookTitle = "长夜余火",
                    chapters = chapters,
                    play = playing,
                ),
                onBack = {},
                onChapterClick = {},
                onTogglePlay = {},
                onPreviousChapter = {},
                onNextChapter = {},
                onBatchDownload = {},
                onDownloadPack = {},
                onDeletePack = {},
                sleepMinutes = 15,
                onSleep = {},
            )
        }
    }

    @Test
    fun settings() {
        capture {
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
}
