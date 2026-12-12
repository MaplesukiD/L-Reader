@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.github.maplesukid.lreader.feature.listen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.maplesukid.lreader.core.model.chapter.ChapterSummary
import com.github.maplesukid.lreader.core.model.playback.ChapterTask
import com.github.maplesukid.lreader.core.model.playback.PlayState

data class ListenUiState(
    val bookTitle: String = "",
    val chapters: List<ChapterSummary> = emptyList(),
    val play: PlayState? = null,
    val tasks: Map<Int, ChapterTask> = emptyMap(),
    val loading: Boolean = false,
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
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(state.bookTitle.ifBlank { "听书" }) },
                navigationIcon = { TextButton(onClick = onBack) { Text("返回") } },
                actions = { TextButton(onClick = onBatchDownload) { Text("批量生成") } },
            )
        },
        bottomBar = {
            Column(Modifier.fillMaxWidth().padding(8.dp)) {
                Text(
                    text = if (state.play?.playing == true) {
                        "播放中 · 第 ${(state.play?.chapter ?: 0) + 1} 章 / 第 ${(state.play?.curGroup ?: 0) + 1} 组"
                    } else {
                        "未播放"
                    },
                    style = MaterialTheme.typography.labelMedium,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    TextButton(onClick = onPreviousChapter) { Text("上一章") }
                    TextButton(onClick = onTogglePlay) {
                        Text(if (state.play?.playing == true) "暂停" else "播放")
                    }
                    TextButton(onClick = onNextChapter) { Text("下一章") }
                }
            }
        },
    ) { padding ->
        if (state.loading) {
            androidx.compose.foundation.layout.Box(
                Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator() }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(state.chapters, key = { it.index }) { chapter ->
                    val task = state.tasks[chapter.index]
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onChapterClick(chapter.index) }
                            .padding(vertical = 10.dp),
                    ) {
                        Text(chapter.title, style = MaterialTheme.typography.bodyLarge)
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
