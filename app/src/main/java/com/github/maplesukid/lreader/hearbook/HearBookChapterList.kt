@file:OptIn(kotlinx.coroutines.FlowPreview::class)

package com.github.maplesukid.lreader.hearbook

import android.Manifest
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.Image
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

@Composable
internal fun ChapterPane(
    book: BookMeta,
    engineLabel: String,
    tasks: Map<Int, HearBookSession.ChapterTask>,
    readySet: Set<Int>,
    hearMode: Boolean,
    hint: String,
    selectMode: Boolean,
    selected: Map<Int, Boolean>,
    textProgress: Pair<Int, Int>?,
    playingChapter: Int,
    progress: HearBookProgress,
    footer: @Composable () -> Unit = {},
    onBack: () -> Unit,
    onSettings: () -> Unit,
    onEngineClick: () -> Unit,
    onOpenChapter: (Int) -> Unit,
    onContinue: (Int) -> Unit,
    onLongPressChapter: (Int) -> Unit,
    onToggleSelectMode: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onSelect: (Int) -> Unit,
    onGenerateSelected: () -> Unit,
    onGenerateRest: () -> Unit,
    onStop: () -> Unit,
) {
    // 划线列表：和目录同级的一个 tab。进页面/切章后异步读库，保证刚画的线也在
    var annotations by remember(book.id) { mutableStateOf(emptyList<HearAnnotation>()) }
    // 每章「已读 %」：和划线一起异步读，组合期不碰数据库
    var chapterPercents by remember(book.id) { mutableStateOf(IntArray(0)) }
    // false = 目录，true = 划线
    var showAnnotations by remember { mutableStateOf(false) }
    val paneScope = rememberCoroutineScope()

    LaunchedEffect(book.id, textProgress) {
        annotations = progress.annotationsOf(book.id)
        val cur = textProgress?.first
        chapterPercents = IntArray(book.chapters.size) { i ->
            when {
                cur == null -> 0
                i < cur -> 100
                i == cur -> progress.chapterPercent(book.id, i).coerceAtLeast(1)
                else -> 0
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        HearTopBar(
            title = book.name,
            subtitle = "共 ${book.chapters.size} 章",
            onBack = onBack,
            actions = {
            }
        )

        // 目录 / 划线 切换
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PaneTab("目录", !showAnnotations) { showAnnotations = false }
            PaneTab("标注 ${annotations.size}", showAnnotations) { showAnnotations = true }
            Spacer(Modifier.weight(1f))
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.secondaryContainer
            ) {
                Row(
                    Modifier.clickable(onClick = onEngineClick).padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Rounded.Headphones, null,
                        Modifier.size(15.dp),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        engineLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            if (textProgress != null) {
                Text(
                    "上次读到第 ${textProgress.first + 1} 章",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onContinue(textProgress.first) }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                )
            }
        }

        if (hint.isNotEmpty()) {
            Text(
                hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }

        if (showAnnotations) {
            // ===== 标注列表：和目录同级，点击跳转到划线所在位置 =====
            if (annotations.isEmpty()) {
                Text(
                    "还没有标注。\n在正文里长按选中文字，操作栏点「划线」。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp),
                )
            } else {
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 8.dp),
                ) {
                    // key 含起止段+起止字符+时间：只靠「章+起点」在
                    // 一条划线是另一条子集时（起点相同）会重复 → Compose 直接崩
                    itemsIndexed(
                        annotations,
                        key = { _, a ->
                            "${a.chapter}_${a.startParagraph}_${a.startChar}_${a.endParagraph}_${a.endChar}_${a.time}"
                        },
                    ) { _, an ->
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clickable {
                                        // 跳转到划线所在位置：读一章拿到段落结构，
                                        // 把阅读位置落到起点段的首句，再开章
                                        paneScope.launch {
                                            val ch = HearBookSession
                                                .readChapterForPrefetch(book.id, an.chapter)
                                            val firstSentence = if (ch != null) {
                                                val (_, paras) = TxtParser.splitByParagraph(ch.content)
                                                paras.getOrNull(an.startParagraph)?.first ?: 0
                                            } else 0
                                            HearBookSession.saveReadingPosition(an.chapter, firstSentence)
                                            HearBookSession.openChapter(an.chapter)
                                        }
                                    }
                            ) {
                                Text(
                                    "第 ${an.chapter + 1} 章 · 第${an.startParagraph + 1}段",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    an.text,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                "删除",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        paneScope.launch {
                                            progress.removeAnnotation(book.id, an)
                                            annotations = progress.annotationsOf(book.id)
                                        }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    }
                }
            }
        } else {
        // 章内阅读百分比由上面的 LaunchedEffect 一次性读好（原先是每行打 lambda 现查库）。
        // key 里不能带 tasks：生成期间 tasks 每秒变好几次，会拖着全章目重排
        val chapterListState = rememberLazyListState()
        // 进目录：瞬间定位到当前章，不要"从第 1 章滚过来"
        LaunchedEffect(book.id) {
            val target = textProgress?.first
                ?: playingChapter.takeIf { it >= 0 }
                ?: return@LaunchedEffect
            runCatching { chapterListState.scrollToItem(target.coerceAtLeast(0)) }
        }
        // 朗读切章才做平滑跟随（第一次不算）
        var lastFollowedChapter by remember { mutableStateOf(-1) }
        LaunchedEffect(playingChapter) {
            if (playingChapter < 0) return@LaunchedEffect
            if (lastFollowedChapter == -1) {
                lastFollowedChapter = playingChapter
                return@LaunchedEffect
            }
            if (playingChapter == lastFollowedChapter) return@LaunchedEffect
            lastFollowedChapter = playingChapter
            runCatching { chapterListState.animateScrollToItem(playingChapter) }
        }

        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            state = chapterListState,
            contentPadding = PaddingValues(bottom = 12.dp)
        ) {
            itemsIndexed(book.chapters, key = { _, c -> c.index }) { pos, c ->
                val task = tasks[c.index]
                val isReady = readySet.contains(c.index)
                val total = if (task != null && task.total > 0) task.total else c.groupCount
                val done = task?.done ?: if (isReady) total else 0
                val state = when {
                    !hearMode -> ChapterState.NONE
                    task?.state == HearBookSession.TaskState.FAILED -> ChapterState.FAILED
                    isReady -> ChapterState.DONE
                    task?.state == HearBookSession.TaskState.RUNNING -> ChapterState.RUNNING
                    task?.state == HearBookSession.TaskState.QUEUED -> ChapterState.QUEUED
                    done > 0 -> ChapterState.PARTIAL
                    else -> ChapterState.NONE
                }

                ChapterRow(
                    index = pos + 1,
                    // 编号与章节名之间空一格，和阅读页页头一致
                    title = splitChapterTitle(c.title),
                    state = state,
                    done = done,
                    total = total,
                    highlight = textProgress?.first == c.index,
                    playing = playingChapter == c.index,
                    readPercent = chapterPercents.getOrElse(pos) { 0 },
                    selectMode = selectMode,
                    selected = selected[c.index] == true,
                    onClick = { if (selectMode) onSelect(c.index) else onOpenChapter(c.index) },
                    onLongClick = { if (!selectMode) onLongPressChapter(c.index) },
                )
            }
        }
        } // end: 目录分支（showAnnotations == false）

        // 底部批量条：多选时一定要出现，否则没法退出
        if (!showAnnotations && (hearMode || selectMode)) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 3.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!selectMode) {
                        BottomAction("多选", onToggleSelectMode)
                        BottomAction("生成全部未完", onGenerateRest)
                        Spacer(Modifier.weight(1f))
                        BottomAction("停止", onStop)
                    } else {
                        BottomAction("取消", onToggleSelectMode)
                        BottomAction("全选", onToggleSelectAll)
                        Spacer(Modifier.weight(1f))
                        BottomAction("生成选中(${selected.size})", onGenerateSelected, primary = true)
                    }
                }
            }
        }

        footer()
        }
    }

/** 目录/划线 顶部小切换按钮 */@Composable
internal fun PaneTab(text: String, active: Boolean, onClick: () -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = if (active) MaterialTheme.colorScheme.onPrimary
        else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(
                if (active) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceContainerHighest
            )
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ChapterRow(
    index: Int,
    title: String,
    state: ChapterState,
    done: Int,
    total: Int,
    highlight: Boolean,
    playing: Boolean,
    readPercent: Int,
    selectMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(
                when {
                    playing -> MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                    highlight -> MaterialTheme.colorScheme.primary.copy(alpha = 0.04f)
                    else -> Color.Transparent
                }
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 多选时才显示勾选框；平时不显示序号列——章节名里本来就带「第X章」，
        // 再补一列数字变成「111 第111章 …」，又丑又冗余
        if (selectMode) {
            Box(
                Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(
                        if (selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surfaceContainerHighest
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (selected) {
                    Icon(
                        Icons.Rounded.Check, null,
                        Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.onPrimary
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
        }

        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (playing || highlight) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (readPercent > 0) {
                Spacer(Modifier.height(3.dp))
                Text(
                    if (readPercent >= 100) "已读 100%" else "已读 $readPercent%",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (readPercent >= 100) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (state == ChapterState.RUNNING || state == ChapterState.PARTIAL ||
                state == ChapterState.QUEUED
            ) {
                Spacer(Modifier.height(3.dp))
                LinearProgressIndicator(
                    progress = { if (total > 0) done.toFloat() / total else 0f },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                )
            }
        }

        Spacer(Modifier.width(10.dp))
        ChapterBadge(state, done, total)
    }
}

@Composable
internal fun ChapterBadge(state: ChapterState, done: Int, total: Int) {
    val pct = if (total > 0) (done * 100 / total) else 0
    val text: String
    val color: Color
    when (state) {
        ChapterState.DONE -> {
            text = "已完成"; color = MaterialTheme.colorScheme.primary
        }
        ChapterState.RUNNING -> {
            text = "$pct%"; color = MaterialTheme.colorScheme.primary
        }
        ChapterState.QUEUED -> {
            text = "$pct%"; color = MaterialTheme.colorScheme.onSurfaceVariant
        }
        ChapterState.PARTIAL -> {
            text = "$pct%"; color = MaterialTheme.colorScheme.onSurfaceVariant
        }
        ChapterState.FAILED -> {
            text = "失败"; color = MaterialTheme.colorScheme.error
        }
        ChapterState.NONE -> {
            text = ""; color = MaterialTheme.colorScheme.outline
        }
    }
    if (text.isNotEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (state == ChapterState.DONE) {
                Icon(
                    Icons.Rounded.Check, null,
                    Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(3.dp))
            }
            Text(
                text,
                style = MaterialTheme.typography.labelMedium,
                color = color
            )
        }
    }
}

@Composable
internal fun BottomAction(text: String, onClick: () -> Unit, primary: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = if (primary) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    )
}

// =====================================================================
// 阅读
// =====================================================================

