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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.maplesukid.lreader.core.model.settings.ReplaceRule
import com.github.maplesukid.lreader.core.tts.api.PackProgress
import com.github.maplesukid.lreader.core.ui.theme.ThemeKey
import kotlinx.coroutines.launch
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.FilterChip
import androidx.compose.ui.platform.LocalContext
import com.github.maplesukid.lreader.core.model.settings.PageMode
import com.github.maplesukid.lreader.core.ui.text.ReaderFonts
import java.io.File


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
    onPageMode: (Int) -> Unit = {},
    onFontFamily: (Int, String) -> Unit = { _, _ -> },
    onBackgroundTexture: (Int) -> Unit = {},
    onTextureOpacity: (Int) -> Unit = {},
    onBackgroundImage: (String) -> Unit = {},
    onBackgroundOpacity: (Int) -> Unit = {},
    onBrightness: (Int) -> Unit = {},
    onOrientation: (Int) -> Unit = {},
    onFullscreen: (Boolean) -> Unit = {},
    onVolumeKeys: (Boolean) -> Unit = {},
    onCheckUpdate: () -> Unit = {},
    onAddRule: (String, String, String) -> Unit = { _, _, _ -> },
    onDeleteRule: (Long) -> Unit = {},
    showBackButton: Boolean = false,
    voicePacks: List<VoicePackInfo> = emptyList(),
    packProgress: Map<String, PackProgress> = emptyMap(),
    audioBytes: Long = 0L,
    modelBytes: Long = 0L,
    onRefreshCacheInfo: () -> Unit = {},
    onSelectModel: (String) -> Unit = {},
    onDownloadModel: (String) -> Unit = {},
    onCancelDownload: (String) -> Unit = {},
    onDeleteVoiceAndAudio: (String) -> Unit = {},
    onClearAudioOnly: () -> Unit = {},
    onClearAllCache: () -> Unit = {},
    loadCachedAudio: suspend () -> List<CachedAudioEntry> = { emptyList() },
    onDeleteChapterAudio: suspend (String, Int) -> Unit = { _, _ -> },
    loadLogs: suspend () -> List<String> = { emptyList() },
    onClearLogs: suspend () -> Unit = {},
) {
    var addingRule by remember { mutableStateOf(false) }
    var showThemePicker by remember { mutableStateOf(false) }
    var showFontPicker by remember { mutableStateOf(false) }
    var showVoicePacks by remember { mutableStateOf(false) }
    var showClearCache by remember { mutableStateOf(false) }
    var showChapterAudio by remember { mutableStateOf(false) }
    var showLogs by remember { mutableStateOf(false) }
    var cachedAudios by remember { mutableStateOf<List<CachedAudioEntry>>(emptyList()) }
    var logLines by remember { mutableStateOf<List<String>>(emptyList()) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    LaunchedEffect(Unit) { onRefreshCacheInfo() }
    LaunchedEffect(showChapterAudio) {
        if (showChapterAudio) cachedAudios = loadCachedAudio()
    }
    LaunchedEffect(showLogs) {
        if (showLogs) logLines = loadLogs()
    }
    val fontImport = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { ReaderFonts.importFont(context, uri, null) }.getOrNull()?.let { file ->
                onFontFamily(3, file.absolutePath)
            }
        }
    }
    val imageImport = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val path = runCatching {
                val dir = java.io.File(context.filesDir, "background").apply { mkdirs() }
                val out = java.io.File(dir, "custom_bg.jpg")
                context.contentResolver.openInputStream(uri)?.use { ins ->
                    out.outputStream().use { ins.copyTo(it) }
                }
                out.takeIf { it.length() > 0 }?.absolutePath
            }.getOrNull()
            if (path != null) onBackgroundImage(path)
        }
    }
    if (showFontPicker) {
        FontPickerDialog(
            currentFamily = state.fontFamily,
            currentPath = state.fontPath,
            onSelect = { index, path ->
                onFontFamily(index, path)
                showFontPicker = false
            },
            onImport = {
                showFontPicker = false
                fontImport.launch(arrayOf("*/*"))
            },
            onDismiss = { showFontPicker = false },
        )
    }
    if (addingRule) {
        ReplaceRuleDialog(
            onDismiss = { addingRule = false },
            onSave = { name, pattern, replacement ->
                onAddRule(name, pattern, replacement)
            },
        )
    }
    if (showThemePicker) {
        ThemePickerDialog(
            current = state.themeIndex,
            onSelect = {
                onThemeIndex(it)
                showThemePicker = false
            },
            onDismiss = { showThemePicker = false },
        )
    }
    if (showVoicePacks) {
        VoicePacksDialog(
            currentModelId = state.ttsModelId,
            packs = voicePacks,
            progressMap = packProgress,
            onSelectModel = onSelectModel,
            onDownloadModel = onDownloadModel,
            onCancelDownload = onCancelDownload,
            onDeleteVoiceAndAudio = onDeleteVoiceAndAudio,
            onDismiss = { showVoicePacks = false },
        )
    }
    if (showClearCache) {
        ClearCacheDialog(
            audioBytes = audioBytes,
            modelBytes = modelBytes,
            onClearAudioOnly = {
                showClearCache = false
                onClearAudioOnly()
            },
            onClearAll = {
                showClearCache = false
                onClearAllCache()
            },
            onDismiss = { showClearCache = false },
        )
    }
    if (showChapterAudio) {
        ChapterAudioDialog(
            items = cachedAudios,
            onRefresh = { scope.launch { cachedAudios = loadCachedAudio() } },
            onDeleteChapter = { bid, ch ->
                scope.launch {
                    onDeleteChapterAudio(bid, ch)
                    cachedAudios = loadCachedAudio()
                    onRefreshCacheInfo()
                }
            },
            onClearAllAudio = {
                onClearAudioOnly()
                scope.launch {
                    cachedAudios = loadCachedAudio()
                    onRefreshCacheInfo()
                }
            },
            onDismiss = { showChapterAudio = false },
        )
    }
    if (showLogs) {
        LogsDialog(
            lines = logLines,
            onRefresh = { scope.launch { logLines = loadLogs() } },
            onClear = {
                scope.launch {
                    onClearLogs()
                    logLines = loadLogs()
                }
            },
            onDismiss = { showLogs = false },
        )
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("设置") },
                navigationIcon = {
                    if (showBackButton) {
                        TextButton(onClick = onBack) { Text("返回") }
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 92.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item {
                SectionTitle("主题")
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(themeLabel(ThemeKey.fromIndex(state.themeIndex)))
                    TextButton(onClick = { showThemePicker = true }) { Text("更换") }
                }
                SwitchRow("跟随系统深色", state.themeAuto, onThemeAuto)
            }

            item {
                SectionTitle("翻页与字体")
                Text("翻页方式", style = MaterialTheme.typography.bodyMedium)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PAGE_MODE_LABELS.forEach { (value, label) ->
                        FilterChip(
                            selected = state.pageMode == value,
                            onClick = { onPageMode(value) },
                            label = { Text(label) },
                        )
                    }
                }
                SwitchRow("上下分页（关闭为滚动）", state.readMode == 1) { paged ->
                    onReadMode(if (paged) 1 else 0)
                }
                SwitchRow("自动翻页", state.autoPage, onAutoPage)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("正文字体：${fontLabel(state.fontFamily, state.fontPath)}")
                    TextButton(onClick = { showFontPicker = true }) { Text("更换") }
                }
            }

            item {
                SectionTitle("背景")
                Text("纸质纹理", style = MaterialTheme.typography.bodyMedium)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    READ_BG_TEXTURES.forEachIndexed { index, label ->
                        FilterChip(
                            selected = state.backgroundTexture == index,
                            onClick = { onBackgroundTexture(index) },
                            label = { Text(label) },
                        )
                    }
                }
                if (state.backgroundTexture > 0) {
                    IntSlider(
                        label = "纹理透明度",
                        value = state.textureOpacity,
                        range = 5f..100f,
                        onChange = onTextureOpacity,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(if (state.backgroundImage.isBlank()) "自定义背景图：未设置" else "自定义背景图：已设置")
                    Row {
                        TextButton(onClick = { imageImport.launch(arrayOf("image/*")) }) { Text("选择") }
                        if (state.backgroundImage.isNotBlank()) {
                            TextButton(onClick = { onBackgroundImage("") }) { Text("清除") }
                        }
                    }
                }
                if (state.backgroundImage.isNotBlank()) {
                    IntSlider(
                        label = "背景图透明度",
                        value = state.backgroundOpacity,
                        range = 5f..95f,
                        onChange = onBackgroundOpacity,
                    )
                }
            }

            item {
                SectionTitle("阅读环境")
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("亮度：${if (state.brightness < 0) "跟随系统" else "${state.brightness}%"}")
                    TextButton(onClick = { onBrightness(-1) }) { Text("跟随系统") }
                }
                IntSlider(
                    label = "亮度",
                    value = if (state.brightness < 0) 50 else state.brightness,
                    range = 5f..100f,
                    onChange = onBrightness,
                )
                Text("屏幕方向", style = MaterialTheme.typography.bodyMedium)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(0 to "跟随系统", 1 to "竖屏", 2 to "横屏").forEach { (value, label) ->
                        FilterChip(
                            selected = state.orientation == value,
                            onClick = { onOrientation(value) },
                            label = { Text(label) },
                        )
                    }
                }
                SwitchRow("全屏阅读", state.fullscreen, onFullscreen)
                SwitchRow("音量键翻页", state.volumeKeys, onVolumeKeys)
            }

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
                SectionTitle("音色与缓存管理")
                TextButton(
                    onClick = {
                        onRefreshCacheInfo()
                        showVoicePacks = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "离线语音包管理" + if (modelBytes > 0L) "（已占 ${fmtBytesMb(modelBytes)}）" else "",
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                TextButton(
                    onClick = { showChapterAudio = true },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "章节音频管理" + if (audioBytes > 0L) "（已占 ${fmtBytesMb(audioBytes)}）" else "",
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                TextButton(
                    onClick = {
                        onRefreshCacheInfo()
                        showClearCache = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    val total = audioBytes + modelBytes
                    Text(
                        if (total > 0L) "清理缓存（音频 ${fmtBytesMb(audioBytes)} · 语音包 ${fmtBytesMb(modelBytes)}）"
                        else "清理缓存（暂无缓存）",
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                TextButton(
                    onClick = { showLogs = true },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("运行日志", modifier = Modifier.fillMaxWidth())
                }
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

private fun themeLabel(key: ThemeKey): String = when (key) {
    ThemeKey.DEFAULT -> "默认"
    ThemeKey.DYNAMIC_COLOR -> "动态取色"
    ThemeKey.GREEN -> "绿"
    ThemeKey.RED -> "红"
    ThemeKey.PINK -> "粉"
    ThemeKey.BLUE -> "蓝"
    ThemeKey.CYAN -> "青"
    ThemeKey.ORANGE -> "橙"
    ThemeKey.PURPLE -> "紫"
    ThemeKey.BROWN -> "棕"
    ThemeKey.GRAY -> "灰"
}

@Composable
private fun ThemePickerDialog(
    current: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择主题") },
        text = {
            LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                items(ThemeKey.ordered()) { key ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(key.index) }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(themeLabel(key))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .background(key.swatch.takeIf { it != Color.Unspecified } ?: Color.Gray, CircleShape),
                            )
                            if (key.index == current) {
                                Text("  当前", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}
private val PAGE_MODE_LABELS = listOf(
    PageMode.COVER.value to "覆盖",
    PageMode.SLIDE.value to "平移",
    PageMode.NONE.value to "无动画",
    PageMode.VERTICAL.value to "上下",
    PageMode.CURL.value to "仿真",
)

private val READ_BG_TEXTURES = listOf("纯净", "柔光书页", "宣纸微噪")

private fun fontLabel(family: Int, path: String): String = when {
    path.isNotBlank() -> File(path).nameWithoutExtension.ifBlank { "已导入字体" }
    family == 1 -> "衬线"
    family == 2 -> "等宽"
    else -> "默认"
}

@Composable
private fun FontPickerDialog(
    currentFamily: Int,
    currentPath: String,
    onSelect: (Int, String) -> Unit,
    onImport: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val systemFonts = remember { ReaderFonts.systemFonts() }
    val importedFonts = remember { ReaderFonts.importedFonts(context) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("正文字体") },
        text = {
            LazyColumn(modifier = Modifier.heightIn(max = 380.dp)) {
                item {
                    FontRow("默认", currentFamily == 0 && currentPath.isBlank()) { onSelect(0, "") }
                }
                item {
                    FontRow("衬线", currentFamily == 1 && currentPath.isBlank()) { onSelect(1, "") }
                }
                item {
                    FontRow("等宽", currentFamily == 2 && currentPath.isBlank()) { onSelect(2, "") }
                }
                if (importedFonts.isNotEmpty()) {
                    item { SectionTitle("已导入") }
                    items(importedFonts) { font ->
                        FontRow(font.label, currentPath == font.path) { onSelect(3, font.path) }
                    }
                }
                if (systemFonts.isNotEmpty()) {
                    item { SectionTitle("系统字体") }
                    items(systemFonts.take(30)) { font ->
                        FontRow(font.label, currentPath == font.path) { onSelect(3, font.path) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onImport) { Text("导入字体") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
private fun FontRow(label: String, selected: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Text(if (selected) "✓ $label" else label, modifier = Modifier.fillMaxWidth())
    }
}
