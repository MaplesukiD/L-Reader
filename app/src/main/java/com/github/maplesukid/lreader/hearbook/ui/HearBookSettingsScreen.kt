package com.github.maplesukid.lreader.hearbook.ui

import com.github.maplesukid.lreader.hearbook.data.AppSettings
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
import androidx.compose.material.icons.rounded.DeleteOutline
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.github.maplesukid.lreader.hearbook.audio.GenerateAllWorker
import com.github.maplesukid.lreader.hearbook.reader.HearBookFonts
import com.github.maplesukid.lreader.hearbook.data.HearBookProgress
import com.github.maplesukid.lreader.hearbook.data.HearBookRepository
import com.github.maplesukid.lreader.hearbook.session.HearBookViewModel
import com.github.maplesukid.lreader.update.AppUpdateManager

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

    var hearAdvancedExpanded by remember { mutableStateOf(false) }
    var themeDialog by remember { mutableStateOf(false) }
    var showFonts by remember { mutableStateOf(false) }
    var showStats by remember { mutableStateOf(false) }
    var showEngine by remember { mutableStateOf(false) }
    var showGenerateAll by remember { mutableStateOf(false) }
    var confirmClearCache by remember { mutableStateOf(false) }
    var audioBytes by remember { mutableStateOf(0L) }
    var modelBytes by remember { mutableStateOf(0L) }
    var tip by remember { mutableStateOf("") }
    val modelGen by TtsModelStorage.generation.collectAsState()

    fun refreshSize() {
        scope.launch {
            val (a, m) = withContext(Dispatchers.IO) {
                repo.totalAudioBytesCached() to TtsModelStorage.totalModelsBytes(context)
            }
            audioBytes = a
            modelBytes = m
        }
    }

    LaunchedEffect(Unit, modelGen) { refreshSize() }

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
            "设置",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp)
        )

        // ================= 一级分组：阅读偏好（默认模式） =================
        SettingsSectionHeader("阅读偏好")
        SettingsGroupCard {
            NavRow(
                title = "阅读统计",
                subtitle = "今日阅读、近 7 天与连续天数",
                icon = Icons.Rounded.QueryStats,
                chevron = false,
            ) { showStats = true }
            GroupDivider()
            NavRow(
                title = "导入字体",
                subtitle = "支持 ttf / otf / ttc 正文字体",
                icon = Icons.Rounded.TextFields,
                chevron = false,
            ) { showFonts = true }
            GroupDivider()
            NavRow(
                title = "替换规则",
                subtitle = "广告与乱码净化（正文/朗读同步生效）",
                icon = Icons.Rounded.FindReplace,
                chevron = true,
            ) { onOpenSub(SettingsSubPage.RULES) }
        }

        // ================= 一级分组：听书与音频 =================
        SettingsSectionHeader("听书与音频")
        SettingsGroupCard {
            val engineLabel = vm.voice.collectAsState().value.label.substringBefore(" ·")
            NavRow(
                title = "当前朗读语音",
                subtitle = "$engineLabel（点击切换已就绪语音）",
                icon = Icons.Rounded.RecordVoiceOver,
                chevron = false,
            ) { showEngine = true }
            GroupDivider()
            NavRow(
                title = "离线语音包下载管理",
                subtitle = if (modelBytes > 0) "已占用 ${fmtBytes(modelBytes)} · 标贝女青 / 超文男声按需管理" else "从国内镜像按需下载标贝女青 / 超文男声模型",
                icon = Icons.Rounded.Download,
                chevron = true,
            ) { onOpenSub(SettingsSubPage.VOICES) }
            GroupDivider()
            SettingsSwitch(
                title = "后台播放",
                subtitle = "通知栏控制与锁屏继续朗读",
                icon = Icons.Rounded.NotificationsActive,
                checked = bgPlay,
                onChange = onBgPlay,
            )
            GroupDivider()
            SettingsSwitch(
                title = "自动连播下一章",
                subtitle = "本章播完自动续播下一章",
                icon = Icons.Rounded.SkipNext,
                checked = autoNext,
                onChange = { settings.setAutoNext(it) },
            )
            GroupDivider()
            SectionRow(
                title = "高级合成参数",
                subtitle = "默认倍速 ${speedLabel(speed)} · 提前缓存 $prefetch 章",
                icon = Icons.Rounded.Tune,
                expanded = hearAdvancedExpanded,
                onClick = { hearAdvancedExpanded = !hearAdvancedExpanded },
            )
            AnimatedVisibility(visible = hearAdvancedExpanded) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.45f))
                        .padding(vertical = 4.dp)
                ) {
                    SettingsChoice(
                        title = "默认倍速",
                        options = DEFAULT_SPEEDS.map { speedLabel(it) },
                        selected = DEFAULT_SPEEDS.indexOfFirst { it == speed },
                        onSelect = { i -> vm.setSpeed(DEFAULT_SPEEDS[i]) },
                    )
                    SettingsChoice(
                        title = "提前缓存章数",
                        subtitle = "当前章往后自动准备几章音频",
                        options = PREFETCH_OPTIONS.map { "$it 章" },
                        selected = PREFETCH_OPTIONS.indexOfFirst { it == prefetch },
                        onSelect = { i -> settings.setPrefetchAhead(PREFETCH_OPTIONS[i]) },
                    )
                    SettingsChoice(
                        title = "离线音频缓存上限",
                        subtitle = "超过后按最久没听的章节自动清理",
                        options = POOL_OPTIONS.map { if (it == 0) "不限" else "$it 章" },
                        selected = POOL_OPTIONS.indexOfFirst { it == pool },
                        onSelect = { i -> settings.setPoolChapters(POOL_OPTIONS[i]) },
                    )
                }
            }
        }

        // ================= 二级页面入口：音频资源与队列 =================
        SettingsSectionHeader("音频与任务管理")
        SettingsGroupCard {
            NavRow(
                title = "章节音频管理",
                subtitle = if (audioBytes > 0) "已缓存 ${fmtBytes(audioBytes)} · 清理或分享" else "占用查看、删除与导出分享",
                icon = Icons.Rounded.AudioFile,
                chevron = true,
            ) { onOpenSub(SettingsSubPage.AUDIO) }
            GroupDivider()
            NavRow(
                title = "生成队列",
                subtitle = "查看排队中 / 生成中的章节任务",
                icon = Icons.AutoMirrored.Rounded.QueueMusic,
                chevron = true,
            ) { onOpenSub(SettingsSubPage.QUEUE) }
            GroupDivider()
            NavRow(
                title = "整本后台生成",
                subtitle = "退出应用也继续，后台逐章合成",
                icon = Icons.Rounded.Downloading,
                chevron = false,
            ) { showGenerateAll = true }
        }

        // ================= 外观与存储 =================
        SettingsSectionHeader("外观与存储")
        SettingsGroupCard {
            NavRow(
                title = "界面主题",
                subtitle = themeName.ifEmpty { "默认" },
                icon = Icons.Rounded.Palette,
                chevron = false,
            ) { themeDialog = true }
            GroupDivider()
            NavRow(
                title = "电池优化白名单",
                subtitle = "防止后台听书被系统休眠杀掉",
                icon = Icons.Rounded.BatteryChargingFull,
                chevron = false,
            ) { context.requestBatteryWhitelist() }
            GroupDivider()
            val totalCacheBytes = audioBytes + modelBytes
            NavRow(
                title = "清理缓存",
                subtitle = if (totalCacheBytes > 0) {
                    "音频缓存 ${fmtBytes(audioBytes)} · 语音包 ${fmtBytes(modelBytes)}"
                } else {
                    "暂无音频或语音包缓存"
                },
                icon = Icons.Rounded.DeleteSweep,
                chevron = false,
            ) {
                if (totalCacheBytes > 0) confirmClearCache = true else tip = "没有缓存需要清理"
            }
        }

        // ================= 诊断与关于 =================
        SettingsSectionHeader("诊断与关于")
        SettingsGroupCard {
            NavRow(
                title = "运行日志",
                subtitle = "合成、引擎与播放错误追踪",
                icon = Icons.Rounded.BugReport,
                chevron = true,
            ) { onOpenSub(SettingsSubPage.LOGS) }
            GroupDivider()
            NavRow(
                title = "应用设置与帮助",
                subtitle = "关于信息与使用文档",
                icon = Icons.Rounded.Info,
                chevron = true,
            ) { onOpenSub(SettingsSubPage.APP) }
            GroupDivider()
            val updateState by AppUpdateManager.state.collectAsState()
            val newInfo = updateState.info
            val updateSubtitle = when (updateState.phase) {
                AppUpdateManager.Phase.Checking -> "正在检查新版本…"
                AppUpdateManager.Phase.Downloading -> "正在下载 ${newInfo?.tagName.orEmpty()}…"
                AppUpdateManager.Phase.ReadyToInstall -> "${newInfo?.tagName.orEmpty()} 已下载就绪，点击安装"
                AppUpdateManager.Phase.Available -> if (newInfo != null) "发现新版本 ${newInfo.tagName}，点击更新" else "当前 L-Reader v${BuildConfig.VERSION_NAME}"
                else -> "当前版本 L-Reader v${BuildConfig.VERSION_NAME}"
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(enabled = updateState.phase != AppUpdateManager.Phase.Checking) {
                        when (updateState.phase) {
                            AppUpdateManager.Phase.Available,
                            AppUpdateManager.Phase.Downloading,
                            AppUpdateManager.Phase.ReadyToInstall -> AppUpdateManager.openDialog()
                            else -> AppUpdateManager.checkManually(context) { phase, _, err ->
                                when (phase) {
                                    AppUpdateManager.Phase.UpToDate ->
                                        tip = "当前已是最新版本（v${BuildConfig.VERSION_NAME}）"
                                    AppUpdateManager.Phase.Error ->
                                        tip = err ?: "检查更新失败，请稍后重试"
                                    else -> Unit
                                }
                            }
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Rounded.Downloading,
                    contentDescription = null,
                    tint = if (newInfo != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "检查更新",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        updateSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (newInfo != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        if (tip.isNotEmpty()) {
            Text(
                tip,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
            )
        }
    }

    if (showFonts) {
        FontImportDialog(onDismiss = { showFonts = false })
    }
    if (showStats) {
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
    if (showEngine) {
        val currentVoiceId by vm.voice.collectAsState()
        EnginePickDialog(
            current = currentVoiceId.modelId,
            onPick = { id ->
                scope.launch {
                    val firstVoice = if (id == TtsModels.SYSTEM) 0
                    else TtsModels.byId(id).voices.firstOrNull()?.id ?: 0
                    vm.setVoice(id, firstVoice, -1)
                    showEngine = false
                }
            },
            onDeleteModel = { id ->
                scope.launch(Dispatchers.IO) {
                    vm.quiesceAudioTasks()
                    TtsModelStorage.deleteModel(context, id)
                    withContext(Dispatchers.Main) {
                        if (TtsModels.normalizeId(vm.voiceState().first) == id) {
                            vm.setVoice(TtsModels.SYSTEM, 0, -1)
                        }
                        refreshSize()
                        tip = "已删除「${TtsModels.byId(id).name.substringBefore(" ·")}」"
                    }
                }
            },
            onManagePacks = {
                showEngine = false
                onOpenSub(SettingsSubPage.VOICES)
            },
            onDismiss = { showEngine = false },
        )
    }
    if (showGenerateAll) {
        GenerateAllDialog(onDismiss = { showGenerateAll = false })
    }
    if (confirmClearCache) {
        AlertDialog(
            onDismissRequest = { confirmClearCache = false },
            title = { Text("确认清理软件缓存？") },
            text = {
                Column {
                    Text(
                        "下载的离线语音包与生成的章节音频均保存在本软件私有缓存目录中（不写入外部物理文件夹）。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text("• 章节音频缓存：${fmtBytes(audioBytes)}")
                    Text("• 已下载语音包：${fmtBytes(modelBytes)}")
                    if (modelBytes > 0) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "注意：若一并清理语音包，之后使用需要重新从镜像下载。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                if (modelBytes > 0) {
                    TextButton(
                        onClick = {
                            confirmClearCache = false
                            scope.launch {
                                vm.quiesceAudioTasks()
                                withContext(Dispatchers.IO) {
                                    repo.clearAllAudio()
                                    TtsModelStorage.deleteAllModels(context)
                                }
                                vm.setVoice(TtsModels.SYSTEM, 0, -1)
                                vm.clearAudioState()
                                refreshSize()
                                tip = "已清理音频与语音包，当前切回系统语音"
                            }
                        }
                    ) {
                        Text("全部清理(含语音包)", color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { confirmClearCache = false }) { Text("取消") }
                    if (audioBytes > 0) {
                        TextButton(
                            onClick = {
                                confirmClearCache = false
                                scope.launch {
                                    vm.quiesceAudioTasks()
                                    withContext(Dispatchers.IO) { repo.clearAllAudio() }
                                    vm.clearAudioState()
                                    refreshSize()
                                    tip = "已清空章节音频（保留语音包）"
                                }
                            }
                        ) {
                            Text("仅清音频")
                        }
                    }
                }
            },
        )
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
// 分层设置部件（一级分组卡片 vs 二级页面入口）
// =====================================================================

@Composable
private fun SettingsSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 14.dp, bottom = 6.dp),
    )
}

@Composable
private fun SettingsGroupCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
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
private fun GroupDivider() {
    HorizontalDivider(
        Modifier.padding(start = 50.dp, end = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
    )
}

@Composable
private fun SectionRow(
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
private fun SettingsSwitch(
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
private fun SettingsChoice(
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
private fun NavRow(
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

/** 朗读语音选择：展示系统兜底 / 女青全文 / 男青全文，已下载项支持单独删除，未下载项可直跳去下载 */
@Composable
private fun EnginePickDialog(
    current: String,
    onPick: (String) -> Unit,
    onDeleteModel: (String) -> Unit,
    onManagePacks: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val curNorm = TtsModels.normalizeId(current)
    val gen by TtsModelStorage.generation.collectAsState()
    var pendingDeleteId by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择朗读语音") },
        text = {
            Column {
                TtsModels.all.forEach { m ->
                    val isSystem = m.id == TtsModels.SYSTEM
                    val on = m.id == curNorm
                    val ready = remember(gen, m.id) {
                        isSystem || TtsModelStorage.isModelReady(ctx, m.id)
                    }
                    val bytes = remember(gen, m.id) {
                        if (isSystem) 0L else TtsModelStorage.modelBytes(ctx, m.id)
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (ready) onPick(m.id) else onManagePacks()
                            }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = on,
                            enabled = ready,
                            onClick = { if (ready) onPick(m.id) else onManagePacks() },
                        )
                        Spacer(Modifier.width(6.dp))
                        Column(Modifier.weight(1f)) {
                            Text(m.name, style = MaterialTheme.typography.bodyLarge)
                            val desc = when {
                                isSystem -> m.summary
                                ready -> "已下载（${fmtBytes(bytes)}）· ${m.summary}"
                                bytes > 0L -> "未完成残留（${fmtBytes(bytes)}）· 点我去语音包下载"
                                else -> "未下载（约 ${m.sizeMb} MB）· 点我去语音包下载"
                            }
                            Text(
                                desc,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (ready) MaterialTheme.colorScheme.onSurfaceVariant
                                else MaterialTheme.colorScheme.primary,
                            )
                        }
                        if (!isSystem && (ready || bytes > 0L)) {
                            IconButton(onClick = { pendingDeleteId = m.id }) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = "删除该音色",
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onManagePacks) { Text("管理语音包") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )

    val delId = pendingDeleteId
    if (delId != null) {
        val info = TtsModels.byId(delId)
        HearConfirmDialog(
            title = "删除「${info.name.substringBefore(" ·")}」？",
            message = "仅删除该语音包的模型文件，不影响其他音色；若当前正在使用则自动切回系统语音。",
            confirmText = "删除",
            onConfirm = {
                pendingDeleteId = null
                onDeleteModel(delId)
            },
            onDismiss = { pendingDeleteId = null },
        )
    }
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
