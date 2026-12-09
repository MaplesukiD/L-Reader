package com.github.maplesukid.lreader.hearbook

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 阅读页抽屉：
 * - 主面板（stage = 1）：单一全书阅读进度条（含上/下一章切换）+（听书时）播放控制卡片
 * - 排版面板（stage = 2）：字号/行距/段距/主题色卡/字体/翻页/亮度/简繁
 * - 底部常驻栏：目录 / 听书 / 排版 / 夜间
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
    sleepLabel: String,
    play: HearBookSession.PlayState,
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
    statusText: String = "",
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
            statusText = statusText,
        )
    }
}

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
    sleepLabel: String,
    play: HearBookSession.PlayState,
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
    statusText: String = "",
) {
    // 1 = 主面板（唯一进度条 + 听书卡），2 = 排版设置面板
    var stage by remember { mutableStateOf(1) }
    androidx.activity.compose.BackHandler(enabled = stage == 2) {
        stage = 1
    }

    Column(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
    ) {
        if (stage == 1) {
            ModeSwitcherBar(
                hearMode = hearMode,
                onSelectHear = onHearMode,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
            )
            if (hearMode) {
                DrawerPlayerBlock(
                    playing = playing,
                    speed = speed,
                    sleepLabel = sleepLabel,
                    play = play,
                    positionMs = positionMs,
                    statusText = statusText,
                    onTogglePlay = onTogglePlay,
                    onPrev = onPrevChapter,
                    onNext = onNextChapter,
                    onPrevSentence = onPrevSentence,
                    onNextSentence = onNextSentence,
                    onSpeed = onSpeed,
                    onSleepNext = onSleepNext,
                )
            }

            ReaderProgressBar(
                chapter = chapter,
                chapterTitles = chapterTitles,
                bookFraction = bookFraction,
                scrubLabel = scrubLabel,
                onBookScrub = onBookScrub,
                onBookScrubEnd = onBookScrubEnd,
                onPrevChapter = { if (chapter > 0) onSeekChapter(chapter - 1) },
                onNextChapter = { if (chapter + 1 < chapterTitles.size) onSeekChapter(chapter + 1) },
                modifier = Modifier.padding(top = 6.dp, bottom = 6.dp),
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
                autoPage = autoPage,
                autoPageSec = autoPageSec,
                autoScrollSpeed = autoScrollSpeed,
                skipBrackets = skipBrackets,
                onFontSize = onFontSize,
                onLineHeight = onLineHeight,
                paraGap = paraGap,
                onParaGap = onParaGap,
                onTheme = onTheme,
                onFont = onFont,
                onFontPath = onFontPath,
                onReadMode = onReadMode,
                onAutoPage = onAutoPage,
                onAutoPageSec = onAutoPageSec,
                onAutoScrollSpeed = onAutoScrollSpeed,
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

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        BottomDrawerBar(
            hearMode = hearMode,
            nightMode = nightMode,
            settingsActive = stage == 2,
            onChapters = onOpenChapters,
            onNight = onNightToggle,
            onSwitchMode = { onHearMode(!hearMode) },
            onToggleSettings = { stage = if (stage == 2) 1 else 2 },
        )
    }
}

/** 阅读模式 / 听书模式 互斥切换栏：明确表达两种对等模式，而不是单一开关 */
@Composable
private fun ModeSwitcherBar(
    hearMode: Boolean,
    onSelectHear: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ModeTab(
                label = "阅读模式",
                icon = Icons.AutoMirrored.Rounded.MenuBook,
                selected = !hearMode,
                onClick = { if (hearMode) onSelectHear(false) },
                modifier = Modifier.weight(1f),
            )
            ModeTab(
                label = "听书模式",
                icon = Icons.Rounded.Headphones,
                selected = hearMode,
                onClick = { if (!hearMode) onSelectHear(true) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ModeTab(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent
    val fg = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .clickable(onClickLabel = label, role = Role.Tab, onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = fg,
        )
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
    onToggleSettings: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        DrawerButton("目录", Icons.AutoMirrored.Rounded.List, false, onChapters)
        DrawerButton(
            text = if (hearMode) "切回阅读" else "切换听书",
            icon = if (hearMode) Icons.AutoMirrored.Rounded.MenuBook else Icons.Rounded.Headphones,
            active = false,
            onClick = onSwitchMode,
        )
        DrawerButton("排版", Icons.Rounded.Tune, settingsActive, onToggleSettings)
        DrawerButton(
            if (nightMode) "日间" else "夜间",
            if (nightMode) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
            nightMode,
            onNight,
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
    val color = if (active) MaterialTheme.colorScheme.primary
    else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (active) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                else Color.Transparent
            )
            .clickable(onClickLabel = text, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = text }
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = text,
            tint = color,
            modifier = Modifier.size(22.dp)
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
    autoPage: Boolean,
    autoPageSec: Int,
    autoScrollSpeed: Float,
    skipBrackets: Boolean,
    onFontSize: (Int) -> Unit,
    onLineHeight: (Int) -> Unit,
    paraGap: Int,
    onParaGap: (Int) -> Unit,
    onTheme: (Int) -> Unit,
    onFont: (Int) -> Unit,
    onFontPath: (String) -> Unit,
    onReadMode: (Int) -> Unit,
    onAutoPage: (Boolean) -> Unit,
    onAutoPageSec: (Int) -> Unit,
    onAutoScrollSpeed: (Float) -> Unit,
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
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 排版数值：每项一行，留足呼吸空间不挤压
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StepperRow(
                label = "字号",
                valueText = "$fontSize",
                canDec = fontSize > AppSettings.FONT_MIN,
                canInc = fontSize < AppSettings.FONT_MAX,
                onDec = { onFontSize((fontSize - 1).coerceIn(AppSettings.FONT_MIN, AppSettings.FONT_MAX)) },
                onInc = { onFontSize((fontSize + 1).coerceIn(AppSettings.FONT_MIN, AppSettings.FONT_MAX)) },
            )
            StepperRow(
                label = "行距",
                valueText = "$lineHeight",
                canDec = lineHeight > AppSettings.LINE_MIN,
                canInc = lineHeight < AppSettings.LINE_MAX,
                onDec = { onLineHeight((lineHeight - 1).coerceIn(AppSettings.LINE_MIN, AppSettings.LINE_MAX)) },
                onInc = { onLineHeight((lineHeight + 1).coerceIn(AppSettings.LINE_MIN, AppSettings.LINE_MAX)) },
            )
            StepperRow(
                label = "段距",
                valueText = "$paraGap",
                canDec = paraGap > 0,
                canInc = paraGap < 40,
                onDec = { onParaGap((paraGap - 2).coerceIn(0, 40)) },
                onInc = { onParaGap((paraGap + 2).coerceIn(0, 40)) },
            )
        }

        // 阅读主题：真实色卡预览
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("背景主题", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                READ_THEMES.forEachIndexed { i, palette ->
                    val selected = themeIdx == i
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.bg,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .border(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outlineVariant,
                                shape = RoundedCornerShape(12.dp),
                            )
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onTheme(i) },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                palette.name,
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.text,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
            }
        }

        // 翻页方式
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("翻页方式", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("滚动", "覆盖", "平移", "无动画").forEachIndexed { i, name ->
                    FilterChip(
                        selected = readMode == i,
                        onClick = { onReadMode(i) },
                        label = { Text(name) },
                    )
                }
            }
        }

        // 字体与简繁
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("字体与繁简", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf("默认", "衬线", "等宽").forEachIndexed { i, name ->
                    FilterChip(
                        selected = fontPath.isEmpty() && fontIdx == i,
                        onClick = { onFont(i); onFontPath("") },
                        label = { Text(name) },
                    )
                }
                FilterChip(
                    selected = fontPath.isNotEmpty(),
                    onClick = { fontDialog = true },
                    label = {
                        Text(
                            if (fontPath.isNotEmpty()) java.io.File(fontPath).nameWithoutExtension.take(6)
                            else "系统字体…"
                        )
                    },
                )
            }
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf("原文" to "orig", "简体" to "hans", "繁体" to "hant").forEach { (name, v) ->
                    FilterChip(
                        selected = script == v,
                        onClick = { if (script != v) onScript(v) },
                        label = { Text(name) },
                    )
                }
            }
        }

        // 屏幕亮度与方向
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("屏幕显示", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.Brightness6,
                    contentDescription = "亮度",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Slider(
                    value = brightness ?: 0.5f,
                    onValueChange = { onBrightness(it) },
                    valueRange = 0.05f..1f,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                FilterChip(
                    selected = brightness == null,
                    onClick = { onBrightness(if (brightness == null) 0.5f else null) },
                    label = { Text("自动") },
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("跟随系统", "竖屏", "横屏").forEachIndexed { i, name ->
                    FilterChip(
                        selected = orientation == i,
                        onClick = { onOrientation(i) },
                        label = { Text(name) },
                    )
                }
            }
        }

        // 开关项
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (!hearMode) {
                DrawerSwitchRow(
                    title = "自动翻页",
                    subtitle = if (readMode == 0) "按倍速匀速滚动" else "每隔 $autoPageSec 秒翻一页",
                    checked = autoPage,
                    onCheckedChange = onAutoPage,
                )
                if (autoPage) {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (readMode == 0) {
                            listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).forEach { sp ->
                                FilterChip(
                                    selected = autoScrollSpeed == sp,
                                    onClick = { onAutoScrollSpeed(sp) },
                                    label = { Text("${sp}x") },
                                )
                            }
                        } else {
                            listOf(5, 10, 15, 30, 60).forEach { sec ->
                                FilterChip(
                                    selected = autoPageSec == sec,
                                    onClick = { onAutoPageSec(sec) },
                                    label = { Text("${sec}s") },
                                )
                            }
                        }
                    }
                }
            } else {
                DrawerSwitchRow(
                    title = "跳过括号内容",
                    subtitle = "（笑）（注）等注释朗读时跳过",
                    checked = skipBrackets,
                    onCheckedChange = onSkipBrackets,
                )
            }

            DrawerSwitchRow(
                title = "全屏沉浸阅读",
                subtitle = "隐藏系统状态栏与导航栏",
                checked = fullscreen,
                onCheckedChange = onFullscreen,
            )
        }
    }

    if (fontDialog) {
        val fonts = remember { HearBookFonts.systemFonts() }
        AlertDialog(
            onDismissRequest = { fontDialog = false },
            title = { Text("系统字体") },
            text = {
                if (fonts.isEmpty()) {
                    Text("读取不到系统字体目录，只能使用内置字体。")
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
                    TextButton(onClick = { fontDialog = false; onFontPath("") }) { Text("恢复默认") }
                }
            }
        )
    }
}

@Composable
private fun StepperRow(
    label: String,
    valueText: String,
    canDec: Boolean,
    canInc: Boolean,
    onDec: () -> Unit,
    onInc: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        FilledTonalIconButton(
            onClick = onDec,
            enabled = canDec,
            modifier = Modifier.size(36.dp),
        ) {
            Icon(Icons.Rounded.Remove, contentDescription = "减小$label", modifier = Modifier.size(18.dp))
        }
        Text(
            valueText,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        FilledTonalIconButton(
            onClick = onInc,
            enabled = canInc,
            modifier = Modifier.size(36.dp),
        ) {
            Icon(Icons.Rounded.Add, contentDescription = "增大$label", modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun DrawerSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/** 抽屉里的听书控制卡片：状态指示 + 紧凑播控按钮 + 倍速/睡眠胶囊（不再叠放第二根大滑块） */
@Composable
private fun DrawerPlayerBlock(
    playing: Boolean,
    speed: Float,
    sleepLabel: String,
    play: HearBookSession.PlayState,
    positionMs: Int,
    statusText: String,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onPrevSentence: () -> Unit,
    onNextSentence: () -> Unit,
    onSpeed: (Float) -> Unit,
    onSleepNext: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
            val total = play.totalGroups
            if (play.preparing) {
                Text(
                    statusText.ifEmpty { "正在加载语音与生成音频…" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.dp))
                Spacer(Modifier.height(8.dp))
            } else if (total > 0 && play.readyGroups > 0) {
                val curMs = (play.groupBaseMs + positionMs).coerceAtLeast(0)
                val knownMs = play.knownMs.coerceAtLeast(1)
                val audioFrac = (curMs.toFloat() / knownMs).coerceIn(0f, 1f)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        fmtMs(curMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        if (play.generated < total) "音频缓冲 ${play.generated * 100 / total}%"
                        else "本章音频已就绪",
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
                LinearProgressIndicator(
                    progress = { audioFrac },
                    modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
                )
                Spacer(Modifier.height(8.dp))
            } else if (statusText.isNotEmpty()) {
                val isErr = statusText.contains("失败") || statusText.contains("出错") || statusText.contains("不可用")
                Text(
                    statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isErr) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(6.dp))
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onPrev) {
                    Icon(
                        imageVector = Icons.Rounded.SkipPrevious,
                        contentDescription = "上一章",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FilledTonalIconButton(onClick = onPrevSentence) {
                    Icon(
                        imageVector = Icons.Rounded.FastRewind,
                        contentDescription = "上一句",
                    )
                }
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .clickable(
                            onClickLabel = if (playing) "暂停" else "播放",
                            role = Role.Button,
                            onClick = onTogglePlay,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (playing) "暂停" else "播放",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(26.dp),
                    )
                }
                FilledTonalIconButton(onClick = onNextSentence) {
                    Icon(
                        imageVector = Icons.Rounded.FastForward,
                        contentDescription = "下一句",
                    )
                }
                IconButton(onClick = onNext) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = "下一章",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlayerPill(
                    icon = Icons.Rounded.Speed,
                    text = "${speed}x",
                ) {
                    val all = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
                    val i = all.indexOfFirst { it == speed }.coerceAtLeast(0)
                    onSpeed(all[(i + 1) % all.size])
                }
                Spacer(Modifier.width(12.dp))
                PlayerPill(
                    icon = Icons.Rounded.Bedtime,
                    text = sleepLabel,
                    onClick = onSleepNext,
                )
            }
        }
    }
}

/** 毫秒 -> mm:ss */
private fun fmtMs(ms: Int): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return "%02d:%02d".format(total / 60, total % 60)
}

@Composable
private fun PlayerPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Row(
            Modifier
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 唯一全书阅读进度条 + 上/下一章切换按钮。
 */
@Composable
internal fun ReaderProgressBar(
    chapter: Int = 0,
    chapterTitles: List<String> = emptyList(),
    bookFraction: Float,
    scrubLabel: String?,
    onBookScrub: (Float) -> Unit,
    onBookScrubEnd: () -> Unit,
    onPrevChapter: () -> Unit = {},
    onNextChapter: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val frac = bookFraction.coerceIn(0f, 1f)
    val curTitle = chapterTitles.getOrNull(chapter)?.let(::splitChapterTitle)
        ?: "第 ${chapter + 1} 章"
    val labelText = scrubLabel ?: curTitle
    val pctText = "${(frac * 100f).roundToInt()}%"

    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = labelText,
                style = MaterialTheme.typography.labelMedium,
                color = if (scrubLabel != null) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = pctText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onPrevChapter,
                enabled = chapter > 0,
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                    contentDescription = "上一章",
                )
            }
            Slider(
                value = frac,
                onValueChange = onBookScrub,
                onValueChangeFinished = onBookScrubEnd,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onNextChapter,
                enabled = chapterTitles.isEmpty() || chapter + 1 < chapterTitles.size,
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = "下一章",
                )
            }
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
            .navigationBarsPadding()
            .padding(start = 22.dp, end = 22.dp, top = 2.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(pageText, fontSize = 11.sp, color = tint)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(now, fontSize = 11.sp, color = tint)
            Spacer(Modifier.width(6.dp))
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

