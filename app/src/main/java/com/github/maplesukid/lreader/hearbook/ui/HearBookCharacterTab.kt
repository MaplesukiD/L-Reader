package com.github.maplesukid.lreader.hearbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.maplesukid.lreader.hearbook.audio.BookCharacterEntry
import com.github.maplesukid.lreader.hearbook.audio.CharacterGender
import com.github.maplesukid.lreader.hearbook.audio.DialogScriptParser.DialogRole

private enum class CharacterFilter { ALL, UNKNOWN, FEMALE, MALE, MANUAL }

/**
 * 目录页「角色」分页：展示本书维护的 v5 三态角色表（男 / 女 / 待确认），支持搜索筛选、
 * 一键切换男/女、手动添加角色、别名合并/拆分、恢复自动识别、删除屏蔽脏词，
 * 以及滑窗扫描与手动「全书扫描」（带进度与暂停）。
 * 修改仅影响后续新生成的音频，不动已缓存旧音频。
 */
@Composable
internal fun BookCharacterTab(
    characters: List<BookCharacterEntry>,
    scanning: Boolean,
    onScan: () -> Unit,
    onSetRole: (name: String, role: DialogRole) -> Unit,
    onClearOverride: (name: String) -> Unit,
    onRemove: (name: String) -> Unit,
    modifier: Modifier = Modifier,
    m1Ready: Boolean = true,
    totalChapters: Int = 0,
    scannedChapters: Int = 0,
    fullScanActive: Boolean = false,
    fullScanDone: Int = 0,
    fullScanTotal: Int = 0,
    includeUnspoken: Boolean = false,
    onToggleIncludeUnspoken: (Boolean) -> Unit = {},
    onFullScan: () -> Unit = {},
    onPauseFullScan: () -> Unit = {},
    onMergeAlias: (alias: String, targetCanonical: String) -> Unit = { _, _ -> },
    onSplitAlias: (alias: String) -> Unit = {},
) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(CharacterFilter.ALL) }
    var showAddDialog by remember { mutableStateOf(false) }
    var mergingEntry by remember { mutableStateOf<BookCharacterEntry?>(null) }

    val unknownCount = remember(characters) { characters.count { it.gender == CharacterGender.UNKNOWN } }
    val femaleCount = remember(characters) { characters.count { it.gender == CharacterGender.FEMALE } }
    val maleCount = remember(characters) { characters.count { it.gender == CharacterGender.MALE } }
    val manualCount = remember(characters) { characters.count { it.isManual } }

    val trimmed = query.trim()
    val filtered = remember(characters, filter, trimmed) {
        val base = characters.filter { entry ->
            val matchFilter = when (filter) {
                CharacterFilter.ALL -> true
                CharacterFilter.UNKNOWN -> entry.gender == CharacterGender.UNKNOWN
                CharacterFilter.FEMALE -> entry.gender == CharacterGender.FEMALE
                CharacterFilter.MALE -> entry.gender == CharacterGender.MALE
                CharacterFilter.MANUAL -> entry.isManual
            }
            val matchQuery = trimmed.isEmpty() ||
                entry.name.contains(trimmed, ignoreCase = true) ||
                entry.aliases.any { it.contains(trimmed, ignoreCase = true) }
            matchFilter && matchQuery
        }
        // 「待确认」页签按发言频次降序置顶，方便用户花 10–30 秒优先点完高频主角
        if (filter == CharacterFilter.UNKNOWN) {
            base.sortedWith(compareByDescending<BookCharacterEntry> { it.speakerCount }.thenBy { it.name })
        } else {
            base
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        // 顶部说明 + 扫描/添加操作条
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "更正仅对新生成音频生效 · 手动优先",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(enabled = !scanning, onClick = onScan),
            ) {
                Row(
                    Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (scanning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(13.dp),
                            strokeWidth = 1.8.dp,
                        )
                    } else {
                        Icon(
                            Icons.Rounded.Refresh,
                            contentDescription = "扫描提取角色",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    Text(
                        if (scanning) "扫描中" else "扫描",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { showAddDialog = true },
            ) {
                Row(
                    Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(
                        Icons.Rounded.Add,
                        contentDescription = "添加角色",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        "添加",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        if (m1Ready && totalChapters > 0) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val progressText = if (fullScanActive && fullScanTotal > 0) {
                        "正在分析全书：$fullScanDone / $fullScanTotal 章"
                    } else {
                        "已分析 $scannedChapters / $totalChapters 章"
                    }
                    Text(
                        progressText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        if (fullScanActive) "暂停" else if (scannedChapters < totalChapters) "全书分析" else "补齐缺章",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { if (fullScanActive) onPauseFullScan() else onFullScan() }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                if (fullScanActive && fullScanTotal > 0) {
                    LinearProgressIndicator(
                        progress = { (fullScanDone.toFloat() / fullScanTotal.toFloat()).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        if (characters.isEmpty()) {
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "还没有本书的角色性别表。\n点击「扫描提取」可自动从正文提取角色，或点「手动添加」直接指定男/女声。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FilledTonalButton(onClick = onScan, enabled = !scanning) {
                        Text(if (scanning) "正在扫描…" else "扫描提取角色")
                    }
                    OutlinedButton(onClick = { showAddDialog = true }) {
                        Text("手动添加")
                    }
                }
            }
        } else {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("搜索角色名") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
            )

            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = filter == CharacterFilter.ALL,
                    onClick = { filter = CharacterFilter.ALL },
                    label = { Text("全部 ${characters.size}") },
                )
                if (unknownCount > 0 || filter == CharacterFilter.UNKNOWN) {
                    FilterChip(
                        selected = filter == CharacterFilter.UNKNOWN,
                        onClick = { filter = CharacterFilter.UNKNOWN },
                        label = { Text("待确认 $unknownCount") },
                    )
                }
                FilterChip(
                    selected = filter == CharacterFilter.FEMALE,
                    onClick = { filter = CharacterFilter.FEMALE },
                    label = { Text("女 $femaleCount") },
                )
                FilterChip(
                    selected = filter == CharacterFilter.MALE,
                    onClick = { filter = CharacterFilter.MALE },
                    label = { Text("男 $maleCount") },
                )
                if (manualCount > 0 || filter == CharacterFilter.MANUAL) {
                    FilterChip(
                        selected = filter == CharacterFilter.MANUAL,
                        onClick = { filter = CharacterFilter.MANUAL },
                        label = { Text("已更正 $manualCount") },
                    )
                }
                if (m1Ready) {
                    FilterChip(
                        selected = includeUnspoken,
                        onClick = { onToggleIncludeUnspoken(!includeUnspoken) },
                        label = { Text("显示未开口") },
                    )
                }
            }

            if (filtered.isEmpty()) {
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(24.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Text(
                        "没有匹配的角色",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .navigationBarsPadding(),
                    contentPadding = PaddingValues(bottom = 84.dp),
                ) {
                    items(filtered, key = { it.name }) { entry ->
                        CharacterGenderRow(
                            entry = entry,
                            onSetRole = { role -> onSetRole(entry.name, role) },
                            onClearOverride = { onClearOverride(entry.name) },
                            onRemove = { onRemove(entry.name) },
                            onOpenAliasDialog = { mergingEntry = entry },
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        var draftName by remember { mutableStateOf("") }
        var draftRole by remember { mutableStateOf(DialogRole.FEMALE) }
        val cleanName = draftName.trim()
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("添加角色") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = draftName,
                        onValueChange = { draftName = it },
                        placeholder = { Text("输入角色名（如 林清寒）") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = "角色名输入框" },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilterChip(
                            selected = draftRole == DialogRole.FEMALE,
                            onClick = { draftRole = DialogRole.FEMALE },
                            label = { Text("女声") },
                        )
                        FilterChip(
                            selected = draftRole == DialogRole.MALE,
                            onClick = { draftRole = DialogRole.MALE },
                            label = { Text("男声") },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = cleanName.isNotEmpty(),
                    onClick = {
                        showAddDialog = false
                        onSetRole(cleanName, draftRole)
                    },
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) { Text("取消") }
            },
        )
    }
    mergingEntry?.let { cur ->
        var targetName by remember(cur.name) { mutableStateOf("") }
        val cleanTarget = targetName.trim()
        AlertDialog(
            onDismissRequest = { mergingEntry = null },
            title = { Text("管理别名 · ${cur.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (cur.aliases.isNotEmpty()) {
                        Text(
                            "当前已归并别名（点击拆分）：",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            cur.aliases.forEach { alias ->
                                FilterChip(
                                    selected = false,
                                    onClick = {
                                        onSplitAlias(alias)
                                        mergingEntry = null
                                    },
                                    label = { Text("$alias ×") },
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = targetName,
                        onValueChange = { targetName = it },
                        placeholder = { Text("输入目标主名以将「${cur.name}」并入") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = cleanTarget.isNotEmpty() && cleanTarget != cur.name,
                    onClick = {
                        onMergeAlias(cur.name, cleanTarget)
                        mergingEntry = null
                    },
                ) { Text("合并") }
            },
            dismissButton = {
                TextButton(onClick = { mergingEntry = null }) { Text("关闭") }
            },
        )
    }
}

@Composable
private fun CharacterGenderRow(
    entry: BookCharacterEntry,
    onSetRole: (DialogRole) -> Unit,
    onClearOverride: () -> Unit,
    onRemove: () -> Unit,
    onOpenAliasDialog: () -> Unit = {},
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenAliasDialog)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    entry.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (entry.aliases.isNotEmpty()) {
                    Text(
                        entry.aliases.joinToString(" / "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            val subtitle = when {
                entry.isManual && entry.hasAutoVotes -> "已手动指定"
                entry.isManual -> "已手动添加"
                entry.hasConflict ->
                    if (entry.speakerCount > 0) "证据冲突 · 待确认 · 发言 ${entry.speakerCount} 次"
                    else "证据冲突 · 待确认"
                entry.gender == CharacterGender.UNKNOWN ->
                    if (entry.speakerCount > 0) "待确认 · 暂用男声 · 发言 ${entry.speakerCount} 次"
                    else "待确认 · 暂用男声"
                entry.speakerCount > 0 -> "发言 ${entry.speakerCount} 次"
                else -> "自动判定"
            }
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = when {
                    entry.isManual -> MaterialTheme.colorScheme.primary
                    entry.hasConflict || entry.gender == CharacterGender.UNKNOWN -> MaterialTheme.colorScheme.tertiary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // 男 / 女 一键切换（待确认状态两者均未选中）
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .padding(2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            GenderToggleChip(
                label = "男",
                contentDesc = "${entry.name}设为男声",
                selected = entry.gender == CharacterGender.MALE,
                isFemale = false,
                onClick = { if (entry.gender != CharacterGender.MALE) onSetRole(DialogRole.MALE) },
            )
            GenderToggleChip(
                label = "女",
                contentDesc = "${entry.name}设为女声",
                selected = entry.gender == CharacterGender.FEMALE,
                isFemale = true,
                onClick = { if (entry.gender != CharacterGender.FEMALE) onSetRole(DialogRole.FEMALE) },
            )
        }

        if (entry.isManual && entry.hasAutoVotes) {
            Text(
                "还原",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onClearOverride)
                    .padding(horizontal = 6.dp, vertical = 6.dp),
            )
        }

        IconButton(
            onClick = onRemove,
            modifier = Modifier.size(32.dp),
        ) {
            Icon(
                Icons.Rounded.Delete,
                contentDescription = "删除${entry.name}",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun GenderToggleChip(
    label: String,
    contentDesc: String,
    selected: Boolean,
    isFemale: Boolean,
    onClick: () -> Unit,
) {
    val bg = when {
        !selected -> MaterialTheme.colorScheme.surfaceContainerHighest
        isFemale -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.primaryContainer
    }
    val fg = when {
        !selected -> MaterialTheme.colorScheme.onSurfaceVariant
        isFemale -> MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.onPrimaryContainer
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = contentDesc }
            .padding(horizontal = 12.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = fg,
        )
    }
}
