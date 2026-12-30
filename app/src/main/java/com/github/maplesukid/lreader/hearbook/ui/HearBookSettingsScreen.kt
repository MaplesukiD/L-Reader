package com.github.maplesukid.lreader.hearbook.ui

import com.github.maplesukid.lreader.core.data.AppSettings
import com.github.maplesukid.lreader.hearbook.audio.SpeakerV5ClusterDecoder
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
import com.github.maplesukid.tts.local.DialogClassifierStorage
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

private val DEFAULT_SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)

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
    var confirmClearCache by remember { mutableStateOf(false) }
    var audioBytes by remember { mutableStateOf(0L) }
    var modelBytes by remember { mutableStateOf(0L) }
    var roleModelBytes by remember { mutableStateOf(0L) }
    var tip by remember { mutableStateOf("") }
    val modelGen by TtsModelStorage.generation.collectAsState()
    val roleModelGen by DialogClassifierStorage.generation.collectAsState()

    fun refreshSize() {
        scope.launch {
            val (a, m, r) = withContext(Dispatchers.IO) {
                Triple(
                    repo.totalAudioBytesCached(),
                    TtsModelStorage.totalModelsBytes(context),
                    DialogClassifierStorage.totalBytes(context),
                )
            }
            audioBytes = a
            modelBytes = m
            roleModelBytes = r
        }
    }

    LaunchedEffect(Unit, modelGen, roleModelGen) { refreshSize() }

    // 操作提示 4 秒后自动消失，不长期挂在页面底部
    LaunchedEffect(tip) {
        if (tip.isNotEmpty()) {
            delay(4000)
            tip = ""
        }
    }

    val autoNext by settings.autoNext.collectAsState()
    val themeAuto by settings.readThemeAuto.collectAsState()
    // 倍速读会话单一来源：抽屉里改了这里要跟着变
    val speed by vm.speed.collectAsState()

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
            val voiceState by vm.voice.collectAsState()
            val speakerPresetId by settings.speakerPreset.collectAsState()
            val engineLabel = TtsModels.shortName(voiceState.modelId)
            val roleModelStatus = if (DialogClassifierStorage.isReady(context)) {
                val sizeSuffix = if (roleModelBytes > 0) " · ${fmtBytes(roleModelBytes)}" else ""
                "已启用 · ${SpeakerV5ClusterDecoder.Preset.fromId(speakerPresetId).label}$sizeSuffix"
            } else if (roleModelBytes > 0) {
                "断点缓存 ${fmtBytes(roleModelBytes)} · 点击继续下载"
            } else {
                "内置规则"
            }
            NavRow(
                title = "当前朗读语音",
                subtitle = "$engineLabel · 点击切换已就绪语音",
                icon = Icons.Rounded.RecordVoiceOver,
                chevron = false,
            ) { showEngine = true }
            GroupDivider()
            NavRow(
                title = "离线语音包",
                subtitle = if (modelBytes > 0) "已占用 ${fmtBytes(modelBytes)} · 独立管理离线音色" else "按需下载与清理离线音色",
                icon = Icons.Rounded.Download,
                chevron = true,
            ) { onOpenSub(SettingsSubPage.VOICES) }
            GroupDivider()
            NavRow(
                title = "角色识别模型",
                subtitle = roleModelStatus,
                icon = Icons.Rounded.Tune,
                chevron = true,
            ) { onOpenSub(SettingsSubPage.CHARACTER_MODELS) }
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
                subtitle = "默认倍速 ${speedLabel(speed)}",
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
            SettingsSwitch(
                title = "阅读页跟随系统深色",
                subtitle = "系统切深色时自动用水墨夜主题，浅色回默认暖羊皮",
                checked = themeAuto,
                onChange = { settings.setReadThemeAuto(it) },
                icon = Icons.Rounded.DarkMode,
            )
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
                subtitle = when {
                    totalCacheBytes > 0 && roleModelBytes > 0 ->
                        "音频 ${fmtBytes(audioBytes)} · 语音包 ${fmtBytes(modelBytes)} · 角色模型 ${fmtBytes(roleModelBytes)}"
                    totalCacheBytes > 0 ->
                        "音频缓存 ${fmtBytes(audioBytes)} · 语音包 ${fmtBytes(modelBytes)}"
                    roleModelBytes > 0 ->
                        "暂无音频/语音包缓存（角色识别模型占 ${fmtBytes(roleModelBytes)}）"
                    else ->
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
        val (curModel, _, curDialogMale) = vm.voiceState()
        val curDialogFemale = vm.dialogFemaleVoiceState()
        EnginePickDialog(
            current = curModel,
            currentDialogMale = curDialogMale,
            currentDialogFemale = curDialogFemale,
            onApply = { id, maleDlg, femaleDlg ->
                scope.launch {
                    val firstVoice = if (id == com.github.maplesukid.tts.local.TtsModels.SYSTEM) 0
                    else com.github.maplesukid.tts.local.TtsModels.byId(id).voices.firstOrNull()?.id ?: 0
                    vm.setVoice(id, firstVoice, maleDlg, femaleDlg)
                    showEngine = false
                }
            },
            onManagePacks = {
                showEngine = false
                onOpenSub(SettingsSubPage.VOICES)
            },
            onDismiss = { showEngine = false },
        )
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
                    if (roleModelBytes > 0) {
                        Text(
                            "• 角色识别模型：${fmtBytes(roleModelBytes)}（独立管理，请前往「角色识别模型」页移除）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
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
                                vm.setVoice(TtsModels.SYSTEM, 0, -1, -1)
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

