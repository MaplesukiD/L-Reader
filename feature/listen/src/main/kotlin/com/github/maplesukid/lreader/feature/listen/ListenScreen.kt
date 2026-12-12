@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.github.maplesukid.lreader.feature.listen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.maplesukid.lreader.core.model.chapter.ChapterSummary
import com.github.maplesukid.lreader.core.model.playback.ChapterTask
import com.github.maplesukid.lreader.core.model.playback.PlayState
import com.github.maplesukid.lreader.core.text.ChapterCatalog
import com.github.maplesukid.lreader.core.tts.api.PackProgress

data class ListenUiState(
    val bookTitle: String = "",
    val chapters: List<ChapterSummary> = emptyList(),
    val play: PlayState? = null,
    val tasks: Map<Int, ChapterTask> = emptyMap(),
    val loading: Boolean = false,
    val packProgress: Map<String, PackProgress> = emptyMap(),
    val sentences: List<String> = emptyList(),
    val currentSentence: Int = 0,
)

@Composable
fun ListenScreen(
    state: ListenUiState,
    onBack: () -> Unit,
    onChapterClick: (Int) -> Unit,
    onTogglePlay: () -> Unit,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onBatchDownload: () -> Unit,
    onDownloadPack: (String) -> Unit = {},
    onDeletePack: (String) -> Unit = {},
    sleepMinutes: Int,
    onSleep: (Int) -> Unit,
    onSentenceClick: (Int) -> Unit = {},
) {
    val catalog = remember(state.chapters) {
        ChapterCatalog.build(state.chapters.map { it.title })
    }
    var tab by remember { mutableIntStateOf(0) }
    val curChapter = (state.play?.chapter ?: 0).coerceAtLeast(0)
    val curChapterTitle = if (state.chapters.isNotEmpty()) {
        catalog.displayTitle(curChapter)
    } else {
        "第 ${curChapter + 1} 章"
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            state.bookTitle.ifBlank { "专注听书" },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            curChapterTitle,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = { TextButton(onClick = onBack) { Text("返回") } },
                actions = {
                    TextButton(onClick = { tab = if (tab == 0) 1 else 0 }) {
                        Text(if (tab == 0) "目录" else "歌词")
                    }
                    TextButton(onClick = onBatchDownload) { Text("批量生成") }
                },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (sleepMinutes > 0) "睡眠 ${sleepMinutes}分" else "睡眠定时",
                            style = MaterialTheme.typography.labelMedium,
                        )
                        listOf(15, 30, 60, 0).forEach { m ->
                            FilterChip(
                                selected = sleepMinutes == m && m > 0,
                                onClick = { onSleep(m) },
                                label = { Text(if (m == 0) "关" else "${m}分") },
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onPreviousChapter) {
                            Icon(Icons.Rounded.SkipPrevious, contentDescription = "上一章", modifier = Modifier.size(32.dp))
                        }
                        FilledIconButton(
                            onClick = onTogglePlay,
                            shape = CircleShape,
                            modifier = Modifier.size(56.dp),
                        ) {
                            Icon(
                                if (state.play?.playing == true) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (state.play?.playing == true) "暂停" else "播放",
                                modifier = Modifier.size(30.dp),
                            )
                        }
                        IconButton(onClick = onNextChapter) {
                            Icon(Icons.Rounded.SkipNext, contentDescription = "下一章", modifier = Modifier.size(32.dp))
                        }
                    }
                }
            }
        },
    ) { padding ->
        if (state.loading) {
            Box(
                Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator() }
        } else if (tab == 0 && state.sentences.isNotEmpty()) {
            val listState = rememberLazyListState()
            val curSent = state.currentSentence.coerceIn(0, state.sentences.lastIndex)
            LaunchedEffect(curSent, state.sentences.size) {
                val vh = listState.layoutInfo.let { it.viewportEndOffset - it.viewportStartOffset }
                val offset = if (vh > 0) -(vh * 0.35f).toInt() else 0
                runCatching { listState.animateScrollToItem(curSent, offset) }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                itemsIndexed(state.sentences) { idx, sentence ->
                    val active = idx == curSent
                    Text(
                        text = sentence,
                        style = if (active) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)
                                else androidx.compose.ui.graphics.Color.Transparent,
                            )
                            .clickable { onSentenceClick(idx) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(state.chapters, key = { it.index }) { chapter ->
                    val task = state.tasks[chapter.index]
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                onChapterClick(chapter.index)
                                tab = 0
                            }
                            .padding(vertical = 10.dp),
                    ) {
                        Text(catalog.displayTitle(chapter.index), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = buildString {
                                append("${chapter.chars} 字")
                                if (chapter.plannedGroups > 0) append(" · ${chapter.plannedGroups} 组")
                                if (task != null) append(" · ${task.state}")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
