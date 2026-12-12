@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.github.maplesukid.lreader.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.maplesukid.lreader.core.model.settings.ReplaceRule



import kotlin.ranges.ClosedFloatingPointRange

@Composable
fun SettingsScreen(
    state: SettingsUiState,
    onBack: () -> Unit,
    onFontSize: (Int) -> Unit,
    onLineHeight: (Int) -> Unit,
    onParagraphGap: (Int) -> Unit,
    onThemeIndex: (Int) -> Unit,
    onThemeAuto: (Boolean) -> Unit,
    onReadMode: (Int) -> Unit,
    onAutoPage: (Boolean) -> Unit,
    onSpeed: (Float) -> Unit,
    onSkipBrackets: (Boolean) -> Unit,
    onAutoNext: (Boolean) -> Unit,
    onPrefetchAhead: (Int) -> Unit,
    onPoolChapters: (Int) -> Unit,
    onCheckUpdate: () -> Unit = {},
    onAddRule: (String, String, String) -> Unit = { _, _, _ -> },
    onDeleteRule: (Long) -> Unit = {},
) {
    var addingRule by remember { mutableStateOf(false) }
    if (addingRule) {
        ReplaceRuleDialog(
            onDismiss = { addingRule = false },
            onSave = { name, pattern, replacement ->
                onAddRule(name, pattern, replacement)
            },
        )
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("设置") },
                navigationIcon = { TextButton(onClick = onBack) { Text("返回") } },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item {
                SectionTitle("阅读")
                IntSlider(
                    label = "字号",
                    value = state.fontSize,
                    range = 12f..32f,
                    onChange = onFontSize,
                )
                IntSlider(
                    label = "行高",
                    value = state.lineHeight,
                    range = 20f..50f,
                    onChange = onLineHeight,
                )
                IntSlider(
                    label = "段间距",
                    value = state.paragraphGap,
                    range = 0f..40f,
                    onChange = onParagraphGap,
                )
            }

            item {
                SectionTitle("听书")
                FloatSlider(
                    label = "倍速",
                    value = state.speed,
                    range = 0.5f..2.0f,
                    onChange = onSpeed,
                )
                SwitchRow("跳过括号内容", state.skipBrackets, onSkipBrackets)
                SwitchRow("自动下一章", state.autoNext, onAutoNext)
                IntSlider(
                    label = "预取章数",
                    value = state.prefetchAhead,
                    range = 0f..20f,
                    onChange = onPrefetchAhead,
                )
                IntSlider(
                    label = "音频池章数",
                    value = state.poolChapters,
                    range = 0f..50f,
                    onChange = onPoolChapters,
                )
            }

            item {
                SectionTitle("语音")
                Text(
                    text = if (state.ttsModelId.isBlank()) "系统语音" else state.ttsModelId,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = "语音包管理与音色选择在听书页进入",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                SectionTitle("替换规则")
                state.replaceRules.forEach { rule ->
                    RuleRow(rule = rule, onDelete = { onDeleteRule(rule.id) })
                }
                TextButton(onClick = { addingRule = true }) { Text("新增规则") }
            }

            item {
                SectionTitle("更新")
                TextButton(onClick = onCheckUpdate) { Text("检查更新") }
            }
        }
    }
}

@Composable
private fun RuleRow(rule: ReplaceRule, onDelete: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text("${rule.name}: ${rule.pattern} → ${rule.replacement}")
        TextButton(onClick = onDelete) { Text("删除") }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 4.dp))
}

@Composable
private fun IntSlider(label: String, value: Int, range: ClosedFloatingPointRange<Float>, onChange: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label)
            Text(value.toString())
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.toInt()) },
            valueRange = range,
        )
    }
}

@Composable
private fun FloatSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label)
            Text("%.1f".format(value))
        }
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
