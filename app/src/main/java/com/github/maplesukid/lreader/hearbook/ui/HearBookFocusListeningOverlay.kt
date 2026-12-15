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


/**
 * 专注听书视图（类似微信读书/喜马拉雅全屏播控台）：
 * - 顶栏：左侧展示章名与章序，右上角提供「退出专注」和「退出听书」；
 * - 居中滚动歌词式句子高亮（支持点击任意句直接从此句朗读）；
 * - 大号播放/暂停/上下章按钮，零误触，适合通勤/闭眼/睡前场景。
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun FocusListeningOverlay(
    bookName: String,
    chapterTitle: String,
    chapterIndex: Int,
    totalChapters: Int,
    chapterProgressLabel: String = "第 ${chapterIndex + 1}/${totalChapters.coerceAtLeast(1)} 章",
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
                    Text(
                        chapterProgressLabel,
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
            val displaySent = scrubbing?.let { f ->
                if (sentences.isNotEmpty()) (f * maxSent).toInt().coerceIn(0, sentences.lastIndex) else curSent
            } ?: curSent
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
                thumb = {
                    Surface(
                        shape = CircleShape,
                        color = accent,
                        shadowElevation = if (scrubbing != null) 4.dp else 2.dp,
                        modifier = Modifier
                            .size(if (scrubbing != null) 22.dp else 18.dp)
                            .border(2.dp, palette.bg, CircleShape),
                    ) {}
                },
                track = { sliderState ->
                    SliderDefaults.Track(
                        sliderState = sliderState,
                        drawStopIndicator = null,
                        thumbTrackGapSize = 0.dp,
                        colors = SliderDefaults.colors(
                            activeTrackColor = accent,
                            inactiveTrackColor = accent.copy(alpha = 0.20f),
                        ),
                        modifier = Modifier.height(8.dp),
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "第 ${displaySent + 1} 句",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (scrubbing != null) accent else palette.sub,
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
