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
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * 关键屏截图对比（Roborazzi + Robolectric，不用真机）：
 * - 批量导入对话框（混合状态）
 * - 导入预览对话框（多章 + 规则组）
 *
 * 基线在 `screenshot/` 下（recordRoborazziAppDebug 生成后提交）；
 * verifyRoborazziAppDebug 在 CI 里比对，像素差超阈值就挂。
 *
 * 注意：Roborazzi 在 Robolectric 下截不到 Dialog 自带窗口
 * （透明 Activity 的根节点是空的，会报 Unable to find the image），
 * 所以这里用 [DialogFrame] 摆出和 AlertDialog 同款的槽位，
 * 正文/标题/按钮直接复用线上同一套 composable（BatchImportBody 等），
 * 版式漂移会被基线抓住，又不碰线上窗口逻辑。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ScreenshotTest {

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
                            groups = TxtParser.builtinTocGroups,
                            onEncodingChange = {},
                            onRulesChange = {},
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
}
