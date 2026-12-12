package com.github.maplesukid.lreader.feature.shelf

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.github.maplesukid.lreader.core.model.book.BookSummary
import com.github.maplesukid.lreader.core.model.chapter.ChapterSummary
import com.github.maplesukid.lreader.core.model.settings.Script
import com.github.maplesukid.lreader.core.text.ChapterCatalog

@Composable
fun BookDetailDialog(
    book: BookSummary,
    chapters: List<ChapterSummary>,
    coverBytes: ByteArray? = null,
    onChangeCover: (() -> Unit)? = null,
    onClearCover: (() -> Unit)? = null,
    onRename: ((String) -> Unit)? = null,
    onScriptChange: ((Script) -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onRead: () -> Unit,
    onListen: () -> Unit,
    onChapter: (Int) -> Unit,
) {
    var showRename by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val coverBitmap = remember(coverBytes) {
        coverBytes?.let { bytes ->
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
        }
    }
    val catalog = remember(book.id, book.script, chapters) {
        ChapterCatalog.forBook(book, chapters.map { it.title })
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(book.title) },
        text = {
            Column {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 56.dp, height = 76.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.secondaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (coverBitmap != null) {
                            Image(
                                bitmap = coverBitmap,
                                contentDescription = book.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Text(book.title.take(1), style = MaterialTheme.typography.titleLarge)
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text("${book.author.ifBlank { "未知作者" }} · ${book.chapterCount} 章 · ${book.totalChars} 字")
                        Row {
                            if (onChangeCover != null) {
                                TextButton(onClick = onChangeCover) { Text("更换封面") }
                            }
                            if (coverBitmap != null && onClearCover != null) {
                                Spacer(Modifier.width(4.dp))
                                TextButton(onClick = onClearCover) { Text("清除") }
                            }
                            if (onRename != null) {
                                TextButton(onClick = { showRename = true }) { Text("改名") }
                            }
                            if (onDelete != null) {
                                TextButton(onClick = { confirmDelete = true }) {
                                    Text("删除", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
                if (onScriptChange != null) {
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            Script.ORIGINAL to "原文",
                            Script.SIMPLIFIED to "简体",
                            Script.TRADITIONAL to "繁体",
                        ).forEach { (sc, label) ->
                            FilterChip(
                                selected = book.script == sc,
                                onClick = { onScriptChange(sc) },
                                label = { Text(label) },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                    items(chapters) { chapter ->
                        TextButton(onClick = { onChapter(chapter.index) }) {
                            Text(catalog.displayTitle(chapter.index))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onRead) { Text("阅读") } },
        dismissButton = {
            TextButton(onClick = onListen) { Text("听书") }
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )

    if (showRename && onRename != null) {
        var name by remember(book.title) { mutableStateOf(book.title) }
        AlertDialog(
            onDismissRequest = { showRename = false },
            title = { Text("修改书名") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val t = name.trim()
                        if (t.isNotEmpty()) onRename(t)
                        showRename = false
                    },
                ) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { showRename = false }) { Text("取消") } },
        )
    }

    if (confirmDelete && onDelete != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除《${book.title}》？") },
            text = { Text("将同时删除本书的文本、进度与已生成音频缓存。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        onDelete()
                    },
                ) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
        )
    }
}
