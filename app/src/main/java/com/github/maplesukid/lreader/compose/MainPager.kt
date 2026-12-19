package com.github.maplesukid.lreader.compose

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.BottomAppBarDefaults
import androidx.compose.material3.BottomAppBarScrollBehavior
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.maplesukid.lreader.core.data.ChapterCatalog
import com.github.maplesukid.lreader.hearbook.session.HearBookSession
import com.github.maplesukid.lreader.hearbook.session.HearBookViewModel
import com.github.maplesukid.lreader.compose.settings.OtherSettingsScreen
import com.github.maplesukid.lreader.hearbook.ui.HearBookAudioScreen
import com.github.maplesukid.lreader.hearbook.ui.HearBookLogScreen
import com.github.maplesukid.lreader.hearbook.ui.HearBookQueueScreen
import com.github.maplesukid.lreader.hearbook.ui.HearBookScreen
import com.github.maplesukid.lreader.hearbook.ui.HearBookCharacterModelsScreen
import com.github.maplesukid.lreader.hearbook.ui.HearBookVoicePacksScreen
import com.github.maplesukid.lreader.hearbook.ui.ReplaceRuleScreen
import com.github.maplesukid.lreader.hearbook.ui.UnifiedListeningPill
import com.github.maplesukid.lreader.hearbook.ui.cycleSleepTimer
import com.github.maplesukid.lreader.hearbook.ui.sleepLabelOf
import com.github.maplesukid.lreader.update.AppUpdateDialogHost
import com.github.maplesukid.lreader.update.AppUpdateManager
import kotlinx.coroutines.launch



@OptIn(
    ExperimentalFoundationApi::class, ExperimentalLayoutApi::class,
    ExperimentalMaterial3Api::class
)
@Composable
fun MainPager() {
    val vm: HearBookViewModel = viewModel()
    // 旋转/进程重建后回到同一个 tab，而不是一律回书架
    var savedTab by rememberSaveable { mutableIntStateOf(0) }
    val pagerState =
        rememberPagerState(initialPage = savedTab) { PagerDestination.routes.size }
    LaunchedEffect(pagerState.currentPage) { savedTab = pagerState.currentPage }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        AppUpdateManager.checkOnStartup(context)
    }

    // 设置页的二级入口：0 无，2 日志，4 生成队列，5 章节音频。
    // rememberSaveable：旋转/进程重建后二级页还在，不会把用户踢回列表
    var subPage by rememberSaveable { mutableStateOf(SettingsSubPage.NONE) }

    // 二级页打开时，返回键/侧滑返回 = 回上一级，而不是退出 App
    androidx.activity.compose.BackHandler(enabled = subPage != SettingsSubPage.NONE) {
        subPage = SettingsSubPage.NONE
    }

    // 页面路由：书架 / 目录 / 加载中 / 正文。底栏显隐只看它
    val route by vm.uiState
        .collectAsState()
    val openBookId by vm.book
        .collectAsState()
    // 设置页按返回：有书在读就先回书架，不再直接落到"再按一次退出"
    androidx.activity.compose.BackHandler(
        enabled = subPage == SettingsSubPage.NONE &&
            pagerState.currentPage == PagerDestination.Settings.index &&
            openBookId != null
    ) {
        scope.launch { pagerState.scrollToPage(PagerDestination.Shelf.index) }
    }
    val hideBottomBar = route is com.github.maplesukid.lreader.hearbook.session.HearBookViewModel.ReaderUiState.Reading
    val playState by vm.play.collectAsState()
    val hearMode by vm.hearMode.collectAsState()
    val speed by vm.speed.collectAsState()
    val voiceState by vm.voice.collectAsState()
    val sleepMinutes by vm.sleepMinutes.collectAsState()
    val sleepMode by vm.sleepMode.collectAsState()
    val statusText by vm.status.collectAsState()
    val inReader = route is HearBookViewModel.ReaderUiState.Reading && subPage == SettingsSubPage.NONE
    val showPill = hearMode &&
        !vm.suppressFloatingPill &&
        (inReader || (playState.chapter >= 0 && playState.phase != HearBookSession.PlaybackPhase.Idle))

    Box(Modifier.fillMaxSize()) {
            Scaffold(
                bottomBar = {
                    FixedBottomBar(
                        current = pagerState.currentPage,
                        // 进入书的目录/正文后底栏隐藏，阅读更沉浸
                        visible = subPage == SettingsSubPage.NONE && !hideBottomBar,
                        onSelect = { idx ->
                            subPage = SettingsSubPage.NONE
                            // 瞬时切换：两个页面都不轻，动画切换会拖着逐帧重组，发虚发卡
                            scope.launch { pagerState.scrollToPage(idx) }
                        },
                    )
                }
            ) { paddingValues ->
                val bottomPad =
                    if (subPage == SettingsSubPage.NONE && !hideBottomBar)
                        paddingValues.calculateBottomPadding() else 0.dp
                HorizontalPager(
                    modifier = Modifier
                        .padding(bottom = bottomPad)
                        .fillMaxSize(),
                    state = pagerState,
                    userScrollEnabled = false,
                ) { index ->
                    HearBookScreen(
                        // 底栏只有两个 tab：书架(0) / 设置(2)
                        tab = if (index == PagerDestination.Settings.index) 2 else 0,
                        contentBlocked = subPage != SettingsSubPage.NONE,
                        onOpenSub = { sub -> subPage = sub },
                        onSwitchTab = { target ->
                            subPage = SettingsSubPage.NONE
                            scope.launch { pagerState.animateScrollToPage(target) }
                        },
                    )
                }
            }

            // ---------------- 二级页 ----------------
            if (subPage != SettingsSubPage.NONE) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.fillMaxSize()) {
                        // ReplaceRuleScreen 自带 HearTopBar（含 statusBarsPadding 与返回键），避免双顶栏
                        if (subPage != SettingsSubPage.RULES) {
                            val subTitle = when (subPage) {
                                SettingsSubPage.LOGS -> "运行日志"
                                SettingsSubPage.QUEUE -> "生成队列"
                                SettingsSubPage.AUDIO -> "章节音频管理"
                                SettingsSubPage.APP -> "应用与帮助"
                                SettingsSubPage.VOICES -> "离线语音包管理"
                                SettingsSubPage.CHARACTER_MODELS -> "角色识别模型"
                                else -> ""
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                tonalElevation = 2.dp,
                            ) {
                                Column {
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .statusBarsPadding()
                                            .padding(horizontal = 4.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        IconButton(onClick = { subPage = SettingsSubPage.NONE }) {
                                            Icon(
                                                Icons.AutoMirrored.Filled.ArrowBack,
                                                contentDescription = "返回设置",
                                                tint = MaterialTheme.colorScheme.onSurface,
                                            )
                                        }
                                        Text(
                                            text = subTitle,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                    )
                                }
                            }
                        }
                        Box(Modifier.weight(1f).navigationBarsPadding()) {
                            when (subPage) {
                                SettingsSubPage.LOGS -> HearBookLogScreen()
                                SettingsSubPage.QUEUE -> HearBookQueueScreen()
                                SettingsSubPage.AUDIO -> HearBookAudioScreen()
                                SettingsSubPage.VOICES -> HearBookVoicePacksScreen()
                                SettingsSubPage.CHARACTER_MODELS -> HearBookCharacterModelsScreen()
                                // OtherSettingsScreen 是 ColumnScope 扩展
                                SettingsSubPage.APP -> Column(Modifier.verticalScroll(rememberScrollState())) { OtherSettingsScreen() }
                                SettingsSubPage.RULES -> ReplaceRuleScreen(onBack = { subPage = SettingsSubPage.NONE })
                            }
                        }
                    }
                }
            }

            // ---------------- 全应用统一的听书悬浮药丸（正文 / 目录 / 书架 / 设置 共用同一条） ----------------
            if (showPill) {
                val activeCh = playState.chapter.takeIf { it >= 0 }
                    ?: (route as? HearBookViewModel.ReaderUiState.Reading)?.chapter
                    ?: 0
                val pillCatalog = remember(openBookId?.id, openBookId?.chapters?.size, openBookId?.script) {
                    openBookId?.let(ChapterCatalog::forBook)
                }
                val chapterTitle = pillCatalog?.displayTitle(activeCh) ?: "第 ${activeCh + 1} 章"
                val bookTitle = openBookId?.name.orEmpty()
                val bottomExtra = when {
                    subPage == SettingsSubPage.NONE && !hideBottomBar -> 70.dp
                    inReader -> 28.dp
                    else -> 14.dp
                }
                val sleepLabel = sleepLabelOf(sleepMode, sleepMinutes)
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(start = 14.dp, end = 14.dp, bottom = bottomExtra),
                ) {
                    UnifiedListeningPill(
                        bookName = bookTitle,
                        chapterTitle = chapterTitle,
                        playing = playState.playing,
                        preparing = playState.preparing,
                        readyGroups = playState.readyGroups,
                        knownMs = playState.knownMs,
                        groupBaseMs = playState.groupBaseMs,
                        positionMsFlow = vm.positionMs,
                        speed = speed,
                        sleepLabel = sleepLabel,
                        modelId = voiceState.modelId,
                        statusText = statusText,
                        docked = vm.pillDocked,
                        onDockedChange = { vm.pillDocked = it },
                        onBodyTap = {
                            if (inReader) {
                                vm.setFocusListenMode(true)
                            } else {
                                subPage = SettingsSubPage.NONE
                                if (pagerState.currentPage != PagerDestination.Shelf.index) {
                                    scope.launch { pagerState.scrollToPage(PagerDestination.Shelf.index) }
                                }
                                vm.returnToPlayingReader()
                            }
                        },
                        onEnterFocus = {
                            vm.setFocusListenMode(true)
                            if (!inReader) {
                                subPage = SettingsSubPage.NONE
                                if (pagerState.currentPage != PagerDestination.Shelf.index) {
                                    scope.launch { pagerState.scrollToPage(PagerDestination.Shelf.index) }
                                }
                                vm.returnToPlayingReader()
                            }
                        },
                        onTogglePlay = {
                            when {
                                playState.playing -> vm.pause()
                                playState.chapter == activeCh && playState.readyGroups > playState.playBase -> vm.resume()
                                else -> {
                                    val s = vm.curSentence.value.takeIf { it >= 0 }
                                        ?: (vm.anchorFor(activeCh) ?: 0)
                                    vm.playFromSentence(s)
                                }
                            }
                        },
                        onNextChapter = { vm.nextChapter() },
                        onSpeedChange = { vm.setSpeed(it) },
                        onCycleSleep = { cycleSleepTimer(vm, sleepMode, sleepMinutes, playState.curGroup) },
                        onSelectVoice = { mid, vid -> vm.setVoice(mid, vid) },
                        onClose = {
                            vm.pillDocked = false
                            vm.setFocusListenMode(false)
                            vm.setHearMode(false)
                        },
                    )
                }
            }

            // 应用内自更新弹窗（进首页自动检查 / 设置页手动触发）
            AppUpdateDialogHost()
    }
}

/**
 * 固定底部栏：不参与任何滚动联动，高度写死 58dp，图标 + 文字都放得下。
 * 显隐不用动画：AnimatedVisibility 的滑入滑出在切 tab / 进出书籍时就是"抽搐"的来源。
 */
@Composable
private fun FixedBottomBar(
    current: Int,
    visible: Boolean,
    onSelect: (Int) -> Unit,
) {
    if (!visible) return
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 3.dp,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height(58.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PagerDestination.routes.forEach { dest ->
                val selected = current == dest.index
                val tint = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable { onSelect(dest.index) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    CompositionLocalProvider(LocalContentColor provides tint) {
                        dest.icon()
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        dest.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = tint,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

