@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.github.maplesukid.lreader.feature.shelf

import android.graphics.BitmapFactory
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.book.BookSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ShelfUiState(
    val books: List<BookSummary> = emptyList(),
    val groups: List<String> = emptyList(),
    val selectedGroup: String? = null,
    val query: String = "",
    val sortMode: Int = 0,
    val loading: Boolean = false,
    val error: String? = null,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShelfScreen(
    state: ShelfUiState,
    onBookClick: (BookSummary) -> Unit,
    onGroupSelected: (String?) -> Unit,
    onImportClick: () -> Unit,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit = {},
    showSettingsAction: Boolean = false,
    onOpenListen: (BookSummary) -> Unit = {},
    onBookDetails: (BookSummary) -> Unit = {},
    onQueryChange: (String) -> Unit = {},
    onSortChange: (Int) -> Unit = {},
    coverOf: suspend (BookId) -> ByteArray? = { null },
    coverVersion: Int = 0,
) {
    var showSearch by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("书架") },
                actions = {
                    IconButton(onClick = {
                        showSearch = !showSearch
                        if (!showSearch && state.query.isNotEmpty()) onQueryChange("")
                    }) {
                        Icon(Icons.Rounded.Search, contentDescription = "搜索书架")
                    }
                    TextButton(onClick = onImportClick) { Text("导入") }
                    if (showSettingsAction) {
                        TextButton(onClick = onOpenSettings) { Text("设置") }
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (showSearch) {
                OutlinedTextField(
                    value = state.query,
                    onValueChange = onQueryChange,
                    placeholder = { Text("搜索书名或作者") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(0 to "最近", 1 to "书名", 2 to "章数").forEach { (mode, label) ->
                    item(key = "sort-$mode") {
                        FilterChip(
                            selected = state.sortMode == mode,
                            onClick = { onSortChange(mode) },
                            label = { Text(label) },
                        )
                    }
                }
                if (state.groups.isNotEmpty()) {
                    item(key = "grp-all") {
                        FilterChip(
                            selected = state.selectedGroup == null,
                            onClick = { onGroupSelected(null) },
                            label = { Text("全部") },
                        )
                    }
                    items(state.groups, key = { "grp-$it" }) { group ->
                        FilterChip(
                            selected = state.selectedGroup == group,
                            onClick = { onGroupSelected(group) },
                            label = { Text(group.ifBlank { "未分组" }) },
                        )
                    }
                }
            }

            when {
                state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }

                state.error != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(state.error, color = MaterialTheme.colorScheme.error)
                        AssistChip(onClick = onRefresh, label = { Text("重试") })
                    }
                }

                state.books.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        if (state.query.isNotBlank()) "没有匹配的书籍" else "书架为空，先导入一本 TXT",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }

                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 84.dp),
                ) {
                    items(state.books, key = { it.id.value }) { book ->
                        BookRowCard(
                            book = book,
                            coverOf = coverOf,
                            coverVersion = coverVersion,
                            onClick = { onBookClick(book) },
                            onListen = { onOpenListen(book) },
                            onDetails = { onBookDetails(book) },
                        )
                        HorizontalDivider(
                            Modifier.padding(horizontal = 16.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookRowCard(
    book: BookSummary,
    coverOf: suspend (BookId) -> ByteArray?,
    coverVersion: Int,
    onClick: () -> Unit,
    onListen: () -> Unit,
    onDetails: () -> Unit,
) {
    val coverBitmap by produceState<ImageBitmap?>(null, book.id, coverVersion) {
        value = withContext(Dispatchers.IO) {
            val bytes = runCatching { coverOf(book.id) }.getOrNull() ?: return@withContext null
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onDetails,
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(width = 52.dp, height = 72.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            val bmp = coverBitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = book.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(
                    text = book.title.take(1),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = book.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = buildString {
                    if (book.author.isNotBlank()) append(book.author).append(" · ")
                    append("${book.chapterCount} 章 · ${book.totalChars / 10000}万字")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
            IconButton(onClick = onListen, modifier = Modifier.size(36.dp)) {
                Icon(
                    Icons.Rounded.Headphones,
                    contentDescription = "听书",
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
