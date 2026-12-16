package com.github.maplesukid.lreader.hearbook.ui

import com.github.maplesukid.lreader.core.data.AppSettings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Downloading
import androidx.compose.material.icons.rounded.FindReplace
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.github.maplesukid.tts.local.TtsModelStorage
import com.github.maplesukid.tts.local.TtsModels
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.maplesukid.lreader.utils.requestBatteryWhitelist
import com.github.maplesukid.lreader.BuildConfig
import com.github.maplesukid.lreader.compose.SettingsSubPage
import com.github.maplesukid.lreader.compose.settings.ThemeSelectionDialog
import com.github.maplesukid.lreader.compose.theme.getAppTheme
import com.github.maplesukid.lreader.compose.theme.setAppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.github.maplesukid.lreader.hearbook.reader.HearBookFonts
import com.github.maplesukid.lreader.core.data.HearBookProgress
import com.github.maplesukid.lreader.core.data.HearBookRepository
import com.github.maplesukid.lreader.hearbook.session.HearBookViewModel
import com.github.maplesukid.lreader.update.AppUpdateManager


internal fun fmtBytes(b: Long): String =
    if (b <= 0) "0 MB" else String.format(java.util.Locale.ROOT, "%.1f MB", b / 1024f / 1024f)

// =====================================================================
// 分层设置部件（一级分组卡片 vs 二级页面入口）
// =====================================================================

@Composable
internal fun SettingsSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 14.dp, bottom = 6.dp),
    )
}

@Composable
internal fun SettingsGroupCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(16.dp)),
    ) {
        Column(content = content)
    }
}

@Composable
internal fun GroupDivider() {
    HorizontalDivider(
        Modifier.padding(start = 50.dp, end = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
    )
}

@Composable
internal fun SectionRow(
    title: String,
    subtitle: String = "",
    icon: ImageVector? = null,
    expanded: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(
                icon,
                null,
                Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            if (expanded) Icons.Filled.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
            null,
            Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun SettingsSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    icon: ImageVector? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(
                icon,
                null,
                Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
internal fun SettingsChoice(
    title: String,
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    subtitle: String = "",
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        if (subtitle.isNotEmpty()) {
            Spacer(Modifier.height(2.dp))
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEachIndexed { i, label ->
                FilterChip(
                    selected = i == selected,
                    onClick = { onSelect(i) },
                    label = { Text(label) },
                )
            }
        }
    }
}

@Composable
internal fun NavRow(
    title: String,
    subtitle: String,
    icon: ImageVector? = null,
    /** 有二级页面的才显示右侧箭头，纯弹窗/操作项不显示 */
    chevron: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(
                icon,
                null,
                Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (chevron) {
            Box(
                Modifier
                    .padding(start = 8.dp)
                    .size(24.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    null,
                    Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** 朗读语音选择：展示系统兜底 / 女青全文 / 男青全文 / 多角色自动配音，未下载项可直跳去下载 */
@Composable
internal fun EnginePickDialog(
    current: String,
    currentDialogMale: Int = com.github.maplesukid.lreader.hearbook.audio.HearBookTts.DIALOG_VOICE_OFF,
    currentDialogFemale: Int = com.github.maplesukid.lreader.hearbook.audio.HearBookTts.DIALOG_VOICE_OFF,
    onApply: (modelId: String, dialogMale: Int, dialogFemale: Int) -> Unit,
    onManagePacks: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    var pickedNarr by remember(current) { mutableStateOf(TtsModels.normalizeId(current)) }
    var pickedMale by remember(currentDialogMale) { mutableStateOf(currentDialogMale) }
    var pickedFemale by remember(currentDialogFemale) { mutableStateOf(currentDialogFemale) }
    val dlgOptions = listOf(
        com.github.maplesukid.lreader.hearbook.audio.HearBookTts.DIALOG_VOICE_OFF to "同旁白（不区分）",
        com.github.maplesukid.lreader.hearbook.audio.HearBookTts.DIALOG_VOICE_MALE_EMOTION to "凡尘男声（情绪角色）",
        com.github.maplesukid.lreader.hearbook.audio.HearBookTts.DIALOG_VOICE_MALE to "超文男声（沉稳清朗）",
        com.github.maplesukid.lreader.hearbook.audio.HearBookTts.DIALOG_VOICE_FEMALE to "标贝女声（清亮自然）",
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("配置多角色朗读音色") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "旁白音色",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(4.dp))
                TtsModels.all.forEach { m ->
                    val on = m.id == pickedNarr
                    val ready = m.id == TtsModels.SYSTEM || TtsModelStorage.isModelReady(ctx, m.id)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (ready) pickedNarr = m.id else onManagePacks()
                            }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = on,
                            enabled = ready,
                            onClick = { if (ready) pickedNarr = m.id else onManagePacks() },
                        )
                        Spacer(Modifier.width(6.dp))
                        Column(Modifier.weight(1f)) {
                            Text(m.name, style = MaterialTheme.typography.bodyMedium)
                            val desc = if (ready) m.summary else "未下载（约 ${m.sizeMb} MB）· 点我去下载"
                            Text(
                                desc,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (ready) MaterialTheme.colorScheme.onSurfaceVariant
                                else MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text(
                    "男声对白（引号内男角色 / 默认对白）",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(4.dp))
                dlgOptions.forEach { (id, label) ->
                    val mId = com.github.maplesukid.lreader.hearbook.audio.HearBookTts.dialogModelFor(id)
                    val ready = mId == null || TtsModelStorage.isModelReady(ctx, mId)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { if (ready) pickedMale = id else onManagePacks() }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = pickedMale == id,
                            enabled = ready,
                            onClick = { if (ready) pickedMale = id else onManagePacks() },
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (ready) label else "$label（未下载）",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (ready) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text(
                    "女声对白（引号内女角色）",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(4.dp))
                dlgOptions.forEach { (id, label) ->
                    val mId = com.github.maplesukid.lreader.hearbook.audio.HearBookTts.dialogModelFor(id)
                    val ready = mId == null || TtsModelStorage.isModelReady(ctx, mId)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { if (ready) pickedFemale = id else onManagePacks() }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = pickedFemale == id,
                            enabled = ready,
                            onClick = { if (ready) pickedFemale = id else onManagePacks() },
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (ready) label else "$label（未下载）",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (ready) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = onManagePacks) { Text("语音包") }
                TextButton(onClick = {
                    onApply(pickedNarr, pickedMale, pickedFemale)
                }) { Text("确定") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

/** 导入字体：SAF 选文件 → filesDir/fonts/；删除正在用的会自动回退内置 */
@Composable
internal fun FontImportDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = remember(context) { AppSettings.get(context) }
    var files by remember { mutableStateOf(emptyList<HearBookFonts.SysFont>()) }
    var tip by remember { mutableStateOf("") }
    fun reload() {
        files = HearBookFonts.importedFonts(context)
    }
    LaunchedEffect(Unit) { reload() }
    val pickFont = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val name = runCatching {
                context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (c.moveToFirst() && i >= 0) c.getString(i) else null
                }
            }.getOrNull()
            val f = HearBookFonts.importFont(context, uri, name)
            withContext(Dispatchers.Main) {
                if (f == null) {
                    tip = "只支持 ttf/otf/ttc 文件"
                } else {
                    settings.setFontPath(f.absolutePath)
                    tip = "已导入并启用「${f.nameWithoutExtension}」"
                    reload()
                }
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导入字体") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                if (files.isEmpty()) {
                    Text(
                        "还没有导入的字体。ttf/otf 均可，导入后自动启用。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    files.forEach { f ->
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                f.label,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            TextButton(onClick = {
                                settings.setFontPath(f.path)
                                tip = "已切换为「${f.label}」"
                            }) { Text("使用") }
                            TextButton(onClick = {
                                scope.launch(Dispatchers.IO) {
                                    val wasUsing = settings.fontPath.value == f.path
                                    HearBookFonts.deleteImported(f.path)
                                    if (wasUsing) settings.setFontPath("")
                                    withContext(Dispatchers.Main) {
                                        tip = if (wasUsing) "已删除并恢复内置字体" else "已删除"
                                        reload()
                                    }
                                }
                            }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    }
                }
                if (tip.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(tip, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { pickFont.launch("*/*") }) { Text("从文件导入") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}

/** 危险操作二次确认 */
@Composable
fun HearConfirmDialog(
    title: String,
    message: String,
    confirmText: String = "确定",
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = { onDismiss(); onConfirm() }) {
                Text(confirmText, color = androidx.compose.material3.MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
