package com.github.maplesukid.lreader.feature.shelf

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.maplesukid.lreader.core.model.book.BookSummary
import com.github.maplesukid.lreader.core.model.chapter.ChapterSummary

@Composable
fun BookDetailDialog(
    book: BookSummary,
    chapters: List<ChapterSummary>,
    onDismiss: () -> Unit,
    onRead: () -> Unit,
    onListen: () -> Unit,
    onChapter: (Int) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(book.title) },
        text = {
            Column {
                Text("${book.author.ifBlank { "未知作者" }} · ${book.chapterCount} 章 · ${book.totalChars} 字")
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                    items(chapters) { chapter ->
                        TextButton(onClick = { onChapter(chapter.index) }) {
                            Text("${chapter.index + 1}. ${chapter.title}")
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
}
