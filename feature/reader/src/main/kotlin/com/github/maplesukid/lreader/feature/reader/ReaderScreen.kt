@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.github.maplesukid.lreader.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.maplesukid.lreader.core.model.chapter.ChapterSummary
import com.github.maplesukid.lreader.core.model.playback.PlayState
import com.github.maplesukid.lreader.core.usecase.SearchBookUseCase

data class ReaderUiState(
    val bookTitle: String = "",
    val chapterTitle: String = "",
    val paragraphs: List<String> = emptyList(),
    val chapters: List<ChapterSummary> = emptyList(),
    val searchResults: List<SearchBookUseCase.Hit> = emptyList(),
    val bookmarks: List<com.github.maplesukid.lreader.core.model.annotation.Bookmark> = emptyList(),
    val annotations: List<com.github.maplesukid.lreader.core.model.annotation.Annotation> = emptyList(),
    val chapterIndex: Int = 0,
    val play: PlayState? = null,
    val loading: Boolean = false,
    val error: String? = null,
)

@Composable
fun ReaderScreen(
    state: ReaderUiState,
    onBack: () -> Unit,
    onOpenToc: () -> Unit,
    onTogglePlay: () -> Unit,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onChapterSelected: (Int) -> Unit,
    onSearch: (String) -> Unit,
    onAddBookmark: () -> Unit,
    onRemoveBookmark: (Long) -> Unit,
    onAddAnnotation: (String, String) -> Unit,
    onRemoveAnnotation: (Long) -> Unit,
) {
    var showToc by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    var paged by remember { mutableStateOf(false) }
    var showBookmarks by remember { mutableStateOf(false) }
    var showAnnotations by remember { mutableStateOf(false) }
    val pages = remember(state.paragraphs) { paginate(state.paragraphs) }

    if (showToc) {
        ModalBottomSheet(
            onDismissRequest = { showToc = false },
            sheetState = rememberModalBottomSheetState(),
        ) {
            LazyColumn {
                items(state.chapters) { chapter ->
                    TextButton(
                        onClick = {
                            showToc = false
                            onChapterSelected(chapter.index)
                        },
                    ) {
                        Text("${chapter.index + 1}. ${chapter.title}")
                    }
                }
            }
        }
    }

    if (showBookmarks) {
        AlertDialog(
            onDismissRequest = { showBookmarks = false },
            title = { Text("书签") },
            text = {
                LazyColumn {
                    items(state.bookmarks) { mark ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            TextButton(onClick = { showBookmarks = false; onChapterSelected(mark.chapterIndex) }) {
                                Text("第 ${mark.chapterIndex + 1} 章")
                            }
                            TextButton(onClick = { onRemoveBookmark(mark.id) }) { Text("删除") }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { onAddBookmark(); showBookmarks = false }) { Text("添加当前章") }
            },
        )
    }

    if (showAnnotations) {
        var note by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAnnotations = false },
            title = { Text("标注") },
            text = {
                Column {
                    state.annotations.forEach { annotation ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(annotation.note.ifBlank { annotation.text }.take(24))
                            TextButton(onClick = { onRemoveAnnotation(annotation.id) }) { Text("删除") }
                        }
                    }
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        label = { Text("备注") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onAddAnnotation(state.chapterTitle, note)
                    showAnnotations = false
                }) { Text("添加当前章标注") }
            },
        )
    }

    if (showSearch) {
        SearchDialog(
            results = state.searchResults,
            onSearch = onSearch,
            onDismiss = { showSearch = false },
            onSelect = { hit ->
                showSearch = false
                onChapterSelected(hit.chapterIndex)
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(state.bookTitle, maxLines = 1)
                        if (state.chapterTitle.isNotBlank()) {
                            Text(state.chapterTitle, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                },
                navigationIcon = { TextButton(onClick = onBack) { Text("返回") } },
                actions = {
                    TextButton(onClick = { showSearch = true }) { Text("搜索") }
                    TextButton(onClick = { showBookmarks = true }) { Text("书签") }
                    TextButton(onClick = { showAnnotations = true }) { Text("标注") }
                    TextButton(onClick = { paged = !paged }) {
                        Text(if (paged) "滚动" else "分页")
                    }
                    TextButton(onClick = { showToc = true }) { Text("目录") }
                },
            )
        },
        bottomBar = {
            Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
                Text(
                    text = if (state.play?.playing == true) {
                        "正在播放 · 第 ${(state.play?.curGroup ?: 0) + 1} 组"
                    } else {
                        "未播放"
                    },
                    style = MaterialTheme.typography.labelMedium,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    TextButton(onClick = onPreviousChapter) { Text("上一章") }
                    TextButton(onClick = onTogglePlay) {
                        Text(if (state.play?.playing == true) "暂停" else "播放")
                    }
                    TextButton(onClick = onNextChapter) { Text("下一章") }
                }
            }
        },
    ) { padding ->
        when {
            state.loading -> Box(
                Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator() }

            state.error != null -> Box(
                Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center,
            ) { Text(state.error, color = MaterialTheme.colorScheme.error) }

            paged -> PagedReader(
                pages = pages,
                modifier = Modifier.fillMaxSize().padding(padding),
            )

            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                itemsIndexed(state.paragraphs) { _, paragraph ->
                    SelectionContainer {
                        Text(
                            text = paragraph,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PagedReader(pages: List<List<String>>, modifier: Modifier = Modifier) {
    val pager = rememberPagerState(pageCount = { pages.size.coerceAtLeast(1) })
    Column(modifier) {
        HorizontalPager(
            state = pager,
            modifier = Modifier.weight(1f),
        ) { page ->
            SelectionContainer {
                Text(
                    text = pages.getOrElse(page) { emptyList() }.joinToString("\n\n"),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp),
                )
            }
        }
        Text(
            text = "${pager.currentPage + 1} / ${pages.size.coerceAtLeast(1)}",
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.fillMaxWidth().padding(8.dp),
        )
    }
}

@Composable
private fun SearchDialog(
    results: List<SearchBookUseCase.Hit>,
    onSearch: (String) -> Unit,
    onDismiss: () -> Unit,
    onSelect: (SearchBookUseCase.Hit) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("搜索本书") },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = {
                        query = it
                        onSearch(it)
                    },
                    label = { Text("关键词") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(modifier = Modifier.fillMaxWidth()) {
                    items(results.take(20)) { hit ->
                        TextButton(onClick = { onSelect(hit) }) {
                            Text("第 ${hit.chapterIndex + 1} 章 · ${hit.snippet}")
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

private fun paginate(paragraphs: List<String>, maxChars: Int = 800): List<List<String>> {
    if (paragraphs.isEmpty()) return listOf(emptyList())
    val pages = mutableListOf<List<String>>()
    var current = mutableListOf<String>()
    var chars = 0
    for (p in paragraphs) {
        if (current.isNotEmpty() && chars + p.length > maxChars) {
            pages.add(current)
            current = mutableListOf()
            chars = 0
        }
        current.add(p)
        chars += p.length
    }
    if (current.isNotEmpty()) pages.add(current)
    return pages.ifEmpty { listOf(emptyList()) }
}
