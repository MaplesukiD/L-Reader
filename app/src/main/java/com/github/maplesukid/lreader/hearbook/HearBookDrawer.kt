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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Image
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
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
    bgTexture: Int = 0,
    onBgTexture: (Int) -> Unit = {},
    textureOpacity: Int = 55,
    onTextureOpacity: (Int) -> Unit = {},
    bgImagePath: String = "",
    onPickBgImage: () -> Unit = {},
    onClearBgImage: () -> Unit = {},
    bgOpacity: Int = 25,
    onBgOpacity: (Int) -> Unit = {},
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
            bgTexture = bgTexture,
            onBgTexture = onBgTexture,
            textureOpacity = textureOpacity,
            onTextureOpacity = onTextureOpacity,
            bgImagePath = bgImagePath,
            onPickBgImage = onPickBgImage,
            onClearBgImage = onClearBgImage,
            bgOpacity = bgOpacity,
            onBgOpacity = onBgOpacity,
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
    bgTexture: Int = 0,
    onBgTexture: (Int) -> Unit = {},
    textureOpacity: Int = 55,
    onTextureOpacity: (Int) -> Unit = {},
    bgImagePath: String = "",
    onPickBgImage: () -> Unit = {},
    onClearBgImage: () -> Unit = {},
    bgOpacity: Int = 25,
    onBgOpacity: (Int) -> Unit = {},
) {
    // 1 = 主面板（唯一进度条），2 = 排版设置面板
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
            ReaderProgressBar(
                chapter = chapter,
                chapterTitles = chapterTitles,
                bookFraction = bookFraction,
                scrubLabel = scrubLabel,
                onBookScrub = onBookScrub,
                onBookScrubEnd = onBookScrubEnd,
                onPrevChapter = { if (chapter > 0) onSeekChapter(chapter - 1) },
                onNextChapter = { if (chapter + 1 < chapterTitles.size) onSeekChapter(chapter + 1) },
                modifier = Modifier.padding(top = 12.dp, bottom = 8.dp),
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
                bgTexture = bgTexture,
                onBgTexture = onBgTexture,
                textureOpacity = textureOpacity,
                onTextureOpacity = onTextureOpacity,
                bgImagePath = bgImagePath,
                onPickBgImage = onPickBgImage,
                onClearBgImage = onClearBgImage,
                bgOpacity = bgOpacity,
                onBgOpacity = onBgOpacity,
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
    bgTexture: Int = 0,
    onBgTexture: (Int) -> Unit = {},
    textureOpacity: Int = 55,
    onTextureOpacity: (Int) -> Unit = {},
    bgImagePath: String = "",
    onPickBgImage: () -> Unit = {},
    onClearBgImage: () -> Unit = {},
    bgOpacity: Int = 25,
    onBgOpacity: (Int) -> Unit = {},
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
        // 排版数值：支持整数直接输入 + 快速加减，非法/超限数字不入参
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            NumericInputRow(
                label = "字号",
                value = fontSize,
                min = AppSettings.FONT_MIN,
                max = AppSettings.FONT_MAX,
                step = 1,
                unit = "sp",
                onCommit = onFontSize,
            )
            NumericInputRow(
                label = "行距",
                value = lineHeight,
                min = AppSettings.LINE_MIN,
                max = AppSettings.LINE_MAX,
                step = 1,
                unit = "sp",
                onCommit = onLineHeight,
            )
            NumericInputRow(
                label = "段距",
                value = paraGap,
                min = 0,
                max = 40,
                step = 2,
                unit = "dp",
                onCommit = onParaGap,
            )
        }

        // 1) 阅读背景（仅决定底色，不带透明度）
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("阅读背景", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                READ_THEMES.forEachIndexed { i, palette ->
                    val selected = themeIdx == i
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.bg,
                        modifier = Modifier
                            .width(68.dp)
                            .height(42.dp)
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
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        // 2) 书籍质感（独立于背景颜色，自由组合，支持独立透明度）
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("书籍质感", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                READ_BG_TEXTURES.forEachIndexed { idx, texName ->
                    FilterChip(
                        selected = bgTexture == idx,
                        onClick = { onBgTexture(idx) },
                        label = { Text(texName) },
                    )
                }
            }
            if (bgTexture > 0) {
                OpacitySliderRow(
                    label = "质感透明度",
                    value = textureOpacity,
                    min = 5,
                    max = 100,
                    onChange = onTextureOpacity,
                )
            }
        }

        // 3) 自定义背景图（独立成项，兼具背景与质感）
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("自定义背景图", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = bgImagePath.isNotEmpty(),
                    onClick = onPickBgImage,
                    leadingIcon = {
                        Icon(Icons.Rounded.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    label = { Text(if (bgImagePath.isNotEmpty()) "更换图片" else "选择图片") },
                )
                if (bgImagePath.isNotEmpty()) {
                    FilterChip(
                        selected = false,
                        onClick = onClearBgImage,
                        leadingIcon = {
                            Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(15.dp))
                        },
                        label = { Text("清除图片") },
                    )
                }
            }
            if (bgImagePath.isNotEmpty()) {
                OpacitySliderRow(
                    label = "图片透明度",
                    value = bgOpacity,
                    min = 5,
                    max = 95,
                    onChange = onBgOpacity,
                )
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
private fun OpacitySliderRow(
    label: String,
    value: Int,
    min: Int,
    max: Int,
    onChange: (Int) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(10.dp))
        Slider(
            value = value / 100f,
            onValueChange = { f -> onChange((f * 100f).roundToInt().coerceIn(min, max)) },
            valueRange = (min / 100f)..(max / 100f),
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            "$value%",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun NumericInputRow(
    label: String,
    value: Int,
    min: Int,
    max: Int,
    step: Int,
    unit: String,
    onCommit: (Int) -> Unit,
) {
    var raw by remember(value) { mutableStateOf(value.toString()) }
    val focusManager = LocalFocusManager.current
    val parsed = raw.toIntOrNull()
    val isValid = parsed != null && parsed in min..max

    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(
                "$min–$max $unit",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FilledTonalIconButton(
            onClick = {
                focusManager.clearFocus()
                onCommit((value - step).coerceIn(min, max))
            },
            enabled = value > min,
            modifier = Modifier.size(34.dp),
        ) {
            Icon(Icons.Rounded.Remove, contentDescription = "减小$label", modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .width(64.dp)
                .height(34.dp)
                .border(
                    width = 1.dp,
                    color = if (isValid || raw.isEmpty()) MaterialTheme.colorScheme.outline
                    else MaterialTheme.colorScheme.error,
                    shape = RoundedCornerShape(8.dp),
                )
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            BasicTextField(
                value = raw,
                onValueChange = { next ->
                    // 仅接受整数数字输入；非法或越界字符不入参
                    if (next.isEmpty() || (next.length <= 3 && next.all { it.isDigit() })) {
                        raw = next
                        val n = next.toIntOrNull()
                        if (n != null && n in min..max) {
                            onCommit(n)
                        }
                    }
                },
                singleLine = true,
                textStyle = TextStyle(
                    color = if (isValid || raw.isEmpty()) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.error,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        val n = raw.toIntOrNull()
                        if (n != null && n in min..max) onCommit(n) else raw = value.toString()
                        focusManager.clearFocus()
                    }
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { st ->
                        if (!st.isFocused) {
                            val n = raw.toIntOrNull()
                            if (n == null || n !in min..max) raw = value.toString()
                        }
                    },
            )
        }
        Spacer(Modifier.width(8.dp))
        FilledTonalIconButton(
            onClick = {
                focusManager.clearFocus()
                onCommit((value + step).coerceIn(min, max))
            },
            enabled = value < max,
            modifier = Modifier.size(34.dp),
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

