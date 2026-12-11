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

private fun shortVoiceTag(modelId: String): String = when (TtsModels.normalizeId(modelId)) {
    TtsModels.FEMALE_YOUNG -> "女青"
    TtsModels.MALE_YOUNG -> "男青"
    else -> "系统"
}

@Composable
private fun VoiceQuickMenu(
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
    }
}

@Composable
private fun MagneticSpeedSliderRow(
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
private fun PillProgressLine(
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
private fun PillQuickChip(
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

/**
 * 专注听书视图（类似微信读书/喜马拉雅全屏播控台）：
 * - 顶栏：左侧展示章名与章序，右上角提供「退出专注」和「退出听书」；
 * - 居中滚动歌词式句子高亮（支持点击任意句直接从此句朗读）；
 * - 大号播放/暂停/上下章按钮，零误触，适合通勤/闭眼/睡前场景。
 */
@Composable
internal fun FocusListeningOverlay(
    bookName: String,
    chapterTitle: String,
    chapterIndex: Int,
    totalChapters: Int,
    bodyChapterNo: Int = chapterIndex + 1,
    bodyTotalChapters: Int = totalChapters,
    specialChapterTag: String = "",
    sentences: List<String>,
    activeSentence: Int,
    palette: ReadPalette,
    playing: Boolean,
    preparing: Boolean,
    speed: Float,
    sleepLabel: String,
    modelId: String,
    statusText: String,
    onBackToText: () -> Unit,
    onExitHear: () -> Unit,
    onTogglePlay: () -> Unit,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onPlaySentence: (Int) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onCycleSleep: () -> Unit,
    onSelectVoice: (modelId: String, voiceId: Int) -> Unit,
) {
    val listState = rememberLazyListState()
    var showVoiceMenu by remember { mutableStateOf(false) }
    val curSent = activeSentence.coerceIn(0, (sentences.size - 1).coerceAtLeast(0))
    var pendingJumpIdx by remember(chapterIndex, sentences.size) { mutableStateOf<Int?>(null) }

    LaunchedEffect(curSent) {
        if (pendingJumpIdx == curSent) pendingJumpIdx = null
    }
    LaunchedEffect(pendingJumpIdx) {
        val target = pendingJumpIdx ?: return@LaunchedEffect
        val vh = listState.layoutInfo.let { it.viewportEndOffset - it.viewportStartOffset }
        val offset = if (vh > 0) -(vh * 0.36f).toInt() else 0
        val dist = kotlin.math.abs(listState.firstVisibleItemIndex - target)
        runCatching {
            if (dist > 12) listState.scrollToItem(target, offset)
            else listState.animateScrollToItem(target, offset)
        }
        kotlinx.coroutines.delay(4500L)
        if (pendingJumpIdx == target) pendingJumpIdx = null
    }

    // 正在朗读的句子变化时自动滚动居中：尊重用户手动浏览，大距离跳转直接 scrollToItem 防缓慢拖拽感
    LaunchedEffect(curSent, sentences.size) {
        if (sentences.isEmpty() || listState.isScrollInProgress || pendingJumpIdx != null) return@LaunchedEffect
        val vh = listState.layoutInfo.let { it.viewportEndOffset - it.viewportStartOffset }
        val offset = if (vh > 0) -(vh * 0.36f).toInt() else 0
        val dist = kotlin.math.abs(listState.firstVisibleItemIndex - curSent)
        runCatching {
            if (dist > 12) listState.scrollToItem(curSent, offset)
            else listState.animateScrollToItem(curSent, offset)
        }
    }

    val isNight = palette.bg.red * 0.3f + palette.bg.green * 0.59f + palette.bg.blue * 0.11f < 0.45f
    val accent = remember(palette.bg, isNight) {
        if (isNight) Color(0xFF8AB4F8) else Color(0xFF4F6D5A)
    }
    val onAccent = if (isNight) Color(0xFF0E1A2B) else Color.White

    Box(
        Modifier
            .fillMaxSize()
            .background(palette.bg)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            )
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            accent.copy(alpha = if (isNight) 0.12f else 0.08f),
                            Color.Transparent,
                        ),
                    )
                )
        )

        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 10.dp),
        ) {
            // 顶栏：左侧章名 + 章序；右上角退出专注 & 退出听书
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        chapterTitle.ifEmpty { "第 ${chapterIndex + 1} 章" },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val subLine = when {
                        bodyChapterNo > 0 && bodyTotalChapters > 0 ->
                            "第 $bodyChapterNo/$bodyTotalChapters 章"
                        specialChapterTag.isNotEmpty() && bodyTotalChapters > 0 ->
                            "$specialChapterTag · 共 $bodyTotalChapters 章"
                        else -> "第 ${chapterIndex + 1}/${totalChapters.coerceAtLeast(1)} 章"
                    }
                    Text(
                        subLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.sub,
                    )
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.text.copy(alpha = 0.08f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(onClick = onBackToText),
                ) {
                    Text(
                        "退出专注",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.text,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                    )
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.text.copy(alpha = 0.08f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(onClick = onExitHear),
                ) {
                    Text(
                        "退出听书",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.sub,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            // 书封小卡 + 书名
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    Modifier
                        .size(54.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(coverColor(bookName)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        bookName.take(1).ifEmpty { "书" },
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        bookName.ifEmpty { "当前书籍" },
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.text,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "${shortVoiceTag(modelId)} · ${formatSpeedLabel(speed)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.sub,
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // 居中同步歌词流（点任意句可从该句接续朗读）
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 36.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                itemsIndexed(sentences, key = { idx, _ -> idx }) { idx, line ->
                    val isCur = idx == curSent
                    val isPendingJump = idx == pendingJumpIdx && !isCur
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontSize = 18.sp,
                            lineHeight = 28.sp,
                            fontWeight = if (isCur || isPendingJump) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = when {
                            isCur -> accent
                            isPendingJump -> accent.copy(alpha = 0.85f)
                            else -> palette.text.copy(alpha = 0.50f)
                        },
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                when {
                                    isCur -> accent.copy(alpha = 0.10f)
                                    isPendingJump -> accent.copy(alpha = 0.06f)
                                    else -> Color.Transparent
                                }
                            )
                            .then(
                                if (isPendingJump) Modifier.border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                                else Modifier
                            )
                            .clickable {
                                pendingJumpIdx = idx
                                onPlaySentence(idx)
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            if (statusText.isNotBlank()) {
                Text(
                    statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.sub,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(4.dp))
            }

            val maxSent = (sentences.size - 1).coerceAtLeast(1)
            var scrubbing by remember { mutableStateOf<Float?>(null) }
            Slider(
                value = scrubbing ?: (curSent.toFloat() / maxSent),
                onValueChange = { scrubbing = it },
                onValueChangeFinished = {
                    val f = scrubbing
                    scrubbing = null
                    if (f != null && sentences.isNotEmpty()) {
                        onPlaySentence((f * maxSent).toInt().coerceIn(0, sentences.lastIndex))
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "第 ${curSent + 1} 句",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.sub,
                )
                Text(
                    "共 ${sentences.size.coerceAtLeast(1)} 句",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.sub,
                )
            }

            Spacer(Modifier.height(12.dp))

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onPrevChapter,
                    enabled = chapterIndex > 0,
                    modifier = Modifier.size(52.dp),
                ) {
                    Icon(
                        Icons.Rounded.SkipPrevious,
                        contentDescription = "上一章",
                        tint = if (chapterIndex > 0) palette.text else palette.sub.copy(alpha = 0.4f),
                        modifier = Modifier.size(34.dp),
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = accent,
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .size(68.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onTogglePlay),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        when {
                            preparing && !playing -> CircularProgressIndicator(
                                modifier = Modifier.size(26.dp),
                                strokeWidth = 2.5.dp,
                                color = onAccent,
                            )
                            playing -> Icon(
                                Icons.Rounded.Pause,
                                contentDescription = "暂停",
                                tint = onAccent,
                                modifier = Modifier.size(34.dp),
                            )
                            else -> Icon(
                                Icons.Rounded.PlayArrow,
                                contentDescription = "播放",
                                tint = onAccent,
                                modifier = Modifier.size(34.dp),
                            )
                        }
                    }
                }

                IconButton(
                    onClick = onNextChapter,
                    enabled = chapterIndex + 1 < totalChapters,
                    modifier = Modifier.size(52.dp),
                ) {
                    Icon(
                        Icons.Rounded.SkipNext,
                        contentDescription = "下一章",
                        tint = if (chapterIndex + 1 < totalChapters) palette.text else palette.sub.copy(alpha = 0.4f),
                        modifier = Modifier.size(34.dp),
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            MagneticSpeedSliderRow(
                speed = speed,
                onSpeedChange = onSpeedChange,
                accentColor = accent,
                textColor = palette.text,
                subColor = palette.sub,
            )

            Spacer(Modifier.height(10.dp))

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = palette.text.copy(alpha = 0.07f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(onClick = onCycleSleep),
                ) {
                    Row(
                        Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Rounded.Bedtime, null, tint = palette.text, modifier = Modifier.size(16.dp))
                        Text(sleepLabel, style = MaterialTheme.typography.labelMedium, color = palette.text)
                    }
                }

                Box {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.text.copy(alpha = 0.07f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { showVoiceMenu = true },
                    ) {
                        Row(
                            Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Rounded.RecordVoiceOver, null, tint = palette.text, modifier = Modifier.size(16.dp))
                            Text(shortVoiceTag(modelId), style = MaterialTheme.typography.labelMedium, color = palette.text)
                        }
                    }
                    VoiceQuickMenu(
                        expanded = showVoiceMenu,
                        modelId = modelId,
                        onDismiss = { showVoiceMenu = false },
                        onSelectVoice = onSelectVoice,
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
        }
    }
}
