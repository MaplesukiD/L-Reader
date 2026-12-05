package com.github.maplesukid.lreader.hearbook

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material3.RadioButton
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
import com.github.maplesukid.tts.local.TtsModels
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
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
    val vm: HearBookViewModel = viewModel()
    val settings = remember { AppSettings.get(context) }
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

    val autoNext by settings.autoNext.collectAsState()
    // 倍速读会话单一来源：抽屉里改了这里要跟着变
    val speed by vm.speed.collectAsState()
    val prefetch by settings.prefetchAhead.collectAsState()
    val pool by settings.poolChapters.collectAsState()

    // 主题名/语言名都涉及文件读取，不能放在 remember 的初始值里（会阻塞首帧），
    // 由 LaunchedEffect 异步取。语言入口已删除（未做 i18n）。
    var themeName by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        themeName = runCatching { getAppTheme().name }.getOrDefault("")
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 32.dp)
    ) {
        Text(
            "我的",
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
                    onChange = { settings.setAutoNext(it) },
                )
                SettingsChoice(
                    title = "默认倍速",
                    options = DEFAULT_SPEEDS.map { speedLabel(it) },
                    selected = DEFAULT_SPEEDS.indexOfFirst { it == speed },
                    onSelect = { i ->
                        val v = DEFAULT_SPEEDS[i]
                        vm.setSpeed(v)
                    },
                )
                SettingsChoice(
                    title = "预取章节数",
                    subtitle = "当前章往后自动补几章音频",
                    options = PREFETCH_OPTIONS.map { "$it 章" },
                    selected = PREFETCH_OPTIONS.indexOfFirst { it == prefetch },
                    onSelect = { i -> settings.setPrefetchAhead(PREFETCH_OPTIONS[i]) },
                )
                SettingsChoice(
                    title = "音频池上限",
                    subtitle = "超过后按最久没听的章节淘汰",
                    options = POOL_OPTIONS.map { if (it == 0) "不限" else "$it 章" },
                    selected = POOL_OPTIONS.indexOfFirst { it == pool },
                    onSelect = { i -> settings.setPoolChapters(POOL_OPTIONS[i]) },
                )
                var showEngine by remember { mutableStateOf(false) }
                val engineLabel = vm.voice.collectAsState().value.label.substringBefore(" ·")
                NavRow("朗读引擎", "$engineLabel（点我切换，模型缺失时用系统语音）", chevron = true) {
                    showEngine = true
                }
                if (showEngine) {
                    EnginePickDialog(
                        current = vm.voiceState().first,
                        onPick = { id ->
                            scope.launch {
                                val firstVoice = if (id == com.github.maplesukid.tts.local.TtsModels.SYSTEM) 0
                                else com.github.maplesukid.tts.local.TtsModels.byId(id).voices.firstOrNull()?.id ?: 0
                                vm.setVoice(id, firstVoice, -1)
                                showEngine = false
                            }
                        },
                        onDismiss = { showEngine = false },
                    )
                }
                var showFonts by remember { mutableStateOf(false) }
                NavRow("导入字体", "ttf/otf，随书一起用") { showFonts = true }
                if (showFonts) {
                    FontImportDialog(onDismiss = { showFonts = false })
                }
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
                    var bookRead by remember { mutableStateOf(0) }
                    var bookListen by remember { mutableStateOf(0) }
                    var bookWeekRead by remember { mutableStateOf(0) }
                    var bookWeekListen by remember { mutableStateOf(0) }
                    var bookStreak by remember { mutableStateOf(0) }
                    val statBook = vm.book.collectAsState().value
                    LaunchedEffect(Unit, statBook?.id) {
                        dayRead = progress.readSeconds(0)
                        dayListen = progress.listenSeconds(0)
                        weekRead = progress.weekReadSeconds()
                        weekListen = progress.weekListenSeconds()
                        statBook?.let { b ->
                            bookRead = progress.totalReadSeconds(b.id)
                            bookListen = progress.totalListenSeconds(b.id)
                            bookWeekRead = progress.weekReadSeconds(b.id)
                            bookWeekListen = progress.weekListenSeconds(b.id)
                            bookStreak = progress.readStreakDays(b.id)
                        }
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
                                statBook?.let { b ->
                                    Spacer(Modifier.height(10.dp))
                                    Text(
                                        "本书《${b.name.take(12)}》",
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                    Text("累计阅读 ${fmtMin(bookRead)} · 累计收听 ${fmtMin(bookListen)}")
                                    Text("近 7 天阅读 ${fmtMin(bookWeekRead)} · 收听 ${fmtMin(bookWeekListen)}")
                                    Text("连续阅读 $bookStreak 天")
                                }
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
        var showGenerateAll by remember { mutableStateOf(false) }
        NavRow("整本生成", "退出 App 也继续，后台逐章合成") { showGenerateAll = true }
        if (showGenerateAll) {
            GenerateAllDialog(onDismiss = { showGenerateAll = false })
        }
        NavRow("替换规则", "广告/乱码清理，正文·朗读·搜索同源") { onOpenSub(SettingsSubPage.RULES) }
        var showTocGroups by remember { mutableStateOf(false) }
        val tocGroups = remember(repo) { repo.tocGroups() }
        val curTocId by settings.tocGroup.collectAsState()
        val curTocName = tocGroups.firstOrNull { it.id == curTocId }?.name ?: "网络小说"
        NavRow("默认分章规则", "$curTocName（导入预览里还能临时换）") { showTocGroups = true }
        if (showTocGroups) {
            AlertDialog(
                onDismissRequest = { showTocGroups = false },
                title = { Text("默认分章规则") },
                text = {
                    Column {
                        tocGroups.forEach { g ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { settings.setTocGroup(g.id); showTocGroups = false }
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(
                                    selected = g.id == curTocId,
                                    onClick = { settings.setTocGroup(g.id); showTocGroups = false },
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(g.name, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = { showTocGroups = false }) { Text("取消") }
                },
            )
        }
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
                        vm.quiesceAudioTasks()
                        withContext(Dispatchers.IO) { repo.clearAllAudio() }
                        vm.clearAudioState()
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

/** 朗读引擎选择：Melo/Kokoro/系统语音；模型文件缺失时提示用系统引擎 */
@Composable
private fun EnginePickDialog(
    current: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("朗读引擎") },
        text = {
            Column {
                TtsModels.all.forEach { m ->
                    val on = m.id == current
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onPick(m.id) }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = on, onClick = { onPick(m.id) })
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(m.name, style = MaterialTheme.typography.bodyLarge)
                            val desc = when (m.id) {
                                TtsModels.SYSTEM -> "不占体积不断网，用设备自带语音"
                                TtsModels.KOKORO -> "8 个中文音色，多角色朗读"
                                else -> "单音色，体积小、加载快"
                            }
                            Text(
                                desc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "模型文件缺失（首次没拉全资源）时，先用系统引擎顶上。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

/** 导入字体：SAF 选文件 → filesDir/fonts/；删除正在用的会自动回退内置 */
@Composable
private fun FontImportDialog(onDismiss: () -> Unit) {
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

/** 整本预生成：退出 App 也继续；可取消；中断后重新进入从断点继续 */
@Composable
private fun GenerateAllDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vm: HearBookViewModel = viewModel()
    val book by vm.book.collectAsState()
    var status by remember { mutableStateOf("—") }
    var prog by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var running by remember { mutableStateOf(false) }

    fun refresh() {
        val id = book?.id ?: return
        scope.launch(Dispatchers.IO) {
            val infos = runCatching {
                androidx.work.WorkManager.getInstance(context)
                    .getWorkInfosForUniqueWork(GenerateAllWorker.workName(id)).get()
            }.getOrDefault(emptyList())
            val info = infos.firstOrNull()
            withContext(Dispatchers.Main) {
                running = info != null && !info.state.isFinished
                status = when (info?.state) {
                    androidx.work.WorkInfo.State.ENQUEUED -> "排队中"
                    androidx.work.WorkInfo.State.RUNNING -> "生成中"
                    androidx.work.WorkInfo.State.SUCCEEDED -> "已完成"
                    androidx.work.WorkInfo.State.FAILED -> "失败，可重试"
                    androidx.work.WorkInfo.State.CANCELLED -> "已取消"
                    androidx.work.WorkInfo.State.BLOCKED -> "等待中"
                    null -> "未开始"
                }
                val d = info?.progress?.getInt(GenerateAllWorker.PROGRESS_DONE, -1) ?: -1
                val t = info?.progress?.getInt(GenerateAllWorker.PROGRESS_TOTAL, -1) ?: -1
                prog = if (d >= 0 && t > 0) d to t else null
            }
        }
    }
    LaunchedEffect(book?.id) {
        while (true) {
            refresh()
            kotlinx.coroutines.delay(2000)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("整本生成") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    book?.let { "《${it.name}》共 ${it.chapterCount} 章" } ?: "先去书架打开一本书",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    if (prog != null) "进度 ${prog!!.first}/${prog!!.second} 章 · $status"
                    else "状态：$status",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "跳过已就绪章节；中断后重新进入从断点继续；" +
                        "正在听的章节自动跳过，不和前台抢。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            val id = book?.id
            if (id != null) {
                TextButton(onClick = {
                    GenerateAllWorker.enqueue(context, id)
                    refresh()
                }) { Text("开始生成") }
            }
        },
        dismissButton = {
            Row {
                val id = book?.id
                if (id != null && running) {
                    TextButton(onClick = {
                        GenerateAllWorker.cancel(context, id)
                        refresh()
                    }) { Text("取消任务") }
                }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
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
