package com.github.maplesukid.lreader.feature.reader.drawer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.maplesukid.lreader.core.model.chapter.ChapterSummary
import com.github.maplesukid.lreader.core.model.settings.PageMode
import com.github.maplesukid.lreader.core.model.settings.ReaderAppearance
import com.github.maplesukid.lreader.core.model.stats.ReadingStats
import com.github.maplesukid.lreader.core.text.ChapterCatalog
import com.github.maplesukid.lreader.core.ui.theme.ThemeKey

/** 抽屉展示所需的只读数据。 */
data class ReaderDrawerModel(
    val appearance: ReaderAppearance,
    val pageIndex: Int,
    val pageCount: Int,
    val chapterPercent: Int,
    val chapters: List<ChapterSummary>,
    val chapterIndex: Int,
    val bookmarkCount: Int,
    val annotationCount: Int,
    val stats: ReadingStats?,
    val playing: Boolean,
    val speed: Float,
    val chromeVisible: Boolean = true,
)

/** 抽屉里全部用户动作；由 ReaderRoute 接到 VM / 会话 / 用例。 */
data class ReaderDrawerActions(
    val onSeekPage: (Int) -> Unit,
    val onTogglePlay: () -> Unit,
    val onPreviousChapter: () -> Unit,
    val onNextChapter: () -> Unit,
    val onSpeed: (Float) -> Unit,
    val onSleepMinutes: (Int) -> Unit,
    val onSleepChapterEnd: () -> Unit,
    val onSleepGroupEnd: () -> Unit,
    val onOpenListen: () -> Unit,
    val onFontSize: (Int) -> Unit,
    val onLineHeight: (Int) -> Unit,
    val onParagraphGap: (Int) -> Unit,
    val onPageMode: (Int) -> Unit,
    val onThemeIndex: (Int) -> Unit,
    val onBrightness: (Int) -> Unit = {},
    val onOrientation: (Int) -> Unit = {},
    val onFullscreen: (Boolean) -> Unit = {},
    val onVolumeKeys: (Boolean) -> Unit = {},
    val onOpenChapter: (Int) -> Unit,
    val onOpenBookmarks: () -> Unit,
    val onOpenAnnotations: () -> Unit,
    val onClose: () -> Unit,
    val onImmersive: () -> Unit,
)

/**
 * 阅读抽屉：进度、播放控制、睡眠定时、阅读设置、统计、目录、书签/标注入口。
 * 只做展示与事件转发，不持有业务状态。
 */
@Composable
fun ReaderDrawer(
    model: ReaderDrawerModel,
    actions: ReaderDrawerActions,
    modifier: Modifier = Modifier,
) {
    val catalog = remember(model.chapters) {
        ChapterCatalog.build(model.chapters.map { it.title })
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 8.dp,
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        "第 ${model.pageIndex + 1}/${model.pageCount} 页 · 本章 ${model.chapterPercent}%",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Row {
                        TextButton(onClick = actions.onImmersive) { Text(if (model.chromeVisible) "沉浸" else "显示栏") }
                        TextButton(onClick = actions.onClose) { Text("收起") }
                    }
                }
                Slider(
                    value = model.pageIndex.toFloat(),
                    onValueChange = { actions.onSeekPage(it.toInt()) },
                    valueRange = 0f..(model.pageCount - 1).coerceAtLeast(0).toFloat(),
                )
            }

            item { Section("播放") }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    TextButton(onClick = actions.onPreviousChapter) { Text("上一章") }
                    TextButton(onClick = actions.onTogglePlay) { Text(if (model.playing) "暂停" else "播放") }
                    TextButton(onClick = actions.onNextChapter) { Text("下一章") }
                    TextButton(onClick = actions.onOpenListen) { Text("听书页") }
                }
            }
            item {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("倍速")
                    Text("%.1fx".format(model.speed))
                }
                Slider(
                    value = model.speed,
                    onValueChange = actions.onSpeed,
                    valueRange = 0.5f..2.0f,
                )
            }
            item {
                Text("睡眠定时", style = MaterialTheme.typography.bodyMedium)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { actions.onSleepMinutes(15) }) { Text("15") }
                    TextButton(onClick = { actions.onSleepMinutes(30) }) { Text("30") }
                    TextButton(onClick = { actions.onSleepMinutes(60) }) { Text("60") }
                    TextButton(onClick = actions.onSleepChapterEnd) { Text("本章完") }
                    TextButton(onClick = actions.onSleepGroupEnd) { Text("本段完") }
                    TextButton(onClick = { actions.onSleepMinutes(0) }) { Text("关") }
                }
            }

            item { Section("阅读设置") }
            item {
                StepperRow(
                    label = "字号",
                    value = model.appearance.fontSize,
                    onMinus = { actions.onFontSize((model.appearance.fontSize - 1).coerceAtLeast(12)) },
                    onPlus = { actions.onFontSize((model.appearance.fontSize + 1).coerceAtMost(32)) },
                )
                StepperRow(
                    label = "行高",
                    value = model.appearance.lineHeight,
                    onMinus = { actions.onLineHeight((model.appearance.lineHeight - 1).coerceAtLeast(20)) },
                    onPlus = { actions.onLineHeight((model.appearance.lineHeight + 1).coerceAtMost(50)) },
                )
                StepperRow(
                    label = "段间距",
                    value = model.appearance.paragraphGap,
                    onMinus = { actions.onParagraphGap((model.appearance.paragraphGap - 2).coerceAtLeast(0)) },
                    onPlus = { actions.onParagraphGap((model.appearance.paragraphGap + 2).coerceAtMost(40)) },
                )
            }
            item {
                Text("翻页方式", style = MaterialTheme.typography.bodyMedium)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(
                        PageMode.COVER to "覆盖",
                        PageMode.SLIDE to "平移",
                        PageMode.NONE to "无动画",
                        PageMode.VERTICAL to "上下",
                        PageMode.CURL to "仿真",
                    ).forEach { (mode, label) ->
                        FilterChip(
                            selected = model.appearance.pageMode == mode.value,
                            onClick = { actions.onPageMode(mode.value) },
                            label = { Text(label) },
                        )
                    }
                }
            }
            item {
                Text("主题", style = MaterialTheme.typography.bodyMedium)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(
                        0 to "默认",
                        2 to "绿",
                        4 to "红",
                        6 to "粉",
                        7 to "蓝",
                    ).forEach { (index, label) ->
                        FilterChip(
                            selected = ThemeKey.fromIndex(model.appearance.themeIndex).index == index,
                            onClick = { actions.onThemeIndex(index) },
                            label = { Text(label) },
                        )
                    }
                }
            }
            item {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        if (model.appearance.brightness < 0) "屏幕亮度：跟随系统"
                        else "屏幕亮度：${model.appearance.brightness}%",
                    )
                    if (model.appearance.brightness >= 0) {
                        TextButton(onClick = { actions.onBrightness(-1) }) { Text("跟随系统") }
                    }
                }
                Slider(
                    value = if (model.appearance.brightness < 0) 50f else model.appearance.brightness.toFloat(),
                    onValueChange = { actions.onBrightness(it.toInt().coerceIn(5, 100)) },
                    valueRange = 5f..100f,
                )
            }
            item {
                Text("屏幕方向", style = MaterialTheme.typography.bodyMedium)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0 to "跟随系统", 1 to "竖屏", 2 to "横屏").forEach { (value, label) ->
                        FilterChip(
                            selected = model.appearance.orientation == value,
                            onClick = { actions.onOrientation(value) },
                            label = { Text(label) },
                        )
                    }
                }
            }
            item {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("全屏沉浸")
                    Switch(
                        checked = model.appearance.fullscreen,
                        onCheckedChange = actions.onFullscreen,
                    )
                }
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("音量键翻页")
                    Switch(
                        checked = model.appearance.volumeKeys,
                        onCheckedChange = actions.onVolumeKeys,
                    )
                }
            }

            model.stats?.let { stats ->
                item { Section("阅读统计") }
                item {
                    Text("今日 ${stats.todaySeconds / 60} 分钟 · 本周 ${stats.weekSeconds / 60} 分钟")
                    Text("累计 ${stats.totalSeconds / 3600} 小时 · 连续 ${stats.streakDays} 天")
                }
            }

            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    TextButton(onClick = actions.onOpenBookmarks) { Text("书签 ${model.bookmarkCount}") }
                    TextButton(onClick = actions.onOpenAnnotations) { Text("标注 ${model.annotationCount}") }
                }
            }

            item { Section("目录") }
            items(model.chapters) { chapter ->
                TextButton(onClick = { actions.onOpenChapter(chapter.index) }) {
                    Text(
                        text = catalog.displayTitle(chapter.index) +
                            if (chapter.index == model.chapterIndex) "（当前）" else "",
                    )
                }
            }
        }
    }
}

@Composable
private fun Section(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
}

@Composable
private fun StepperRow(
    label: String,
    value: Int,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text("$label：$value")
        Row {
            TextButton(onClick = onMinus) { Text("－") }
            TextButton(onClick = onPlus) { Text("＋") }
        }
    }
}
