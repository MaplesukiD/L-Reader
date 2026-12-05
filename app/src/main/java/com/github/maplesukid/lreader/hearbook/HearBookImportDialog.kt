package com.github.maplesukid.lreader.hearbook

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.nio.charset.Charset

/**
 * 导入预览：第一遍只读了标题，还没写库。
 *
 * 在这里可以：改书名、换编码重跑、换分章规则重跑、给章节改名/合并/拆分/删除。
 * 确认后才真正写库。编码或规则一切换就重跑第一遍，之前的改名/合并等编辑会丢掉
 * （标题列表本身都变了，旧编辑对不上新行）——这是故意的，不做跨规则的编辑映射。
 */
@Composable
internal fun HearBookImportDialog(
    preview: ImportPreview,
    defaultName: String,
    groups: List<TxtParser.TocRuleGroup>,
    onEncodingChange: (Charset?) -> Unit,
    onRulesChange: (TxtParser.TocRuleGroup) -> Unit,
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
                groups = groups,
                onEncodingChange = onEncodingChange,
                onRulesChange = onRulesChange,
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name.ifBlank { defaultName }) }) { Text("导入") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

/** 对话框标题：线上和截图共用同一份（见 BatchImportTitle 的注释）。 */
@Composable
internal fun ImportPreviewTitle() {
    Text("导入预览", fontWeight = FontWeight.SemiBold)
}

@Composable
internal fun ImportPreviewBody(
    preview: ImportPreview,
    name: String,
    onNameChange: (String) -> Unit,
    groups: List<TxtParser.TocRuleGroup>,
    onEncodingChange: (Charset?) -> Unit,
    onRulesChange: (TxtParser.TocRuleGroup) -> Unit,
) {
    // 改任意字段后 +1，强制用最新计划重组（计划对象是可变的）
    var revision by remember(preview) { mutableStateOf(0) }
    var renaming by remember(preview) { mutableStateOf<Int?>(null) }
    var splitting by remember(preview) { mutableStateOf<Int?>(null) }
    @Suppress("UNUSED_EXPRESSION")
    revision

    fun touch() {
        revision++
    }

    Column(Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = name,
            onValueChange = onNameChange,
            label = { Text("书名") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
                Spacer(Modifier.height(8.dp))
                Text(
                    "编码：${preview.encodingLabel}" +
                        if (preview.encodingConfident) "" else "（不太确定，可手动换）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                EncodingRow(
                    current = preview.encoding,
                    onPick = onEncodingChange,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "分章规则",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                RulesRow(
                    groups = if (groups.isEmpty()) listOf(preview.ruleSet) else groups,
                    current = preview.ruleSet,
                    onPick = onRulesChange,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "共 ${preview.chapters.count { !it.drop }} 章" +
                        "（点标题改名；合并=并入上一章；拆分=关键词所在行另起一章）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                LazyColumn(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp)
                ) {
                    itemsIndexed(
                        preview.chapters,
                        key = { index, _ -> index }
                    ) { index, plan ->
                        ImportChapterRow(
                            index = index,
                            plan = plan,
                            renaming = renaming == index,
                            splitting = splitting == index,
                            onRename = { renaming = index },
                            onRenameDone = { renaming = null; touch() },
                            onToggleMerge = {
                                plan.mergeUp = !plan.mergeUp
                                if (plan.mergeUp) plan.splitKeyword = null
                                touch()
                            },
                            onToggleDrop = {
                                plan.drop = !plan.drop
                                touch()
                            },
                            onSplit = { splitting = if (splitting == index) null else index },
                            onSplitDone = { splitting = null; touch() },
                        )
                    }
                }
            }
}

@Composable
private fun EncodingRow(
    current: Charset,
    onPick: (Charset?) -> Unit,
) {
    val options: List<Pair<Charset?, String>> = remember {
        listOf(
            null to "自动",
            Charsets.UTF_8 to "UTF-8",
            Charset.forName("GBK") to "GBK",
            Charset.forName("GB18030") to "GB18030",
            Charsets.UTF_16LE to "UTF-16LE",
            Charsets.UTF_16BE to "UTF-16BE",
            Charset.forName("Big5") to "Big5",
        )
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        for ((cs, label) in options) {
            val on = if (cs == null) false else cs.name() == current.name()
            ChoiceChip(label, on) { onPick(cs) }
        }
    }
}

@Composable
private fun RulesRow(
    groups: List<TxtParser.TocRuleGroup>,
    current: TxtParser.TocRuleGroup,
    onPick: (TxtParser.TocRuleGroup) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        for (g in groups) {
            ChoiceChip(g.name, g.id == current.id) { onPick(g) }
        }
    }
}

@Composable
private fun ChoiceChip(text: String, on: Boolean, onClick: () -> Unit) {
    androidx.compose.foundation.layout.Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (on) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceContainerHighest,
            )
            .clickable(onClickLabel = text, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = text
                stateDescription = if (on) "已选中" else "未选中"
            }
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = if (on) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ImportChapterRow(
    index: Int,
    plan: ImportPlanChapter,
    renaming: Boolean,
    splitting: Boolean,
    onRename: () -> Unit,
    onRenameDone: () -> Unit,
    onToggleMerge: () -> Unit,
    onToggleDrop: () -> Unit,
    onSplit: () -> Unit,
    onSplitDone: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .alpha(if (plan.drop) 0.45f else 1f)
            .padding(vertical = 6.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "${index + 1}. ${plan.title}",
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = onRename)
            )
        }
        if (plan.mergeUp) {
            Text(
                "↑ 将并入上一章",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            MiniAction(if (plan.mergeUp) "取消合并" else "合并↑", onToggleMerge)
            MiniAction("拆分", onSplit)
            MiniAction(if (plan.drop) "恢复" else "删除", onToggleDrop)
        }
        if (renaming) {
            var draft by remember(plan) { mutableStateOf(plan.title) }
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                trailingIcon = {
                    TextButton(onClick = {
                        if (draft.isNotBlank()) plan.title = draft.trim()
                        onRenameDone()
                    }) { Text("确定") }
                }
            )
        }
        if (splitting) {
            var keyword by remember(plan) { mutableStateOf(plan.splitKeyword ?: "") }
            OutlinedTextField(
                value = keyword,
                onValueChange = { keyword = it },
                placeholder = { Text("输入该行包含的文字") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                trailingIcon = {
                    TextButton(onClick = {
                        plan.splitKeyword = keyword.trim().ifBlank { null }
                        if (plan.splitKeyword != null) plan.mergeUp = false
                        onSplitDone()
                    }) { Text("确定") }
                }
            )
        }
    }
}

@Composable
private fun MiniAction(text: String, onClick: () -> Unit) {
    androidx.compose.foundation.layout.Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClickLabel = text, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = text }
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
