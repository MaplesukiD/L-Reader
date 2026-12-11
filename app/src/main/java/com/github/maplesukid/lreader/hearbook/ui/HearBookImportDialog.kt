package com.github.maplesukid.lreader.hearbook.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.maplesukid.lreader.hearbook.data.ImportPlanChapter
import com.github.maplesukid.lreader.hearbook.data.ImportPreview
import com.github.maplesukid.lreader.hearbook.data.TxtParser

/**
 * 导入预览：自动分章，只允许改书名、给章节改名或排除，确认后才真正写库。
 */
@Composable
internal fun HearBookImportDialog(
    preview: ImportPreview,
    defaultName: String,
    onConfirm: (name: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember(preview) { mutableStateOf(defaultName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { ImportPreviewTitle() },
        text = {
            ImportPreviewBody(
                preview = preview,
                name = name,
                onNameChange = { name = it },
            )
        },
        confirmButton = {
            Button(onClick = { onConfirm(name.ifBlank { defaultName }) }) { Text("导入") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

/** 对话框标题：线上和截图共用同一份（见 BatchImportTitle 的注释）。 */
@Composable
internal fun ImportPreviewTitle() {
    Text("导入书籍", fontWeight = FontWeight.SemiBold)
}

@Composable
internal fun ImportPreviewBody(
    preview: ImportPreview,
    name: String,
    onNameChange: (String) -> Unit,
) {
    // 改任意字段后 +1，强制用最新计划重组（计划对象是可变的）
    var revision by remember(preview) { mutableStateOf(0) }
    var renaming by remember(preview) { mutableStateOf<Int?>(null) }
    @Suppress("UNUSED_EXPRESSION")
    revision

    fun touch() {
        revision++
    }

    val keptCount = preview.chapters.count { !it.drop }
    val bodyNos = remember(revision, preview.chapters.size) {
        TxtParser.bodyChapterNumbers(preview.chapters.map { it.title })
    }
    val hasSpecialMatter = remember(bodyNos) { bodyNos.any { it == 0 } }
    val keptBodyCount = remember(revision, bodyNos) {
        preview.chapters.indices.count { !preview.chapters[it].drop && bodyNos[it] > 0 }
    }
    val keptBodyNos = remember(revision, bodyNos) {
        val out = IntArray(preview.chapters.size)
        var n = 0
        for (i in preview.chapters.indices) {
            if (!preview.chapters[i].drop && bodyNos[i] > 0) {
                n++
                out[i] = n
            }
        }
        out
    }

    Column(Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = name,
            onValueChange = onNameChange,
            label = { Text("书名") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(10.dp))
        Text(
            buildString {
                if (hasSpecialMatter && keptBodyCount > 0) {
                    append("正文 $keptBodyCount 章 + 序/简介等 ${keptCount - keptBodyCount} 篇（点标题可改名）")
                } else {
                    append("自动识别 $keptCount/${preview.chapters.size} 章（点标题可改名）")
                }
                if (!preview.encodingConfident) append(" · 编码 ${preview.encodingLabel}")
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        LazyColumn(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 320.dp)
        ) {
            itemsIndexed(
                preview.chapters,
                key = { index, _ -> index }
            ) { index, plan ->
                val prefix = if (!hasSpecialMatter) {
                    "${index + 1}."
                } else if (plan.drop) {
                    "—"
                } else if (keptBodyNos[index] > 0) {
                    "${keptBodyNos[index]}."
                } else {
                    "[${TxtParser.specialKindLabel(plan.title).ifEmpty { "序" }}]"
                }
                ImportChapterRow(
                    prefix = prefix,
                    plan = plan,
                    renaming = renaming == index,
                    onRename = { renaming = if (renaming == index) null else index },
                    onRenameDone = { renaming = null; touch() },
                    onToggleDrop = {
                        plan.drop = !plan.drop
                        touch()
                    },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))
            }
        }
    }
}

@Composable
private fun ImportChapterRow(
    prefix: String,
    plan: ImportPlanChapter,
    renaming: Boolean,
    onRename: () -> Unit,
    onRenameDone: () -> Unit,
    onToggleDrop: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .alpha(if (plan.drop) 0.45f else 1f)
            .padding(vertical = 2.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "$prefix ${plan.title}",
                style = MaterialTheme.typography.bodySmall,
                textDecoration = if (plan.drop) TextDecoration.LineThrough else TextDecoration.None,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onRename)
                    .padding(vertical = 8.dp, horizontal = 2.dp)
            )
            IconButton(
                onClick = onToggleDrop,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = if (plan.drop) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = if (plan.drop) "恢复章节" else "排除章节",
                    tint = if (plan.drop) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        if (renaming) {
            var draft by remember(plan) { mutableStateOf(plan.title) }
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                trailingIcon = {
                    TextButton(onClick = {
                        if (draft.isNotBlank()) plan.title = draft.trim()
                        onRenameDone()
                    }) { Text("确定") }
                }
            )
        }
    }
}
