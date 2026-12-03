package com.github.maplesukid.lreader.hearbook

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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

private val DEFAULT_SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
private val PREFETCH_OPTIONS = listOf(3, 5, 8, 10)
private val POOL_OPTIONS = listOf(10, 20, 30, 0)

private fun speedLabel(v: Float): String = "${((v * 100).toInt() / 100.0)}x"

/**
 * 设置页：一级只有分组/入口，内容全部收进「听书」的展开区或二级页。
 */
@Composable
fun HearBookSettingsPane(
    hearMode: Boolean,
    bgPlay: Boolean,
    onHearMode: (Boolean) -> Unit,
    onBgPlay: (Boolean) -> Unit,
    onOpenSub: (Int) -> Unit,
) {
    val context = LocalContext.current
    val progress = remember { HearBookProgress(context) }
    val repo = remember { HearBookRepository(context) }
    val scope = rememberCoroutineScope()

    var hearExpanded by remember { mutableStateOf(false) }
    var themeDialog by remember { mutableStateOf(false) }
    var audioBytes by remember { mutableStateOf(0L) }
    var tip by remember { mutableStateOf("") }

    fun refreshSize() {
        scope.launch { audioBytes = withContext(Dispatchers.IO) { repo.totalAudioBytesCached() } }
    }

    LaunchedEffect(Unit) { refreshSize() }

    // 操作提示 4 秒后自动消失，不长期挂在页面底部
    LaunchedEffect(tip) {
        if (tip.isNotEmpty()) {
            delay(4000)
            tip = ""
        }
    }

    var autoNext by remember { mutableStateOf(progress.autoNext()) }
    // 倍速读会话单一来源：抽屉里改了这里要跟着变
    val speed by HearBookSession.speed.collectAsState()
    var prefetch by remember { mutableStateOf(progress.prefetchAhead()) }
    var pool by remember { mutableStateOf(progress.poolChapters()) }

    // 主题名/语言名都涉及文件读取，不能放在 remember 的初始值里（会阻塞首帧），
    // 由 LaunchedEffect 异步取。语言入口已删除（未做 i18n）。
    var themeName by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        themeName = runCatching { getAppTheme().name }.getOrDefault("")
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 32.dp)
    ) {
        Text(
            "设置",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 10.dp)
        )

        // ================= 阅读（展开区，默认收起）=================
        SectionRow(
            title = "阅读",
            expanded = hearExpanded,
            onClick = { hearExpanded = !hearExpanded },
        )
        AnimatedVisibility(visible = hearExpanded) {
            Column {
                SettingsSwitch(
                    title = "后台播放",
                    subtitle = "通知栏控制 + 锁屏继续播放",
                    checked = bgPlay,
                    onChange = onBgPlay,
                )
                SettingsSwitch(
                    title = "自动连播下一章",
                    subtitle = "本章播完自动接下一章",
                    checked = autoNext,
                    onChange = {
                        autoNext = it
                        progress.setAutoNext(it)
                    },
                )
                SettingsChoice(
                    title = "默认倍速",
                    options = DEFAULT_SPEEDS.map { speedLabel(it) },
                    selected = DEFAULT_SPEEDS.indexOfFirst { it == speed },
                    onSelect = { i ->
                        val v = DEFAULT_SPEEDS[i]
                        HearBookSession.setSpeed(v)
                    },
                )
                SettingsChoice(
                    title = "预取章节数",
                    subtitle = "当前章往后自动补几章音频",
                    options = PREFETCH_OPTIONS.map { "$it 章" },
                    selected = PREFETCH_OPTIONS.indexOfFirst { it == prefetch },
                    onSelect = { i ->
                        prefetch = PREFETCH_OPTIONS[i]
                        progress.setPrefetchAhead(prefetch)
                    },
                )
                SettingsChoice(
                    title = "音频池上限",
                    subtitle = "超过后按最久没听的章节淘汰",
                    options = POOL_OPTIONS.map { if (it == 0) "不限" else "$it 章" },
                    selected = POOL_OPTIONS.indexOfFirst { it == pool },
                    onSelect = { i ->
                        pool = POOL_OPTIONS[i]
                        progress.setPoolChapters(pool)
                    },
                )
                Spacer(Modifier.height(8.dp))

                // 阅读统计放进「阅读」展开区里，不再和平级菜单混在一起
                var showStats by remember { mutableStateOf(false) }
                NavRow("阅读统计", "今日看了多久、听了多久", chevron = false) { showStats = true }
                if (showStats) {
                    // daily_stats 走 Room（suspend），先在协程里读好再渲染，组合期不查库
                    var dayRead by remember { mutableStateOf(0) }
                    var dayListen by remember { mutableStateOf(0) }
                    var weekRead by remember { mutableStateOf(0) }
                    var weekListen by remember { mutableStateOf(0) }
                    LaunchedEffect(Unit) {
                        dayRead = progress.readSeconds(0)
                        dayListen = progress.listenSeconds(0)
                        weekRead = progress.weekReadSeconds()
                        weekListen = progress.weekListenSeconds()
                    }
                    fun fmtMin(sec: Int): String =
                        if (sec < 60) "${sec} 秒" else "${sec / 60} 分钟"
                    AlertDialog(
                        onDismissRequest = { showStats = false },
                        title = { Text("阅读统计") },
                        text = {
                            Column {
                                Text("今天", style = MaterialTheme.typography.labelMedium)
                                Text("阅读 ${fmtMin(dayRead)} · 收听 ${fmtMin(dayListen)}")
                                Spacer(Modifier.height(10.dp))
                                Text("最近 7 天", style = MaterialTheme.typography.labelMedium)
                                Text("阅读 ${fmtMin(weekRead)} · 收听 ${fmtMin(weekListen)}")
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { showStats = false }) { Text("关闭") }
                        }
                    )
                }
            }
        }

        // ================= 有二级页面（带 ›）=================
        NavRow("章节音频", "占用、删除、导出分享") { onOpenSub(SettingsSubPage.AUDIO) }
        NavRow("生成队列", "排队中 / 生成中的章节") { onOpenSub(SettingsSubPage.QUEUE) }
        NavRow("日志", "合成、引擎、播放的错误") { onOpenSub(SettingsSubPage.LOGS) }
        NavRow("应用设置", "关于、帮助") { onOpenSub(SettingsSubPage.APP) }
        NavRow("电池优化白名单", "后台听书保活") { context.requestBatteryWhitelist() }
        NavRow("主题", themeName) { themeDialog = true }

        // ================= 无二级页面（纯操作，放最底）=================
        var confirmClearCache by remember { mutableStateOf(false) }
        NavRow(
            "清理缓存",
            if (audioBytes > 0) "音频缓存 ${fmtBytes(audioBytes)}"
            else "暂无音频缓存",
            chevron = false
        ) {
            if (audioBytes > 0) confirmClearCache = true else tip = "没有缓存需要清理"
        }
        if (confirmClearCache) {
            HearConfirmDialog(
                title = "清空音频缓存？",
                message = "将删除全部已生成音频（${fmtBytes(audioBytes)}）。书、目录、阅读进度都会保留，下次听会重新生成。",
                confirmText = "清空",
                onConfirm = {
                    confirmClearCache = false
                    scope.launch {
                        HearBookSession.quiesceAudioTasks()
                        withContext(Dispatchers.IO) { repo.clearAllAudio() }
                        HearBookSession.clearAudioState()
                        refreshSize()
                        tip = "已清空缓存"
                    }
                },
                onDismiss = { confirmClearCache = false }
            )
        }

        NavRow("版本", "L-Reader v${BuildConfig.VERSION_NAME}", chevron = false) {}

        if (tip.isNotEmpty()) {
            Text(
                tip,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
            )
        }
    }

    if (themeDialog) {
        ThemeSelectionDialog(
            onDismissRequest = { themeDialog = false },
            currentTheme = getAppTheme(),
            onChangeTheme = {
                setAppTheme(it)
                themeName = it.name
            }
        )
    }
}

private fun fmtBytes(b: Long): String =
    if (b <= 0) "0 MB" else String.format(java.util.Locale.ROOT, "%.1f MB", b / 1024f / 1024f)

// =====================================================================
// 小部件
// =====================================================================

@Composable
private fun SectionRow(title: String, expanded: Boolean, onClick: () -> Unit) {
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Icon(
                if (expanded) Icons.Filled.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                null,
                Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        HorizontalDivider(
            Modifier.padding(horizontal = 20.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        )
    }
}

@Composable
private fun SettingsSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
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
private fun SettingsChoice(
    title: String,
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    subtitle: String = "",
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (subtitle.isNotEmpty()) {
            Spacer(Modifier.height(2.dp))
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEachIndexed { i, label ->
                val on = i == selected
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (on) MaterialTheme.colorScheme.onPrimary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .background(
                            if (on) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surfaceContainerHighest,
                            RoundedCornerShape(8.dp)
                        )
                        .clickable { onSelect(i) }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun NavRow(
    title: String,
    subtitle: String,
    /** 有二级页面的才显示右侧箭头，纯操作项（清缓存/版本号）不显示 */
    chevron: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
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
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                null,
                Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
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
