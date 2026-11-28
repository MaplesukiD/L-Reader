package com.github.jing332.tts_server_android.compose

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.BottomAppBarDefaults
import androidx.compose.material3.BottomAppBarScrollBehavior
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.github.jing332.compose.widgets.ControlBottomBarVisibility
import com.github.jing332.compose.widgets.rememberA11TouchEnabled
import com.github.jing332.tts_server_android.compose.settings.SettingsScreen
import com.github.jing332.tts_server_android.compose.systts.list.ListManagerScreen
import com.github.jing332.tts_server_android.hearbook.HearBookAudioScreen
import com.github.jing332.tts_server_android.hearbook.HearBookLogScreen
import com.github.jing332.tts_server_android.hearbook.HearBookOtherScreen
import com.github.jing332.tts_server_android.hearbook.HearBookQueueScreen
import com.github.jing332.tts_server_android.hearbook.HearBookScreen
import com.github.jing332.tts_server_android.conf.AppConfig
import kotlinx.coroutines.launch


@OptIn(ExperimentalMaterial3Api::class)
val LocalBottomBarBehavior =
    compositionLocalOf<BottomAppBarScrollBehavior>() { error("LocalBottomBarBehavior not initialized") }
val LocalOverlayController =
    compositionLocalOf<OverlayController> { error("LocalOverlayController not initialized") }

@OptIn(
    ExperimentalFoundationApi::class, ExperimentalLayoutApi::class,
    ExperimentalMaterial3Api::class
)
@Composable
fun AnimatedContentScope.MainPager(sharedVM: SharedViewModel) {
    // 首页固定为「书架」
    val pagerState =
        rememberPagerState(initialPage = 0) { PagerDestination.routes.size }
    DisposableEffect(pagerState) {
        onDispose {
            AppConfig.fragmentIndex.value = pagerState.currentPage
        }
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // 设置页的二级入口：0 无，1 TTS 引擎，2 日志，3 应用设置
    var subPage by remember { mutableStateOf(SettingsSubPage.NONE) }

    // 二级页打开时，返回键/侧滑返回 = 回上一级，而不是退出 App
    androidx.activity.compose.BackHandler(enabled = subPage != SettingsSubPage.NONE) {
        subPage = SettingsSubPage.NONE
    }

    val a11yTouchEnabled = rememberA11TouchEnabled()
    // 底栏不再跟随滚动伸缩：只提供一个占位 behavior 给 CompositionLocal，不挂到布局上
    val scrollBehavior = BottomAppBarDefaults.exitAlwaysScrollBehavior(canScroll = { false })
    ControlBottomBarVisibility(a11yTouchEnabled, scrollBehavior)

    val overlayController = rememberOverlayController()

    // 是否已经进了某本书（目录或正文）——进了就隐藏底栏
    val inBook by com.github.jing332.tts_server_android.hearbook.HearBookSession.book
        .collectAsState()

    CompositionLocalProvider(
        LocalBottomBarBehavior provides scrollBehavior,
        LocalOverlayController provides overlayController,
    ) {
        Box(Modifier.fillMaxSize()) {
            val backgroundColor by animateColorAsState(
                targetValue = if (overlayController.visible) {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f)
                } else {
                    Color.Transparent
                },
                animationSpec = tween(durationMillis = 600, easing = LinearEasing),
                label = "background color animation"
            )

            Box(
                Modifier
                    .fillMaxSize()
                    .background(backgroundColor)
                    .then(
                        if (overlayController.visible) {
                            Modifier.clickable(
                                interactionSource = null,
                                indication = null,
                                onClick = { overlayController.hide() }
                            )
                        } else {
                            Modifier
                        }
                    )
            ) {}

            Scaffold(
                bottomBar = {
                    FixedBottomBar(
                        current = pagerState.currentPage,
                        // 进入书的目录/正文后底栏隐藏，阅读更沉浸
                        visible = subPage == SettingsSubPage.NONE && inBook == null,
                        onSelect = { idx ->
                            subPage = SettingsSubPage.NONE
                            scope.launch { pagerState.animateScrollToPage(idx) }
                        },
                    )
                }
            ) { paddingValues ->
                val bottomPad =
                    if (subPage == SettingsSubPage.NONE && inBook == null)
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
                    when (subPage) {
                        SettingsSubPage.TTS -> ListManagerScreen(sharedVM)
                        SettingsSubPage.LOGS -> HearBookLogScreen()
                        SettingsSubPage.QUEUE -> HearBookQueueScreen()
                        SettingsSubPage.AUDIO -> HearBookAudioScreen()
                        SettingsSubPage.OTHER -> HearBookOtherScreen()
                        else -> SettingsScreen()
                    }
                }
                SubPageBackButton(onBack = { subPage = SettingsSubPage.NONE })
            }
        }
    }
}

/**
 * 固定底部栏：不参与任何滚动联动，高度写死 58dp，图标 + 文字都放得下。
 */
@Composable
private fun FixedBottomBar(
    current: Int,
    visible: Boolean,
    onSelect: (Int) -> Unit,
) {
    androidx.compose.animation.AnimatedVisibility(visible = visible) {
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
}

/** 二级页左上角的返回按钮（叠在上面，避免和页面自带标题栏打架） */
@Composable
private fun SubPageBackButton(onBack: () -> Unit) {
    Surface(
        modifier = Modifier
            .statusBarsPadding()
            .padding(8.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f),
        onClick = onBack,
    ) {
        Box(Modifier.padding(6.dp), contentAlignment = Alignment.Center) {
            Icon(
                Icons.Filled.ArrowBack,
                contentDescription = "返回",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
