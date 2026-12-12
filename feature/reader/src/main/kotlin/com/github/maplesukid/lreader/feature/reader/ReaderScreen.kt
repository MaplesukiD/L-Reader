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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.maplesukid.lreader.core.text.Pagination
import com.github.maplesukid.lreader.core.usecase.SearchBookUseCase
import kotlinx.coroutines.delay

/**
 * 阅读页：纯展示 + 交互。
 * 排版参数来自设置（ReaderAppearance），分页规则来自 core:text（可单测），
 * 位置变化通过 [onPositionChanged] 回写到会话/进度。
 */
@Composable
fun ReaderScreen(
    state: ReaderUiState,
    onBack: () -> Unit,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onChapterSelected: (Int) -> Unit,
    onPositionChanged: (Int) -> Unit,
    onSearch: (String) -> Unit,
    onTogglePlay: () -> Unit,
    onAddBookmark: () -> Unit,
    onRemoveBookmark: (Long) -> Unit,
    onAddAnnotation: (String) -> Unit,
    onRemoveAnnotation: (Long) -> Unit,
) {
    val appearance = state.appearance
    val targetChars = remember(appearance.fontSize, appearance.lineHeight) {
        Pagination.targetCharsFor(appearance.fontSize, appearance.lineHeight)
    }
    val pages = remember(state.paragraphs, targetChars) {
        Pagination.pages(state.paragraphs, targetChars)
    }
    val pageStarts = remember(pages, state.paragraphs) {
        pages.map { indexes ->
            indexes.firstOrNull()?.let { first ->
                state.paragraphs.take(first).sumOf { it.length }
            } ?: 0
        }
    }
    val paged = appearance.readMode == 1

    var showToc by rememberSaveable { mutableStateOf(false) }
    var showSearch by rememberSaveable { mutableStateOf(false) }
    var showBookmarks by rememberSaveable { mutableStateOf(false) }
    var showAnnotations by rememberSaveable { mutableStateOf(false) }

    val bodyStyle = remember(appearance.fontSize, appearance.lineHeight) {
        TextStyle(
            fontSize = appearance.fontSize.sp,
            lineHeight = appearance.lineHeight.sp,
        )
    }

    val pagerState = rememberPagerState(pageCount = { pages.size.coerceAtLeast(1) })
    val listState = rememberLazyListState()

    if (paged) {
        LaunchedEffect(pagerState.currentPage) { onPositionChanged(pageStarts.getOrElse(pagerState.currentPage) { 0 }) }
        LaunchedEffect(appearance.autoPage, appearance.autoPageSeconds, pagerState.currentPage) {
            if (!appearance.autoPage) return@LaunchedEffect
            delay(appearance.autoPageSeconds.coerceAtLeast(5) * 1000L)
            if (pagerState.currentPage < pages.lastIndex) {
                pagerState.animateScrollToPage(pagerState.currentPage + 1)
            }
        }
    } else {
        LaunchedEffect(listState) {
            snapshotFlow { listState.firstVisibleItemIndex }.collect { index ->
                onPositionChanged(state.paragraphs.take(index).sumOf { it.length })
            }
        }
    }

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
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(onClick = { showBookmarks = false; onChapterSelected(mark.chapterIndex) }) {
                                Text(mark.snippet.ifBlank { "第 ${mark.chapterIndex + 1} 章" })
                            }
                            TextButton(onClick = { onRemoveBookmark(mark.id) }) { Text("删除") }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { onAddBookmark(); showBookmarks = false }) { Text("添加当前位置") }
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
                    onAddAnnotation(note)
                    note = ""
                    showAnnotations = false
                }) { Text("添加当前位置") }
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
                    TextButton(onClick = { showToc = true }) { Text("目录") }
                },
            )
        },
        bottomBar = {
            Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
                Text(
                    text = if (state.playing) "正在播放" else "未播放",
                    style = MaterialTheme.typography.labelMedium,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    TextButton(onClick = onPreviousChapter) { Text("上一章") }
                    TextButton(onClick = onTogglePlay) { Text(if (state.playing) "暂停" else "播放") }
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
                paragraphs = state.paragraphs,
                pagerState = pagerState,
                bodyStyle = bodyStyle,
                paragraphGap = appearance.paragraphGap,
                modifier = Modifier.fillMaxSize().padding(padding),
            )

            else -> ScrollingReader(
                paragraphs = state.paragraphs,
                listState = listState,
                bodyStyle = bodyStyle,
                paragraphGap = appearance.paragraphGap,
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        }
    }
}

@Composable
private fun ScrollingReader(
    paragraphs: List<String>,
    listState: LazyListState,
    bodyStyle: TextStyle,
    paragraphGap: Int,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(paragraphGap.dp),
    ) {
        itemsIndexed(paragraphs) { _, paragraph ->
            Text(text = paragraph, style = bodyStyle, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun PagedReader(
    pages: List<List<Int>>,
    paragraphs: List<String>,
    pagerState: androidx.compose.foundation.pager.PagerState,
    bodyStyle: TextStyle,
    paragraphGap: Int,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        HorizontalPager(state = pagerState, modifier = Modifier.weight(1f)) { page ->
            val indexes = pages.getOrElse(page) { emptyList() }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(paragraphGap.dp),
            ) {
                items(indexes) { index ->
                    Text(text = paragraphs.getOrElse(index) { "" }, style = bodyStyle)
                }
            }
        }
        Text(
            text = "${pagerState.currentPage + 1} / ${pages.size.coerceAtLeast(1)}",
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
                            Text("第 ${hit.chapterIndex + 1} 章 · ${hit.snippet}", fontWeight = FontWeight.Normal)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}
