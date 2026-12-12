package com.github.maplesukid.lreader.feature.shelf

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.maplesukid.lreader.core.text.TextChapter
import com.github.maplesukid.lreader.core.text.TocParser
import com.github.maplesukid.lreader.core.text.TocParser.TocRuleGroup
import com.github.maplesukid.lreader.core.usecase.ImportPreview

@Composable
fun ImportPreviewDialog(
    preview: ImportPreview,
    currentRuleId: String = TocParser.defaultTocGroup().id,
    onRuleChange: ((TocRuleGroup) -> Unit)? = null,
    onConfirmEdited: ((title: String, chapters: List<TextChapter>) -> Unit)? = null,
    onConfirm: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    var bookTitle by remember(preview) { mutableStateOf(preview.bookTitle) }
    var editableChapters by remember(preview) {
        mutableStateOf(
            if (preview.rawChapters.isNotEmpty()) preview.rawChapters
            else preview.chapters.map { TextChapter(title = it.title, content = "", volume = it.volume) },
        )
    }
    var renameTarget by remember { mutableStateOf<Pair<Int, String>?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导入预览") },
        text = {
            Column {
                OutlinedTextField(
                    value = bookTitle,
                    onValueChange = { bookTitle = it },
                    label = { Text("书名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (onRuleChange != null) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        TocParser.builtinTocGroups.forEach { group ->
                            FilterChip(
                                selected = group.id == currentRuleId,
                                onClick = { onRuleChange(group) },
                                label = { Text(group.name) },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "共 ${editableChapters.size} 章 / ${preview.totalChars} 字",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                    itemsIndexed(editableChapters) { idx, chapter ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${idx + 1}. ${chapter.title}",
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { renameTarget = idx to chapter.title }) {
                                Text("改名")
                            }
                            if (chapter.content.length >= 20) {
                                TextButton(
                                    onClick = {
                                        val next = editableChapters.toMutableList()
                                        val (firstHalf, secondHalf) = splitChapterHalf(chapter.content)
                                        next[idx] = chapter.copy(content = firstHalf)
                                        next.add(
                                            idx + 1,
                                            TextChapter(
                                                title = "${chapter.title}（续）",
                                                content = secondHalf,
                                                volume = chapter.volume,
                                            ),
                                        )
                                        editableChapters = next
                                    },
                                ) { Text("拆分") }
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (onConfirmEdited != null && preview.rawChapters.isNotEmpty()) {
                        onConfirmEdited(bookTitle.trim(), editableChapters)
                    } else {
                        onConfirm()
                    }
                },
            ) { Text("导入") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )

    renameTarget?.let { (idx, initialTitle) ->
        var text by remember(idx, initialTitle) { mutableStateOf(initialTitle) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("修改章名") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val trimmed = text.trim()
                        if (trimmed.isNotEmpty() && idx in editableChapters.indices) {
                            editableChapters = editableChapters.toMutableList().also {
                                it[idx] = it[idx].copy(title = trimmed)
                            }
                        }
                        renameTarget = null
                    },
                ) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("取消") } },
        )
    }
}

private fun splitChapterHalf(content: String): Pair<String, String> {
    val mid = content.length / 2
    val after = content.indexOf('\n', mid)
    val before = content.lastIndexOf('\n', mid)
    val cut = when {
        after in 1 until content.length - 1 -> after
        before > 0 -> before
        else -> mid
    }
    return content.substring(0, cut).trimEnd() to content.substring(cut).trimStart()
}
