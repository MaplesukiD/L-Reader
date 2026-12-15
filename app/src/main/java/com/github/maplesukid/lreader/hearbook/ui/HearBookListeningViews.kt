package com.github.maplesukid.lreader.hearbook.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.maplesukid.tts.local.TtsModelStorage
import com.github.maplesukid.tts.local.TtsModels
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt
import com.github.maplesukid.lreader.hearbook.session.HearBookViewModel
import com.github.maplesukid.lreader.hearbook.reader.ReadPalette
import com.github.maplesukid.lreader.hearbook.audio.SleepTimer

internal const val SPEED_MIN = 0.5f
internal const val SPEED_MAX = 3.0f
private val SPEED_KEY_NODES = listOf(0.5f, 1.0f, 1.5f, 2.0f, 2.5f, 3.0f)

/**
 * 磁性吸附倍速：在 0.5 / 1.0 / 1.5 / 2.0 / 2.5 / 3.0 等关键节点提供平滑吸附阻力，
 * 避免手指微抖调偏；离开节点区间后支持 0.1x 连续精调。
 */
internal fun snapMagneticSpeed(raw: Float): Float {
    val clamped = raw.coerceIn(SPEED_MIN, SPEED_MAX)
    val nearest = SPEED_KEY_NODES.minByOrNull { kotlin.math.abs(it - clamped) }
    if (nearest != null && kotlin.math.abs(nearest - clamped) <= 0.055f) {
        return nearest
    }
    return ((clamped * 10f).roundToInt() / 10f).coerceIn(SPEED_MIN, SPEED_MAX)
}

internal fun isSpeedKeyNode(speed: Float): Boolean =
    SPEED_KEY_NODES.any { kotlin.math.abs(it - speed) < 0.01f }

internal fun formatSpeedLabel(speed: Float): String {
    val rounded = ((speed * 10f).roundToInt() / 10f).coerceIn(SPEED_MIN, SPEED_MAX)
    return "${rounded}x"
}

internal fun sleepLabelOf(mode: SleepTimer.SleepMode, minutes: Int): String = when (mode) {
    SleepTimer.SleepMode.MINUTES -> if (minutes > 0) "${minutes}分" else "睡眠"
    SleepTimer.SleepMode.CHAPTER_END -> "本章完"
    SleepTimer.SleepMode.GROUP_END -> "本段完"
    else -> "睡眠"
}

internal fun cycleSleepTimer(
    vm: HearBookViewModel,
    mode: SleepTimer.SleepMode,
    minutes: Int,
    curGroup: Int,
) {
    when {
        mode == SleepTimer.SleepMode.MINUTES && minutes == 15 -> vm.setSleepTimer(30)
        mode == SleepTimer.SleepMode.MINUTES && minutes == 30 -> vm.setSleepTimer(60)
        mode == SleepTimer.SleepMode.MINUTES && minutes >= 60 -> vm.sleepAtChapterEnd()
        mode == SleepTimer.SleepMode.CHAPTER_END -> vm.sleepAtGroupEnd(curGroup)
        else -> if (mode == SleepTimer.SleepMode.GROUP_END) vm.setSleepTimer(0)
        else vm.setSleepTimer(15)
    }
}

internal fun shortVoiceTag(modelId: String): String = when (TtsModels.normalizeId(modelId)) {
    TtsModels.MULTI_ROLE -> "多角色"
    TtsModels.FEMALE_YOUNG -> "女青"
    TtsModels.MALE_YOUNG -> "男青"
    else -> "语音"
}

@Composable
internal fun VoiceQuickMenu(
    expanded: Boolean,
    modelId: String,
    onDismiss: () -> Unit,
    onSelectVoice: (modelId: String, voiceId: Int) -> Unit,
) {
    val context = LocalContext.current
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
    ) {
        TtsModels.all.forEach { m ->
            val ready = m.id == TtsModels.SYSTEM || TtsModelStorage.isModelReady(context, m.id)
            val cur = TtsModels.normalizeId(modelId) == m.id
            DropdownMenuItem(
                text = {
                    Text(
                        when {
                            cur -> "✓ ${m.name.substringBefore(" ·")}"
                            ready -> m.name.substringBefore(" ·")
                            else -> "${m.name.substringBefore(" ·")}（未下载引擎）"
                        }
                    )
                },
                enabled = ready,
                onClick = {
                    onDismiss()
                    val vid = if (m.id == TtsModels.SYSTEM) 0 else TtsModels.defaultVoiceId(m.id)
                    onSelectVoice(m.id, vid)
                },
            )
        }
        HorizontalDivider()
        val (curModel, curVoice, curDialog) = com.github.maplesukid.lreader.hearbook.session.HearBookSession.voiceState()
        val curDialogFemale = com.github.maplesukid.lreader.hearbook.session.HearBookSession.dialogFemaleVoiceState()
        val normModel = TtsModels.normalizeId(curModel)
        if (normModel == TtsModels.MULTI_ROLE) {
            val kokoroVoices = TtsModels.byId(TtsModels.MULTI_ROLE).voices
            val maleVoices = kokoroVoices.filter { it.name.startsWith("男") }
            val femaleVoices = kokoroVoices.filter { it.name.startsWith("女") || it.name.startsWith("少") }
            kokoroVoices.forEach { v ->
                DropdownMenuItem(
                    text = { Text(if (curVoice == v.id) "✓ 旁白：${v.name}" else "旁白：${v.name}") },
                    onClick = {
                        onDismiss()
                        com.github.maplesukid.lreader.hearbook.session.HearBookSession.setVoice(
                            curModel, v.id, curDialog, curDialogFemale
                        )
                    },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(if (curDialog < 0) "✓ 男声对白：关闭" else "男声对白：关闭") },
                onClick = {
                    onDismiss()
                    com.github.maplesukid.lreader.hearbook.session.HearBookSession.setVoice(
                        curModel,
                        curVoice,
                        com.github.maplesukid.lreader.hearbook.audio.HearBookTts.DIALOG_VOICE_OFF,
                        curDialogFemale,
                    )
                },
            )
            maleVoices.forEach { v ->
                DropdownMenuItem(
                    text = { Text(if (curDialog == v.id) "✓ 男声对白：${v.name}" else "男声对白：${v.name}") },
                    onClick = {
                        onDismiss()
                        com.github.maplesukid.lreader.hearbook.session.HearBookSession.setVoice(
                            curModel, curVoice, v.id, curDialogFemale
                        )
                    },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(if (curDialogFemale < 0) "✓ 女声对白：关闭" else "女声对白：关闭") },
                onClick = {
                    onDismiss()
                    com.github.maplesukid.lreader.hearbook.session.HearBookSession.setVoice(
                        curModel,
                        curVoice,
                        curDialog,
                        com.github.maplesukid.lreader.hearbook.audio.HearBookTts.DIALOG_VOICE_OFF,
                    )
                },
            )
            femaleVoices.forEach { v ->
                DropdownMenuItem(
                    text = { Text(if (curDialogFemale == v.id) "✓ 女声对白：${v.name}" else "女声对白：${v.name}") },
                    onClick = {
                        onDismiss()
                        com.github.maplesukid.lreader.hearbook.session.HearBookSession.setVoice(
                            curModel, curVoice, curDialog, v.id
                        )
                    },
                )
            }
        } else {
            val dialogOptions = listOf(
                com.github.maplesukid.lreader.hearbook.audio.HearBookTts.DIALOG_VOICE_OFF to "对白：关闭（单音色）",
                com.github.maplesukid.lreader.hearbook.audio.HearBookTts.DIALOG_VOICE_FEMALE to "对白：标贝女声",
                com.github.maplesukid.lreader.hearbook.audio.HearBookTts.DIALOG_VOICE_MALE to "对白：超文男声",
            )
            dialogOptions.forEach { (dlgId, label) ->
                val dlgModel = com.github.maplesukid.lreader.hearbook.audio.HearBookTts.dialogModelFor(dlgId)
                val ready = dlgModel == null || TtsModelStorage.isModelReady(context, dlgModel)
                val selected = curDialog == dlgId
                DropdownMenuItem(
                    text = {
                        Text(
                            when {
                                selected -> "✓ $label"
                                ready -> label
                                else -> "$label（未下载引擎）"
                            }
                        )
                    },
                    enabled = ready,
                    onClick = {
                        onDismiss()
                        com.github.maplesukid.lreader.hearbook.session.HearBookSession.setVoice(curModel, curVoice, dlgId)
                    },
                )
            }
        }
    }
}

@Composable
internal fun MagneticSpeedSliderRow(
    speed: Float,
    onSpeedChange: (Float) -> Unit,
    accentColor: Color,
    textColor: Color,
    subColor: Color,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    var draggingValue by remember { mutableStateOf<Float?>(null) }
    var lastSnappedNode by remember(speed) {
        mutableStateOf(if (isSpeedKeyNode(speed)) speed else -1f)
    }
    val displaySpeed = draggingValue ?: speed.coerceIn(SPEED_MIN, SPEED_MAX)

    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Rounded.Speed,
                contentDescription = "朗读倍速",
                tint = subColor,
                modifier = Modifier.size(16.dp),
            )
            Text(
                "倍速",
                style = MaterialTheme.typography.labelMedium,
                color = subColor,
            )
            Slider(
                value = displaySpeed,
                onValueChange = { raw ->
                    val snapped = snapMagneticSpeed(raw)
                    draggingValue = snapped
                    if (isSpeedKeyNode(snapped) && kotlin.math.abs(lastSnappedNode - snapped) > 0.01f) {
                        lastSnappedNode = snapped
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    } else if (!isSpeedKeyNode(snapped)) {
                        lastSnappedNode = -1f
                    }
                    if (kotlin.math.abs(snapped - speed) >= 0.01f) {
                        onSpeedChange(snapped)
                    }
                },
                onValueChangeFinished = {
                    draggingValue = null
                },
                valueRange = SPEED_MIN..SPEED_MAX,
                colors = SliderDefaults.colors(
                    thumbColor = accentColor,
                    activeTrackColor = accentColor,
                    inactiveTrackColor = textColor.copy(alpha = 0.14f),
                ),
                modifier = Modifier.weight(1f),
            )
            Text(
                formatSpeedLabel(displaySpeed),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (isSpeedKeyNode(displaySpeed)) accentColor else textColor,
                textAlign = TextAlign.End,
                modifier = Modifier.width(38.dp),
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 52.dp, end = 44.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            SPEED_KEY_NODES.forEach { node ->
                val active = kotlin.math.abs(displaySpeed - node) < 0.03f
                Text(
                    "${node}x",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) accentColor else subColor.copy(alpha = 0.72f),
                )
            }
        }
    }
}

/**
 * 极细进度线独立订阅 [positionMsFlow]：4Hz 进度推进只重组这一条 2dp 线，
 * 避免拖着外层 MainPager 与整颗药丸按钮每秒重绘 4 次。
 */
@Composable
internal fun PillProgressLine(
    preparing: Boolean,
    playing: Boolean,
    readyGroups: Int,
    knownMs: Int,
    groupBaseMs: Int,
    positionMsFlow: StateFlow<Int>,
) {
    if (preparing && !playing) {
        LinearProgressIndicator(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .height(2.dp),
        )
        return
    }
    if (knownMs > 0 && readyGroups > 0) {
        val posMs by positionMsFlow.collectAsState()
        val frac = ((groupBaseMs + posMs).coerceAtLeast(0).toFloat() / knownMs).coerceIn(0f, 1f)
        LinearProgressIndicator(
            progress = { frac },
            trackColor = Color.Transparent,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .height(2.dp),
        )
    }
}

/**
 * 全应用统一的听书悬浮药丸（阅读正文、目录、书架、设置均复用同一条，不再拆成两套）：
 * - 主条仅保留 4 个宽松热区，防误触：封面章名（点进专注/回正文）、播放/暂停、专注按钮、展开工具；
 * - 底部 2dp 音频进度线独立订阅位置流；
 * - 点开「更多」向上展开磁性吸附倍速滑杆 + 快捷控制行（定时 / 音色 / 下一章 / 贴边收起 / 退出听书）。
 */
@Composable
internal fun UnifiedListeningPill(
    bookName: String,
    chapterTitle: String,
    playing: Boolean,
    preparing: Boolean,
    readyGroups: Int,
    knownMs: Int,
    groupBaseMs: Int,
    positionMsFlow: StateFlow<Int>,
    speed: Float,
    sleepLabel: String,
    modelId: String,
    statusText: String,
    docked: Boolean,
    onDockedChange: (Boolean) -> Unit,
    onBodyTap: () -> Unit,
    onEnterFocus: () -> Unit,
    onTogglePlay: () -> Unit,
    onNextChapter: () -> Unit,
    onSpeedChange: (Float) -> Unit,
    onCycleSleep: () -> Unit,
    onSelectVoice: (modelId: String, voiceId: Int) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var toolsOpen by remember { mutableStateOf(false) }
    var showVoiceMenu by remember { mutableStateOf(false) }

    if (docked) {
        Box(modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                modifier = Modifier
                    .border(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                        CircleShape,
                    )
                    .clickable { onDockedChange(false) },
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (preparing && !playing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    } else {
                        Icon(
                            Icons.Rounded.Headphones,
                            contentDescription = "展开听书药丸",
                            tint = if (playing) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Text(
                        if (playing) "听书中" else "展开",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
        return
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AnimatedVisibility(
            visible = toolsOpen,
            enter = slideInVertically { it / 3 } + fadeIn(),
            exit = slideOutVertically { it / 3 } + fadeOut(),
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.98f),
                tonalElevation = 4.dp,
                shadowElevation = 6.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f),
                        RoundedCornerShape(20.dp),
                    ),
            ) {
                Column(
                    Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MagneticSpeedSliderRow(
                        speed = speed,
                        onSpeedChange = onSpeedChange,
                        accentColor = MaterialTheme.colorScheme.primary,
                        textColor = MaterialTheme.colorScheme.onSurface,
                        subColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PillQuickChip(
                            icon = Icons.Rounded.Bedtime,
                            text = if (sleepLabel == "睡眠") "定时" else sleepLabel,
                            active = sleepLabel != "睡眠",
                            onClick = onCycleSleep,
                        )
                        Box {
                            PillQuickChip(
                                icon = Icons.Rounded.RecordVoiceOver,
                                text = shortVoiceTag(modelId),
                                onClick = { showVoiceMenu = true },
                            )
                            VoiceQuickMenu(
                                expanded = showVoiceMenu,
                                modelId = modelId,
                                onDismiss = { showVoiceMenu = false },
                                onSelectVoice = onSelectVoice,
                            )
                        }
                        PillQuickChip(
                            icon = Icons.Rounded.SkipNext,
                            text = "下一章",
                            onClick = onNextChapter,
                        )
                        PillQuickChip(
                            icon = Icons.Rounded.KeyboardArrowRight,
                            text = "收起",
                            onClick = {
                                toolsOpen = false
                                onDockedChange(true)
                            },
                        )
                        PillQuickChip(
                            icon = Icons.Rounded.Close,
                            text = "退出听书",
                            danger = true,
                            onClick = {
                                toolsOpen = false
                                onClose()
                            },
                        )
                    }
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.97f),
            tonalElevation = 6.dp,
            shadowElevation = 10.dp,
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.32f),
                    RoundedCornerShape(28.dp),
                )
                .clip(RoundedCornerShape(28.dp))
                .clickable(onClick = onBodyTap),
        ) {
            Column(Modifier.fillMaxWidth()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 8.dp, top = 8.dp, bottom = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // 封面圆形耳机徽章
                    Box(
                        Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(
                                if (bookName.isNotEmpty()) coverColor(bookName)
                                else MaterialTheme.colorScheme.primary
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.Headphones,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(19.dp),
                        )
                    }

                    // 章名 + 当前播控副标题
                    Column(Modifier.weight(1f)) {
                        Text(
                            chapterTitle.ifEmpty { "听书准备中" },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val voiceTag = shortVoiceTag(modelId)
                        val isErr = statusText.contains("失败") || statusText.contains("出错") ||
                            statusText.contains("下载") || statusText.contains("不可用")
                        val subtitle = when {
                            isErr -> statusText
                            preparing && !playing -> statusText.ifEmpty { "正在准备音频…" }
                            playing -> "$voiceTag · ${formatSpeedLabel(speed)} 朗读中"
                            else -> "$voiceTag · 已暂停"
                        }
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isErr) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    // 播放 / 暂停 / 准备转圈
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onTogglePlay),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            when {
                                preparing && !playing -> CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                                playing -> Icon(
                                    Icons.Rounded.Pause,
                                    contentDescription = "暂停",
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(20.dp),
                                )
                                else -> Icon(
                                    Icons.Rounded.PlayArrow,
                                    contentDescription = "播放",
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }

                    // 一键专注听书
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(onClick = onEnterFocus),
                    ) {
                        Text(
                            "专注",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        )
                    }

                    // 展开快捷工具（含倍速滑杆与退出听书，避免主条拥挤误触）
                    IconButton(
                        onClick = { toolsOpen = !toolsOpen },
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Tune,
                            contentDescription = "更多听书控制",
                            tint = if (toolsOpen) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }

                // 贴边极细进度条（独立订阅 4Hz 位置流）
                PillProgressLine(
                    preparing = preparing,
                    playing = playing,
                    readyGroups = readyGroups,
                    knownMs = knownMs,
                    groupBaseMs = groupBaseMs,
                    positionMsFlow = positionMsFlow,
                )
            }
        }
    }
}

@Composable
internal fun PillQuickChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    active: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = when {
        danger -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f)
        active -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.75f)
    }
    val fg = when {
        danger -> MaterialTheme.colorScheme.onErrorContainer
        active -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = bg,
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text,
                style = MaterialTheme.typography.labelSmall,
                color = fg,
                maxLines = 1,
            )
        }
    }
}


