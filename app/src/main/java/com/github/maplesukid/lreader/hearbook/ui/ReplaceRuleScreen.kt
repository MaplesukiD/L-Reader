package com.github.maplesukid.lreader.hearbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.github.maplesukid.lreader.hearbook.data.HearBookRepository
import com.github.maplesukid.lreader.hearbook.data.ReplaceRule
import com.github.maplesukid.lreader.hearbook.data.ReplaceRules

/**
 * 替换规则管理：列表（开关/排序/增删改）+ 实时预览。
 *
 * 规则改动后书的 FTS 索引与音频签名的版本号跟着变：
 * 下次打开书自动重建索引、旧音频按新签名重合成，这里只管规则本身的 CRUD。
 */
@Composable
fun ReplaceRuleScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val repo = remember(context) { HearBookRepository(context) }
    val scope = rememberCoroutineScope()
    var rules by remember { mutableStateOf<List<ReplaceRule>>(emptyList()) }
    var tip by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<ReplaceRule?>(null) }

    fun reload() {
        scope.launch(Dispatchers.IO) {
            val r = runCatching { repo.replaceRules() }.getOrDefault(emptyList())
            withContext(Dispatchers.Main) { rules = r }
        }
    }
    LaunchedEffect(Unit) { reload() }
    LaunchedEffect(tip) {
        if (tip.isNotEmpty()) {
            kotlinx.coroutines.delay(3000)
            tip = ""
        }
    }

    Scaffold(
        topBar = {
            HearTopBar(title = "替换规则", subtitle = "${rules.size} 条 · 按顺序逐条执行", onBack = onBack)
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { editing = ReplaceRule(name = "", pattern = "", replacement = "") }) {
                Icon(Icons.Rounded.Add, contentDescription = "新增规则")
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Text(
                "导入、阅读与听书均按顺序应用启用中的规则。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            if (tip.isNotEmpty()) {
                Text(
                    tip,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                )
            }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 88.dp)) {
                itemsIndexed(rules, key = { _, r -> r.id }) { index, r ->
                    RuleRow(
                        rule = r,
                        onToggle = {
                            scope.launch(Dispatchers.IO) {
                                runCatching { repo.saveReplaceRule(r.copy(enabled = !r.enabled)) }
                                reload()
                            }
                        },
                        onUp = {
                            if (index > 0) scope.launch(Dispatchers.IO) {
                                val prev = rules[index - 1]
                                runCatching {
                                    repo.saveReplaceRule(r.copy(sort = prev.sort))
                                    repo.saveReplaceRule(prev.copy(sort = r.sort))
                                }
                                reload()
                            }
                        },
                        onDown = {
                            if (index < rules.size - 1) scope.launch(Dispatchers.IO) {
                                val next = rules[index + 1]
                                runCatching {
                                    repo.saveReplaceRule(r.copy(sort = next.sort))
                                    repo.saveReplaceRule(next.copy(sort = r.sort))
                                }
                                reload()
                            }
                        },
                        onEdit = { editing = r },
                        onDelete = {
                            scope.launch(Dispatchers.IO) {
                                runCatching { repo.deleteReplaceRule(r.id) }
                                reload()
                            }
                        },
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                }
            }
        }
    }

    editing?.let { draft ->
        var name by remember(draft) { mutableStateOf(draft.name) }
        var pattern by remember(draft) { mutableStateOf(draft.pattern) }
        var replacement by remember(draft) { mutableStateOf(draft.replacement) }
        var ruleScope by remember(draft) { mutableStateOf(draft.scope) }
        var enabled by remember(draft) { mutableStateOf(draft.enabled) }
        val valid = ReplaceRules.isValidPattern(pattern)
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(if (draft.id == 0L) "新增规则" else "编辑规则") },
            text = {
                Column {
                    OutlinedTextField(
                        value = name, onValueChange = { name = it },
                        label = { Text("名称") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = pattern, onValueChange = { pattern = it },
                        label = { Text("正则") }, singleLine = false, modifier = Modifier.fillMaxWidth(),
                        isError = pattern.isNotEmpty() && !valid,
                    )
                    if (pattern.isNotEmpty() && !valid) {
                        Text("正则编译失败，保存会被拦下", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = replacement, onValueChange = { replacement = it },
                        label = { Text("替换为（$1 引用分组，留空=删除整行）") }, singleLine = false, modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            ReplaceRules.SCOPE_ALL to "全部",
                            ReplaceRules.SCOPE_DISPLAY to "仅显示",
                            ReplaceRules.SCOPE_INDEX to "仅索引",
                        ).forEach { (s, label) ->
                            val on = ruleScope == s
                            Text(
                                label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (on) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(
                                        if (on) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.surfaceContainerHighest,
                                    )
                                    .clickable { ruleScope = s }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = enabled, onCheckedChange = { enabled = it })
                        Text("启用", style = MaterialTheme.typography.bodyMedium)
                    }
                    if (valid && pattern.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "预览（前 20 行样例）：",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            ReplaceRules.apply(
                                SAMPLE_TEXT.lineSequence().take(20).joinToString("\n"),
                                ruleScope,
                                listOf(ReplaceRule(name = name, pattern = pattern, replacement = replacement, scope = ruleScope)),
                            ).take(300),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val toSave = draft.copy(
                            name = name.ifBlank { "未命名" }, pattern = pattern,
                            replacement = replacement, scope = ruleScope, enabled = enabled,
                            sort = if (draft.id == 0L) (rules.maxOfOrNull { it.sort } ?: 0) + 10 else draft.sort,
                        )
                        scope.launch(Dispatchers.IO) {
                            val ok = try {
                                repo.saveReplaceRule(toSave)
                                true
                            } catch (_: Exception) {
                                false
                            }
                            withContext(Dispatchers.Main) {
                                if (ok) {
                                    editing = null
                                    reload()
                                    tip = ""
                                } else {
                                    tip = "保存失败：正则编译不过"
                                }
                            }
                        }
                    },
                    enabled = pattern.isNotEmpty() && valid,
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { editing = null }) { Text("取消") }
            },
        )
    }
}

private val SAMPLE_TEXT = """
    第一章 启程
    他沿着山路往上走，心里想着明天的事。
    欢迎访问 www.example.com 获取最新章节。
    “你好。”她说。
    本书首发于xx小说网，请支持正版。
    夜深了，风很静。


    第二章 夜话
""".trimIndent()

@Composable
private fun RuleRow(
    rule: ReplaceRule,
    onToggle: () -> Unit,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Switch(checked = rule.enabled, onCheckedChange = { onToggle() })
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).clickable(onClick = onEdit)) {
            Text(
                rule.name.ifEmpty { "(未命名)" },
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${rule.pattern} → ${rule.replacement.ifEmpty { "(删除)" }} · ${ReplaceRules.scopeLabel(rule.scope)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        androidx.compose.foundation.layout.Box {
            IconButton(onClick = { menuOpen = true }) {
                Icon(Icons.Rounded.MoreVert, contentDescription = "更多操作")
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(text = { Text("上移") }, onClick = { menuOpen = false; onUp() })
                DropdownMenuItem(text = { Text("下移") }, onClick = { menuOpen = false; onDown() })
                DropdownMenuItem(text = { Text("编辑") }, onClick = { menuOpen = false; onEdit() })
                DropdownMenuItem(
                    text = { Text("删除", color = MaterialTheme.colorScheme.error) },
                    onClick = { menuOpen = false; onDelete() },
                )
            }
        }
    }
}
