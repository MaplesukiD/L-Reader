package com.github.maplesukid.lreader.hearbook

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import splitties.init.injectAsAppCtx
import java.io.File
import com.github.maplesukid.lreader.hearbook.ui.BatchImportActions
import com.github.maplesukid.lreader.hearbook.ui.BatchImportBody
import com.github.maplesukid.lreader.hearbook.ui.BatchImportTitle
import com.github.maplesukid.lreader.hearbook.data.BatchQueue
import com.github.maplesukid.lreader.hearbook.data.BookMeta
import com.github.maplesukid.lreader.hearbook.data.ChapterMeta
import com.github.maplesukid.lreader.hearbook.ui.ChapterPane
import com.github.maplesukid.lreader.hearbook.data.HearBookProgress
import com.github.maplesukid.lreader.hearbook.data.ImportPlanChapter
import com.github.maplesukid.lreader.hearbook.data.ImportPreview
import com.github.maplesukid.lreader.hearbook.ui.ImportPreviewBody
import com.github.maplesukid.lreader.hearbook.ui.ImportPreviewTitle
import com.github.maplesukid.lreader.hearbook.reader.PagedReader
import com.github.maplesukid.lreader.hearbook.reader.ReaderDrawerActions
import com.github.maplesukid.lreader.hearbook.reader.ReaderDrawerContent
import com.github.maplesukid.lreader.hearbook.reader.ReaderDrawerState
import com.github.maplesukid.lreader.hearbook.data.TxtParser

/**
 * 关键屏截图对比（Roborazzi + Robolectric，不用真机）：
 * - 批量导入对话框（混合状态）
 * - 导入预览对话框（多章 + 规则组）
 * - 正文分页（跟读高亮 + 章标题）
 * - 阅读抽屉（播放器 + 章节滑块 + 底部栏）
 * - 目录页（卷分组 + 章行状态）
 *
 * 基线在 `screenshot/` 下（recordRoborazziAppDebug 生成后提交）；
 * verifyRoborazziAppDebug 在 CI 里比对，像素差超阈值就挂。
 *
 * 注意：Roborazzi 在 Robolectric 下截不到 Dialog/BottomSheet 自带窗口
 * （透明 Activity 的根节点是空的，会报 Unable to find the image），
 * 所以对话框/抽屉用帧摆出同款槽位（[DialogFrame]/[SheetFrame]），
 * 正文/标题/按钮直接复用线上同一套 composable（BatchImportBody 等），
 * 版式漂移会被基线抓住，又不碰线上窗口逻辑。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ScreenshotTest {

    // 目录页的划线/书签/百分比走库读：hdb 单例要先注入应用上下文
    @Before
    fun setUp() {
        ApplicationProvider.getApplicationContext<android.content.Context>().injectAsAppCtx()
    }

    @get:Rule
    val composeRule = createComposeRule()

    /** 类对话框帧：居中卡片 + 遮罩，和 AlertDialog 同款槽位（标题/正文/按钮）。 */
    @Composable
    private fun DialogFrame(
        title: @Composable () -> Unit,
        body: @Composable () -> Unit,
        actions: @Composable () -> Unit,
    ) {
        Box(
            Modifier
                .size(width = 400.dp, height = 800.dp)
                .background(Color.Black.copy(alpha = 0.32f))
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                tonalElevation = 6.dp,
                modifier = Modifier.widthIn(max = 560.dp),
            ) {
                Column(Modifier.padding(24.dp)) {
                    title()
                    Spacer(Modifier.height(16.dp))
                    body()
                    Spacer(Modifier.height(24.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        actions()
                    }
                }
            }
        }
    }

    private fun fakeQueue(): BatchQueue {
        val q = BatchQueue()
        q.enqueue(
            listOf(
                "u1" to "长夜将明.txt",
                "u2" to "山海志异.txt",
                "u3" to "第3卷·星海.txt",
            )
        )
        q.items[0].status = BatchQueue.Status.GENERATING
        q.items[0].done = 3
        q.items[0].total = 12
        q.items[1].status = BatchQueue.Status.DONE
        q.items[1].chapters = 48
        q.items[2].status = BatchQueue.Status.FAILED
        q.items[2].error = "编码探测失败"
        return q
    }

    @Test
    fun batchImportDialog() {
        val queue = fakeQueue()
        captureRoboImage {
            MaterialTheme {
                DialogFrame(
                    title = { BatchImportTitle() },
                    body = { BatchImportBody(queue) },
                    actions = {
                        BatchImportActions(
                            running = true,
                            onCancelRest = {},
                            onDismiss = {},
                        )
                    },
                )
            }
        }
    }

    @Test
    fun importPreviewDialog() {
        val chapters = (1..8).map {
            ImportPlanChapter(title = "第${it}章 风起")
        }.toMutableList()
        chapters[2].drop = true
        val preview = ImportPreview(
            file = File("shanhai.txt"),
            encoding = Charsets.UTF_8,
            encodingLabel = "UTF-8",
            encodingConfident = true,
            ruleSet = TxtParser.defaultTocGroup(),
            chapters = chapters,
        )
        captureRoboImage {
            MaterialTheme {
                var name by remember { mutableStateOf("山海志异") }
                DialogFrame(
                    title = { ImportPreviewTitle() },
                    body = {
                        ImportPreviewBody(
                            preview = preview,
                            name = name,
                            onNameChange = { name = it },
                        )
                    },
                    actions = {
                        TextButton(onClick = {}) { Text("导入") }
                        TextButton(onClick = {}) { Text("取消") }
                    },
                )
            }
        }
    }

    /** 整屏帧：固定手机尺寸，内容自己铺满（正文/目录都是 fillMaxSize）。 */
    @Composable
    private fun PageFrame(body: @Composable () -> Unit) {
        Box(Modifier.size(width = 400.dp, height = 800.dp)) { body() }
    }

    /** 类底 sheet 帧：底部圆角卡片 + 遮罩，和 ModalBottomSheet 同款位置。 */
    @Composable
    private fun SheetFrame(body: @Composable () -> Unit) {
        Box(
            Modifier
                .size(width = 400.dp, height = 800.dp)
                .background(Color.Black.copy(alpha = 0.32f)),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Surface(
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                body()
            }
        }
    }

    @Test
    fun readingPage() {
        val sentences = listOf(
            "第一卷的风从山脊上吹下来，带着松针的气味。",
            "他把剑抱在怀里，靠着一块发烫的石头坐下。",
            "“前面就是星海了。”向导说，声音里有一点发颤。",
            "没有人接话，只有风穿过旗帜的声音。",
            "他在心里把路线又走了一遍，确认没有遗漏。",
            "夜色一点点漫上来，远处的灯火次第亮起。",
            "“走吧。”他站起身，把剑重新系紧。",
            "这一夜注定无眠，但脚步不能停。",
        )
        val paragraphs = listOf(0..3, 4..7)
        composeRule.setContent {
            MaterialTheme {
                PageFrame {
                    val measurer = rememberTextMeasurer()
                    PagedReader(
                        chapter = 0,
                        sentences = sentences,
                        paragraphs = paragraphs,
                        fontSize = 18,
                        lineHeight = 28,
                        fontFamily = FontFamily.Default,
                        textColor = Color(0xFF1A1A1A),
                        paletteBg = Color(0xFFF7F1E3),
                        highlightColor = Color(0xFFFFF176),
                        playingHere = true,
                        curSentence = 2,
                        initialSentence = 0,
                        autoPageSec = 0,
                        onCenterTap = {},
                        onLongPress = { _, _ -> },
                        onPrevChapter = {},
                        onNextChapter = {},
                        chapterTitle = "第1章 风起",
                        measurer = measurer,
                    )
                }
            }
        }
        // 分页在后台线程算首屏：内容挂上后再等它排完，否则只能截到"排版中…"占位
        composeRule.waitForIdle()
        Thread.sleep(2000)
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    fun readerDrawer() {
        val titles = (1..8).map { "第${it}章 风起" }
        captureRoboImage {
            MaterialTheme {
                SheetFrame {
                    ReaderDrawerContent(
                        state = ReaderDrawerState(
                            hearMode = true,
                            readMode = 2,
                            nightMode = false,
                            fontSize = 18,
                            lineHeight = 28,
                            paraGap = 18,
                            themeIdx = 0,
                            fontIdx = 0,
                            fontPath = "",
                            autoPage = false,
                            autoPageSec = 60,
                            autoScrollSpeed = 1.0f,
                            skipBrackets = true,
                            chapter = 2,
                            chapterTitles = titles,
                            chapterChars = listOf(1000, 2000, 1500),
                            bookFraction = 0.1f,
                            brightness = null,
                            orientation = 1,
                            fullscreen = false,
                            script = "orig",
                            bgTexture = 0,
                            textureOpacity = 55,
                            bgImagePath = "",
                            bgOpacity = 25,
                        ),
                        actions = ReaderDrawerActions(
                            onBookScrubEnd = {},
                            onFontSize = {},
                            onLineHeight = {},
                            onParaGap = {},
                            onTheme = {},
                            onFont = {},
                            onFontPath = {},
                            onReadMode = {},
                            onHearMode = {},
                            onAutoPage = {},
                            onAutoPageSec = {},
                            onAutoScrollSpeed = {},
                            onOpenChapters = {},
                            onSeekChapter = {},
                            onNightToggle = {},
                            onSkipBrackets = {},
                            onBrightness = {},
                            onOrientation = {},
                            onFullscreen = {},
                            onScript = {},
                            onBgTexture = {},
                            onTextureOpacity = {},
                            onPickBgImage = {},
                            onClearBgImage = {},
                            onBgOpacity = {},
                        ),
                    )
                }
            }
        }
    }

    @Test
    fun catalogPage() {
        val chapters = listOf(
            ChapterMeta(0, "序章 长夜", 1200, 3, volume = "第一卷"),
            ChapterMeta(1, "第1章 风起", 2400, 6, volume = "第一卷"),
            ChapterMeta(2, "第2章 归来", 2200, 5, volume = "第一卷"),
            ChapterMeta(3, "第3章 星海", 2600, 6, volume = "第二卷"),
            ChapterMeta(4, "第4章 月落", 2300, 5, volume = "第二卷"),
            ChapterMeta(5, "番外 雪夜", 900, 2),
        )
        val book = BookMeta(
            id = "shot-book",
            name = "山海志异",
            chapters = chapters,
            chapterCount = chapters.size,
        )
        val appCtx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val progress = HearBookProgress(appCtx)
        captureRoboImage {
            MaterialTheme {
                PageFrame {
                    ChapterPane(
                        book = book,
                        engineLabel = "Kokoro · 女声",
                        hearMode = true,
                        hint = "共 6 章",
                        selectMode = false,
                        selected = emptyMap(),
                        textProgress = 1 to 2,
                        progress = progress,
                        onBack = {},
                        onSettings = {},
                        onEngineClick = {},
                        onOpenChapter = {},
                        onContinue = {},
                        onLongPressChapter = {},
                        onToggleSelectMode = {},
                        onToggleSelectAll = {},
                        onSelect = {},
                        onGenerateSelected = {},
                        onGenerateRest = {},
                        onStop = {},
                    )
                }
            }
        }
    }
}
