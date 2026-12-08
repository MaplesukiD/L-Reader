package com.github.maplesukid.lreader.hearbook

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 阅读页抽屉：两层结构
 *   上层：< 章节滑块 >
 *   下层：目录 / 夜间 / 听书 / 设置
 * 点「设置」时上层被设置面板覆盖，下层保持不变。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderDrawer(
    hearMode: Boolean,
    readMode: Int,
    nightMode: Boolean,
    fontSize: Int,
    lineHeight: Int,
    themeIdx: Int,
    fontIdx: Int,
    fontPath: String,
    speed: Float,
    autoPage: Boolean,
    autoPageSec: Int,
    autoScrollSpeed: Float,
    skipBrackets: Boolean,
    chapter: Int,
    chapterTitles: List<String>,
    chapterFraction: Float,
    bookFraction: Float,
    chapterChars: List<Int>,
    scrubLabel: String?,
    onChapterScrub: (Float) -> Unit,
    onChapterScrubEnd: () -> Unit,
    onBookScrub: (Float) -> Unit,
    onBookScrubEnd: () -> Unit,
    playing: Boolean,
    /** 睡眠按钮文案（调用方按模式拼好：N分/本章完/本段完/睡眠） */
    sleepLabel: String,
    /** 本章播放状态：进度滑块用 */
    play: HearBookSession.PlayState,
    /** 组内播放位置（毫秒）：单独一条流，只有滑块订阅 */
    positionMs: Int,
    onDismiss: () -> Unit,
    onFontSize: (Int) -> Unit,
    onLineHeight: (Int) -> Unit,
    paraGap: Int,
    onParaGap: (Int) -> Unit,
    onTheme: (Int) -> Unit,
    onFont: (Int) -> Unit,
    onFontPath: (String) -> Unit,
    onReadMode: (Int) -> Unit,
    onHearMode: (Boolean) -> Unit,
    onSpeed: (Float) -> Unit,
    onAutoPage: (Boolean) -> Unit,
    onAutoPageSec: (Int) -> Unit,
    onAutoScrollSpeed: (Float) -> Unit,
    onOpenChapters: () -> Unit,
    onSeekChapter: (Int) -> Unit,
    onTogglePlay: () -> Unit,
    onSleepNext: () -> Unit,
    onNightToggle: () -> Unit,
    onSkipBrackets: (Boolean) -> Unit,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onPrevSentence: () -> Unit,
    onNextSentence: () -> Unit,
    onSeekTo: (group: Int, offsetMs: Int) -> Unit,
    brightness: Float?,
    onBrightness: (Float?) -> Unit,
    orientation: Int,
    onOrientation: (Int) -> Unit,
    fullscreen: Boolean,
    onFullscreen: (Boolean) -> Unit,
    script: String,
    onScript: (String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        ReaderDrawerContent(
            hearMode = hearMode,
            readMode = readMode,
            nightMode = nightMode,
            fontSize = fontSize,
            lineHeight = lineHeight,
            themeIdx = themeIdx,
            fontIdx = fontIdx,
            fontPath = fontPath,
            speed = speed,
            autoPage = autoPage,
            autoPageSec = autoPageSec,
            autoScrollSpeed = autoScrollSpeed,
            skipBrackets = skipBrackets,
            chapter = chapter,
            chapterTitles = chapterTitles,
            chapterFraction = chapterFraction,
            bookFraction = bookFraction,
            chapterChars = chapterChars,
            scrubLabel = scrubLabel,
            onChapterScrub = onChapterScrub,
            onChapterScrubEnd = onChapterScrubEnd,
            onBookScrub = onBookScrub,
            onBookScrubEnd = onBookScrubEnd,
            playing = playing,
            sleepLabel = sleepLabel,
            play = play,
            positionMs = positionMs,
            onFontSize = onFontSize,
            onLineHeight = onLineHeight,
            paraGap = paraGap,
            onParaGap = onParaGap,
            onTheme = onTheme,
            onFont = onFont,
            onFontPath = onFontPath,
            onReadMode = onReadMode,
            onHearMode = onHearMode,
            onSpeed = onSpeed,
            onAutoPage = onAutoPage,
            onAutoPageSec = onAutoPageSec,
            onAutoScrollSpeed = onAutoScrollSpeed,
            onOpenChapters = onOpenChapters,
            onSeekChapter = onSeekChapter,
            onTogglePlay = onTogglePlay,
            onSleepNext = onSleepNext,
            onNightToggle = onNightToggle,
            onSkipBrackets = onSkipBrackets,
            onPrevChapter = onPrevChapter,
            onNextChapter = onNextChapter,
            onPrevSentence = onPrevSentence,
            onNextSentence = onNextSentence,
            onSeekTo = onSeekTo,
            brightness = brightness,
            onBrightness = onBrightness,
            orientation = orientation,
            onOrientation = onOrientation,
            fullscreen = fullscreen,
            onFullscreen = onFullscreen,
            script = script,
            onScript = onScript,
        )
    }
}

/**
 * 抽屉内容：线上包在 ModalBottomSheet 里；截图用底 sheet 帧复用同一份。
 * Roborazzi 在 Robolectric 下截不到 BottomSheet 自带窗口（和 Dialog 同理），
 * 所以槽位拆出来，线上与截图共用。
 */
@Composable
internal fun ReaderDrawerContent(
    hearMode: Boolean,
    readMode: Int,
    nightMode: Boolean,
    fontSize: Int,
    lineHeight: Int,
    themeIdx: Int,
    fontIdx: Int,
    fontPath: String,
    speed: Float,
    autoPage: Boolean,
    autoPageSec: Int,
    autoScrollSpeed: Float,
    skipBrackets: Boolean,
    chapter: Int,
    chapterTitles: List<String>,
    chapterFraction: Float,
    bookFraction: Float,
    chapterChars: List<Int>,
    scrubLabel: String?,
    onChapterScrub: (Float) -> Unit,
    onChapterScrubEnd: () -> Unit,
    onBookScrub: (Float) -> Unit,
    onBookScrubEnd: () -> Unit,
    playing: Boolean,
    /** 睡眠按钮文案（调用方按模式拼好：N分/本章完/本段完/睡眠） */
    sleepLabel: String,
    /** 本章播放状态：进度滑块用 */
    play: HearBookSession.PlayState,
    /** 组内播放位置（毫秒）：单独一条流，只有滑块订阅 */
    positionMs: Int,
    onFontSize: (Int) -> Unit,
    onLineHeight: (Int) -> Unit,
    paraGap: Int,
    onParaGap: (Int) -> Unit,
    onTheme: (Int) -> Unit,
    onFont: (Int) -> Unit,
    onFontPath: (String) -> Unit,
    onReadMode: (Int) -> Unit,
    onHearMode: (Boolean) -> Unit,
    onSpeed: (Float) -> Unit,
    onAutoPage: (Boolean) -> Unit,
    onAutoPageSec: (Int) -> Unit,
    onAutoScrollSpeed: (Float) -> Unit,
    onOpenChapters: () -> Unit,
    onSeekChapter: (Int) -> Unit,
    onTogglePlay: () -> Unit,
    onSleepNext: () -> Unit,
    onNightToggle: () -> Unit,
    onSkipBrackets: (Boolean) -> Unit,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onPrevSentence: () -> Unit,
    onNextSentence: () -> Unit,
    onSeekTo: (group: Int, offsetMs: Int) -> Unit,
    brightness: Float?,
    onBrightness: (Float?) -> Unit,
    orientation: Int,
    onOrientation: (Int) -> Unit,
    fullscreen: Boolean,
    onFullscreen: (Boolean) -> Unit,
    script: String,
    onScript: (String) -> Unit,
) {
    // 1 = 章节滑块层，2 = 设置层（覆盖上层，下层不变）
    var stage by remember { mutableStateOf(1) }

    Column(Modifier.fillMaxWidth()) {
        // 阅读进度：只有一根全书进度条，拖动时滑块上方显示「第N章 章名前几个字」
        ReaderProgressBar(
            chapterFraction = chapterFraction,
            bookFraction = bookFraction,
            scrubLabel = scrubLabel,
            onChapterScrub = onChapterScrub,
            onChapterScrubEnd = onChapterScrubEnd,
            onBookScrub = onBookScrub,
            onBookScrubEnd = onBookScrubEnd,
            modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
        )
            // 听书模式：抽屉顶部常驻一个播放器（进度滑块 + 大按钮 + 上下章 + 倍速 + 睡眠）
            if (hearMode) {
                DrawerPlayerBlock(
                    playing = playing,
                    speed = speed,
                    sleepLabel = sleepLabel,
                    play = play,
                    positionMs = positionMs,
                    onTogglePlay = onTogglePlay,
                    onPrev = onPrevChapter,
                    onNext = onNextChapter,
                    onPrevSentence = onPrevSentence,
                    onNextSentence = onNextSentence,
                    onSpeed = onSpeed,
                    onSleepNext = onSleepNext,
                    onSeekTo = onSeekTo,
                )
                HorizontalDivider()
            }

            if (stage == 1) {
                ChapterSliderBar(
                    chapter = chapter,
                    titles = chapterTitles,
                    onPrev = { if (chapter > 0) onSeekChapter(chapter - 1) },
                    onNext = { if (chapter + 1 < chapterTitles.size) onSeekChapter(chapter + 1) },
                    onSeek = { onSeekChapter(it) },
                )
            } else {
                SettingsLayer(
                    hearMode = hearMode,
                    readMode = readMode,
                    fontSize = fontSize,
                    lineHeight = lineHeight,
                    themeIdx = themeIdx,
                    fontIdx = fontIdx,
                    fontPath = fontPath,
                    speed = speed,
                    autoPage = autoPage,
                    autoPageSec = autoPageSec,
                    autoScrollSpeed = autoScrollSpeed,
                    playing = playing,
                    skipBrackets = skipBrackets,
                    onFontSize = onFontSize,
                    onLineHeight = onLineHeight,
            paraGap = paraGap,
            onParaGap = onParaGap,
                    onTheme = onTheme,
                    onFont = onFont,
                    onFontPath = onFontPath,
                    onReadMode = onReadMode,
                    onSpeed = onSpeed,
                    onAutoPage = onAutoPage,
                    onAutoPageSec = onAutoPageSec,
                    onAutoScrollSpeed = onAutoScrollSpeed,
                    onTogglePlay = onTogglePlay,
                    onSkipBrackets = onSkipBrackets,
                    brightness = brightness,
                    onBrightness = onBrightness,
                    orientation = orientation,
                    onOrientation = onOrientation,
                    fullscreen = fullscreen,
                    onFullscreen = onFullscreen,
                    script = script,
                    onScript = onScript,
                )
            }

            HorizontalDivider()
            BottomDrawerBar(
                hearMode = hearMode,
                nightMode = nightMode,
                settingsActive = stage == 2,
                onChapters = onOpenChapters,
                onNight = onNightToggle,
                onSwitchMode = { onHearMode(!hearMode) },
                onSettings = { stage = 2 },
                onBackFromSettings = { stage = 1 },
            )
        }
    }


@Composable
private fun ChapterSliderBar(
    chapter: Int,
    titles: List<String>,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Int) -> Unit,
) {
    val total = titles.size.coerceAtLeast(1)
    var dragging by remember { mutableStateOf<Float?>(null) }
    val current = (dragging ?: chapter.toFloat()).coerceIn(0f, (total - 1).toFloat())
    val idx = current.toInt().coerceIn(0, total - 1)
    val title = titles.getOrNull(idx) ?: ""
    val short = if (title.length > 5) title.take(5) + "…" else title

    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "‹",
                fontSize = 26.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .clickable(onClickLabel = "上一章", role = Role.Button, onClick = onPrev)
                    .semantics { contentDescription = "上一章" }
                    .padding(horizontal = 14.dp, vertical = 4.dp)
                    .wrapContentSize(Alignment.Center),
            )
            Column(Modifier.weight(1f)) {
                // 拖动时才显示小字号章节信息
                if (dragging != null) {
                    Text(
                        "第 ${idx + 1} 章 · $short",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Slider(
                    value = current,
                    onValueChange = { dragging = it },
                    valueRange = 0f..(total - 1).coerceAtLeast(1).toFloat(),
                    onValueChangeFinished = {
                        val t = dragging
                        dragging = null
                        if (t != null) onSeek(t.toInt().coerceIn(0, total - 1))
                    }
                )
            }
            Text(
                "›",
                fontSize = 26.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .clickable(onClickLabel = "下一章", role = Role.Button, onClick = onNext)
                    .semantics { contentDescription = "下一章" }
                    .padding(horizontal = 14.dp, vertical = 4.dp)
                    .wrapContentSize(Alignment.Center),
            )
        }
    }
}

@Composable
private fun BottomDrawerBar(
    hearMode: Boolean,
    nightMode: Boolean,
    settingsActive: Boolean,
    onChapters: () -> Unit,
    onNight: () -> Unit,
    onSwitchMode: () -> Unit,
    onSettings: () -> Unit,
    onBackFromSettings: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        DrawerButton("目录", Icons.AutoMirrored.Rounded.List, false, onChapters)
        DrawerButton(
            if (hearMode) "阅读" else "听书",
            Icons.Rounded.Headphones, false, onSwitchMode
        )
        if (settingsActive) {
            DrawerButton("返回", Icons.Rounded.Settings, true, onBackFromSettings)
        } else {
            DrawerButton("设置", Icons.Rounded.Settings, false, onSettings)
        }
        DrawerButton(
            if (nightMode) "日间" else "夜间",
            if (nightMode) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
            false, onNight
        )
    }
}

@Composable
private fun DrawerButton(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    active: Boolean,
    onClick: () -> Unit,
) {
    val color = if (active) MaterialTheme.colorScheme.onPrimaryContainer
    else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .background(
                if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                RoundedCornerShape(10.dp)
            )
            .clickable(onClickLabel = text, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = text }
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = text,
            tint = color,
            modifier = Modifier.size(21.dp)
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 1
        )
    }
}

@Composable
private fun SettingsLayer(
    hearMode: Boolean,
    readMode: Int,
    fontSize: Int,
    lineHeight: Int,
    themeIdx: Int,
    fontIdx: Int,
    fontPath: String,
    speed: Float,
    autoPage: Boolean,
    autoPageSec: Int,
    autoScrollSpeed: Float,
    playing: Boolean,
    skipBrackets: Boolean,
    onFontSize: (Int) -> Unit,
    onLineHeight: (Int) -> Unit,
    paraGap: Int,
    onParaGap: (Int) -> Unit,
    onTheme: (Int) -> Unit,
    onFont: (Int) -> Unit,
    onFontPath: (String) -> Unit,
    onReadMode: (Int) -> Unit,
    onSpeed: (Float) -> Unit,
    onAutoPage: (Boolean) -> Unit,
    onAutoPageSec: (Int) -> Unit,
    onAutoScrollSpeed: (Float) -> Unit,
    onTogglePlay: () -> Unit,
    onSkipBrackets: (Boolean) -> Unit,
    script: String,
    onScript: (String) -> Unit,
    brightness: Float?,
    onBrightness: (Float?) -> Unit,
    orientation: Int,
    onOrientation: (Int) -> Unit,
    fullscreen: Boolean,
    onFullscreen: (Boolean) -> Unit,
) {
    var fontDialog by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = 420.dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp)
    ) {
        // 字号 / 行距
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("字号", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(46.dp))
            StepChip("−") { onFontSize((fontSize - 1).coerceIn(AppSettings.FONT_MIN, AppSettings.FONT_MAX)) }
            Text("$fontSize", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 12.dp))
            StepChip("＋") { onFontSize((fontSize + 1).coerceIn(AppSettings.FONT_MIN, AppSettings.FONT_MAX)) }
            Spacer(Modifier.width(16.dp))
            Text("行距", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(46.dp))
            StepChip("−") { onLineHeight((lineHeight - 1).coerceIn(AppSettings.LINE_MIN, AppSettings.LINE_MAX)) }
            Text("$lineHeight", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 12.dp))
            StepChip("＋") { onLineHeight((lineHeight + 1).coerceIn(AppSettings.LINE_MIN, AppSettings.LINE_MAX)) }
        }

        // 段间距：阅读（分页）和听书（滚动）共用同一个值
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("段距", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(46.dp))
            StepChip("−") { onParaGap((paraGap - 2).coerceIn(0, 40)) }
            Text(
                "$paraGap",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 12.dp)
            )
            StepChip("＋") { onParaGap((paraGap + 2).coerceIn(0, 40)) }
        }

        // 听书也允许选翻页方式：分页模式下靠跟读自动翻页
        Spacer(Modifier.height(12.dp))
        Text("翻页方式", style = MaterialTheme.typography.labelMedium)
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("滚动", "覆盖", "平移", "无动画").forEachIndexed { i, name ->
                Chip(name, readMode == i) { onReadMode(i) }
            }
        }

        Spacer(Modifier.height(12.dp))
        Text("主题", style = MaterialTheme.typography.labelMedium)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("纸白", "护眼", "夜间").forEachIndexed { i, name ->
                Chip(name, themeIdx == i) { onTheme(i) }
            }
        }

        Spacer(Modifier.height(12.dp))
        Text("字体", style = MaterialTheme.typography.labelMedium)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf("默认", "衬线", "等宽").forEachIndexed { i, name ->
                Chip(name, fontPath.isEmpty() && fontIdx == i) {
                    onFont(i)
                    onFontPath("")
                }
            }
            Chip(
                if (fontPath.isNotEmpty()) java.io.File(fontPath).nameWithoutExtension.take(6) else "系统…",
                fontPath.isNotEmpty()
            ) { fontDialog = true }
        }

        if (!hearMode) {
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("自动翻页", style = MaterialTheme.typography.bodyMedium)
                Text(
                    if (readMode == 0) "按倍速匀速滚动" else "每隔 $autoPageSec 秒翻一页",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(checked = autoPage, onCheckedChange = onAutoPage)
        }
        if (autoPage) {
            Spacer(Modifier.height(6.dp))
            if (readMode == 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).forEach { sp ->
                        Chip("${sp}x", autoScrollSpeed == sp) { onAutoScrollSpeed(sp) }
                    }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(5, 10, 15, 30, 60).forEach { sec ->
                        Chip("${sec}s", autoPageSec == sec) { onAutoPageSec(sec) }
                    }
                }
            }
        }
        }

        // 播放 / 倍速 / 睡眠已移到抽屉顶部的播放器块

        // 听书专属：跳过括号、多角色朗读
        if (hearMode) {
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("跳过括号内容", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "（笑）（注）这类注释不念出来",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = skipBrackets, onCheckedChange = onSkipBrackets)
            }
        }

        // 听书专属：翻页动画不做（默认选项会抽搐），这里整个去掉
        if (!hearMode && readMode >= 1) {
            // 目前只提供系统默认滑动效果，不画自定义动画
        }

        // 屏幕：亮度（本窗口，退出恢复系统亮度）/ 方向 / 全屏
        Spacer(Modifier.height(12.dp))
        Text("屏幕", style = MaterialTheme.typography.labelMedium)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("亮度", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(46.dp))
            // 拖滑块自动切手动；想跟随系统点右边的 chip
            Slider(
                value = brightness ?: 0.5f,
                onValueChange = { onBrightness(it) },
                valueRange = 0.05f..1f,
                modifier = Modifier.weight(1f),
            )
            Chip(if (brightness == null) "跟随系统" else "手动", brightness == null) {
                onBrightness(if (brightness == null) 0.5f else null)
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("跟随系统", "竖屏", "横屏").forEachIndexed { i, name ->
                Chip(name, orientation == i) { onOrientation(i) }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("全屏阅读", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "隐藏状态栏与导航栏，下滑召回",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(checked = fullscreen, onCheckedChange = onFullscreen)
        }

        Spacer(Modifier.height(12.dp))
        Text("简繁", style = MaterialTheme.typography.labelMedium)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("原文" to "orig", "简体" to "hans", "繁体" to "hant").forEach { (name, v) ->
                Chip(name, script == v) { if (script != v) onScript(v) }
            }
        }
        Text(
            "切换后正文/朗读按新文字走，旧音频作废重合成；旧划线位置可能轻微漂移",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(Modifier.height(12.dp))
    }

    if (fontDialog) {
        val fonts = remember { HearBookFonts.systemFonts() }
        AlertDialog(
            onDismissRequest = { fontDialog = false },
            title = { Text("系统字体") },
            text = {
                if (fonts.isEmpty()) {
                    Text("这台机器读不到 /system/fonts，只能用内置字体。")
                } else {
                    LazyColumn(Modifier.height(360.dp)) {
                        itemsIndexed(fonts) { _, f ->
                            Text(
                                f.label,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        fontDialog = false
                                        onFontPath(f.path)
                                    }
                                    .padding(vertical = 10.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { fontDialog = false }) { Text("关闭") } },
            dismissButton = {
                if (fontPath.isNotEmpty()) {
                    TextButton(onClick = { fontDialog = false; onFontPath("") }) { Text("恢复内置") }
                }
            }
        )
    }
}

/** 抽屉顶部的播放器块：大播放键 + 上下章 + 上下句 + 倍速 + 睡眠 */
@Composable
private fun DrawerPlayerBlock(
    playing: Boolean,
    speed: Float,
    sleepLabel: String,
    play: HearBookSession.PlayState,
    positionMs: Int,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onPrevSentence: () -> Unit,
    onNextSentence: () -> Unit,
    onSpeed: (Float) -> Unit,
    onSleepNext: () -> Unit,
    onSeekTo: (Int, Int) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        val total = play.totalGroups
        // 有可播内容才显示进度滑块：已播 = 之前组的时长 + 组内位置
        if (total > 0 && play.readyGroups > 0) {
            // 拖动只更新本地值，松手才 seek，避免 60 次/秒打爆播放器
            var dragGroup by remember { mutableStateOf<Float?>(null) }
            Slider(
                value = (dragGroup ?: play.curGroup.toFloat())
                    .coerceIn(0f, (total - 1).coerceAtLeast(1).toFloat()),
                onValueChange = { dragGroup = it },
                onValueChangeFinished = {
                    dragGroup?.let { onSeekTo(it.toInt(), 0) }
                    dragGroup = null
                },
                valueRange = 0f..(total - 1).coerceAtLeast(1).toFloat(),
                steps = (total - 2).coerceAtLeast(0),
                modifier = Modifier.fillMaxWidth().height(24.dp),
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    fmtMs(play.groupBaseMs + positionMs),
                    style = MaterialTheme.typography.labelSmall,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    "已生成 ${if (total > 0) play.generated * 100 / total else 0}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    fmtMs(play.knownMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(4.dp))
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
        // 上一章
        Text(
            "‹",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                .clickable(onClickLabel = "上一章", role = Role.Button, onClick = onPrev)
                .semantics { contentDescription = "上一章" }
                .padding(horizontal = 10.dp, vertical = 4.dp)
                .wrapContentSize(Alignment.Center),
        )
        // 播放 / 暂停
        Box(
            Modifier
                .size(36.dp)
                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(18.dp))
                .clickable { onTogglePlay() },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = if (playing) "暂停" else "播放",
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(16.dp)
            )
        }
        // 下一章
        Text(
            "›",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                .clickable(onClickLabel = "下一章", role = Role.Button, onClick = onNext)
                .semantics { contentDescription = "下一章" }
                .padding(horizontal = 10.dp, vertical = 4.dp)
                .wrapContentSize(Alignment.Center),
        )
        // 倍速
        PlayerPill("${speed}x") {
            val all = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
            val i = all.indexOfFirst { it == speed }.coerceAtLeast(0)
            onSpeed(all[(i + 1) % all.size])
        }
        // 睡眠：分钟 → 本章完 → 本段完 → 关，点一下切一档
        PlayerPill(sleepLabel) { onSleepNext() }
        }
        // 上一句 / 下一句：相对当前播放句 ±1（边界夹住）
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SentenceStepButton("上句", "上一句", onPrevSentence, Modifier.weight(1f))
            SentenceStepButton("下句", "下一句", onNextSentence, Modifier.weight(1f))
        }
        Spacer(Modifier.height(2.dp))
    }
}

/** 句级步进按钮：和 PaneTab 同一 48dp 规范 */
@Composable
private fun SentenceStepButton(
    text: String,
    contentDesc: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClickLabel = contentDesc, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = contentDesc }
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 毫秒 -> mm:ss */
private fun fmtMs(ms: Int): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return "%02d:%02d".format(total / 60, total % 60)
}

/** 播放器里的小胶囊按钮（倍速 / 睡眠），点一下切到下一个档位 */
@Composable
private fun PlayerPill(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .height(28.dp)
            .background(
                MaterialTheme.colorScheme.surfaceContainerHighest,
                RoundedCornerShape(14.dp)
            )
            .clickable { onClick() }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun StepChip(text: String, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable(onClickLabel = text, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = text }
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Chip(text: String, active: Boolean, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(
                if (active) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceContainerHighest,
            )
            .clickable(onClickLabel = text, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = text
                stateDescription = if (active) "已选中" else "未选中"
            }
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = if (active) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 正文底部进度条：上 = 本章（拖动松手跳句），下 = 全书细条（拖动松手可跨章跳）。
 * 松手才 seek，拖动中只预览位置，避免每帧重排/重读。
 * scrubLabel 由调用方拼好（拖动时显示目标，如"第 X 章 · 12%"）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderProgressBar(
    chapterFraction: Float,
    bookFraction: Float,
    scrubLabel: String?,
    onChapterScrub: (Float) -> Unit,
    onChapterScrubEnd: () -> Unit,
    onBookScrub: (Float) -> Unit,
    onBookScrubEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 只有一根全书进度条：拖动时滑块上方显示「第N章 章名前几个字」
    BoxWithConstraints(modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        val frac = bookFraction.coerceIn(0f, 1f)
        val labelW = 150.dp
        val maxX = (maxWidth - labelW).coerceAtLeast(0.dp)
        Column(Modifier.fillMaxWidth()) {
            Text(
                text = scrubLabel ?: "",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.offset(x = maxX * frac).width(labelW),
            )
            Slider(
                value = frac,
                onValueChange = onBookScrub,
                onValueChangeFinished = onBookScrubEnd,
                modifier = Modifier.fillMaxWidth().height(36.dp),
            )
        }
    }
}

/** 页脚：左下 页码/总页数，右下 时间 + 电量图形 */
@Composable
fun ReaderFooter(pageText: String, color: Color) {
    val ctx = LocalContext.current
    var now by remember { mutableStateOf("") }
    var level by remember { mutableStateOf(1f) }

    LaunchedEffect(Unit) {
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (true) {
            now = fmt.format(Date())
            delay(20_000)
        }
    }
    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                val l = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val s = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
                if (l >= 0 && s > 0) level = l.toFloat() / s
            }
        }
        runCatching {
            ctx.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }
        onDispose { runCatching { ctx.unregisterReceiver(receiver) } }
    }

    val tint = color.copy(alpha = 0.45f)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 22.dp, end = 22.dp, top = 2.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(pageText, fontSize = 11.sp, color = tint)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(now, fontSize = 11.sp, color = tint)
            Spacer(Modifier.width(6.dp))
            // 电池：外框 + 按电量填充 + 正极小方块
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .width(13.dp)
                        .height(7.dp)
                        .border(1.dp, tint, RoundedCornerShape(2.dp))
                        .padding(1.dp)
                ) {
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(level.coerceIn(0f, 1f))
                            .background(tint, RoundedCornerShape(1.dp))
                    )
                }
                Box(
                    Modifier
                        .width(1.5.dp)
                        .height(3.dp)
                        .background(tint, RoundedCornerShape(1.dp))
                )
            }
        }
    }
}

