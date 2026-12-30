@file:OptIn(kotlinx.coroutines.FlowPreview::class)

package com.github.maplesukid.lreader.hearbook.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TextButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import com.github.maplesukid.lreader.core.data.BookMeta
import com.github.maplesukid.lreader.core.data.ChapterCatalog
import com.github.maplesukid.lreader.core.data.ChapterMeta
import com.github.maplesukid.lreader.core.data.HearAnnotation
import com.github.maplesukid.lreader.core.data.HearBookProgress
import com.github.maplesukid.lreader.hearbook.audio.BookCharacterEntry
import com.github.maplesukid.lreader.hearbook.session.HearBookSession
import com.github.maplesukid.lreader.hearbook.session.HearBookViewModel
import com.github.maplesukid.lreader.core.data.HearBookmark
import com.github.maplesukid.lreader.core.data.ScriptConverter
import com.github.maplesukid.lreader.core.data.TxtParser
import com.github.maplesukid.lreader.hearbook.reader.splitChapterTitle
import com.github.maplesukid.tts.local.TtsModelStorage
import com.github.maplesukid.tts.local.TtsModels

/** 目录展示行：搜索时只有 Item；分组时 Header + Item 交错 */
internal sealed interface DirRow {
    data class Header(val volume: String, val count: Int, val collapsed: Boolean) : DirRow
    data class Item(val chapter: ChapterMeta) : DirRow
}

/** 章名搜索命中高亮：只标第一处，纯函数可单测 */
internal fun highlightTitle(title: String, query: String, highlight: SpanStyle): AnnotatedString {
    if (query.isEmpty()) return AnnotatedString(title)
    val i = title.indexOf(query)
    if (i < 0) return AnnotatedString(title)
    return buildAnnotatedString {
        append(title.substring(0, i))
        withStyle(highlight) { append(query) }
        append(title.substring(i + query.length))
    }
}

/** 卷分组头：sticky，点一下折叠/展开（48dp 触摸目标） */
@Composable
private fun VolumeHeader(volume: String, count: Int, collapsed: Boolean, onToggle: () -> Unit) {
    val label = if (volume == "未分卷") "未分卷" else volume
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(onClickLabel = label, role = Role.Button, onClick = onToggle)
            .semantics {
                contentDescription = label
                stateDescription = if (collapsed) "已折叠" else "已展开"
            }
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (collapsed) "›" else "‹",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(20.dp),
        )
        Text(
            "$label（${count}章）",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun ChapterPane(
    book: BookMeta,
    engineLabel: String,
    hearMode: Boolean,
    hint: String,
    selectMode: Boolean,
    selected: Map<Int, Boolean>,
    textProgress: Pair<Int, Int>?,
    progress: HearBookProgress,
    footer: @Composable () -> Unit = {},
    onBack: () -> Unit,
    onSettings: () -> Unit,
    onEngineClick: () -> Unit,
    onOpenChapter: (Int) -> Unit,
    onContinue: (Int) -> Unit,
    onLongPressChapter: (Int) -> Unit,
    onToggleSelectMode: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onSelect: (Int) -> Unit,
    onGenerateSelected: () -> Unit,
    onGenerateRest: () -> Unit,
    onStop: () -> Unit,
) {
    val vm: HearBookViewModel = viewModel()
    // 生成进度与播放章在这里订阅：之前放在 HearBookScreen 顶层，
    // 每生成一组就整页重组，正文也跟着白跑
    val tasks by vm.tasks.collectAsState()
    val readySet by vm.ready.collectAsState()
    val playingChapter by vm.playingChapter.collectAsState()
    // 角色性别表：目录隔壁的分页签，支持查看与手动更正（仅对后续新生成音频生效）
    var characters by remember(book.id) { mutableStateOf(emptyList<BookCharacterEntry>()) }
    // 划线列表：和目录同级的一个 tab。进页面/切章后异步读库，保证刚画的线也在
    var annotations by remember(book.id) { mutableStateOf(emptyList<HearAnnotation>()) }
    // 书签列表：和目录同级的 tab
    var bookmarks by remember(book.id) { mutableStateOf(emptyList<HearBookmark>()) }
    // 每章「已读 %」：和划线一起异步读，组合期不碰数据库
    var chapterPercents by remember(book.id) { mutableStateOf(IntArray(0)) }
    // 0 = 目录，1 = 角色，2 = 标注，3 = 书签。
    // 书架卡片入口通过 pendingChapterTab 指定首屏，进来消费一次就清零
    var tab by remember(book.id) {
        mutableStateOf(
            vm.pendingChapterTab
                .takeIf { it in 0..3 }
                .also { vm.pendingChapterTab = -1 } ?: 0
        )
    }
    // 正在写备注的划线：非空时弹出编辑框
    var editingNote by remember { mutableStateOf<HearAnnotation?>(null) }
    val paneScope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val modelGen by TtsModelStorage.generation.collectAsState()
    val availableVoices = remember(modelGen) {
        TtsModels.all
            .filter { it.id != TtsModels.SYSTEM && TtsModelStorage.isModelReady(ctx, it.id) }
            .map { it.id to TtsModels.shortName(it.id) }
    }
    var pendingRegenerateChapter by remember(book.id) { mutableStateOf<Int?>(null) }

    val charScanProgress by vm.charScanProgress.collectAsState()
    LaunchedEffect(book.id, textProgress) {
        characters = vm.loadBookCharacters(book.id)
        annotations = progress.annotationsOf(book.id)
        bookmarks = progress.bookmarksOf(book.id)
        // 一次查询拿整本真实百分比，不再按章轮询
        chapterPercents = progress.chapterPercents(book.id, book.chapters.size)
    }

    val catalog = remember(book.id, book.chapters.size, book.script) {
        ChapterCatalog.forBook(book)
    }

    Column(Modifier.fillMaxSize()) {
        HearTopBar(
            title = book.name,
            subtitle = if (catalog.bodyCount != book.chapters.size) {
                "正文 ${catalog.bodyCount} 章 · 共 ${book.chapters.size} 节"
            } else {
                "共 ${book.chapters.size} 章"
            },
            onBack = onBack,
            actions = {
                if (hearMode) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.padding(end = 4.dp),
                    ) {
                        Row(
                            Modifier
                                .clickable(onClick = onEngineClick)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Rounded.Headphones, null,
                                Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                engineLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        )

        // 目录 / 角色 / 标注 / 书签 全宽分页签，不再和音色/继续提示挤在一行
        val coreCharCount = remember(characters) { characters.count { !it.isMinor } }
        val tabTitles = listOf(
            "目录",
            when {
                coreCharCount > 0 -> "角色 $coreCharCount"
                characters.isNotEmpty() -> "角色 ${characters.size}"
                else -> "角色"
            },
            if (annotations.isNotEmpty()) "标注 ${annotations.size}" else "标注",
            if (bookmarks.isNotEmpty()) "书签 ${bookmarks.size}" else "书签",
        )
        PrimaryTabRow(selectedTabIndex = tab) {
            tabTitles.forEachIndexed { idx, label ->
                Tab(
                    selected = tab == idx,
                    onClick = { tab = idx },
                    text = {
                        Text(
                            label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
        }

        if (tab == 0 && textProgress != null && !selectMode) {
            val chIdx = textProgress.first
            val chTitle = catalog.displayTitle(chIdx)
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onContinue(chIdx) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Rounded.PlayArrow,
                        null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "继续阅读 · $chTitle",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }

        if (hint.isNotEmpty()) {
            Text(
                hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }

        if (tab == 1) {
            val scanForBook = charScanProgress.takeIf { it.bookId == book.id }
            val activeChapter = playingChapter.takeIf { it >= 0 } ?: textProgress?.first
            fun markCharacterChanged() {
                val ch = activeChapter
                if (ch != null && ch >= 0 && (ch in readySet || ch == playingChapter || ch in tasks)) {
                    pendingRegenerateChapter = ch
                }
            }
            BookCharacterTab(
                characters = characters,
                onSetRole = { name, role ->
                    paneScope.launch {
                        characters = vm.setBookCharacterRole(book.id, name, role)
                        markCharacterChanged()
                    }
                },
                onClearOverride = { name ->
                    paneScope.launch {
                        characters = vm.clearBookCharacterOverride(book.id, name)
                        markCharacterChanged()
                    }
                },
                onRemove = { name ->
                    paneScope.launch {
                        characters = vm.removeBookCharacter(book.id, name)
                        markCharacterChanged()
                    }
                },
                m1Ready = vm.isRoleModelsReady(),
                totalChapters = book.chapters.size,
                scannedChapters = scanForBook?.scannedChapters ?: 0,
                fullScanActive = scanForBook?.active == true,
                fullScanDone = scanForBook?.done ?: 0,
                fullScanTotal = scanForBook?.total ?: book.chapters.size,
                onFullScan = {
                    vm.startFullBookCharacterScan(book.id) { updated ->
                        characters = updated
                    }
                },
                onPauseFullScan = {
                    vm.pauseFullBookCharacterScan()
                },
                onMergeAlias = { alias, target ->
                    paneScope.launch {
                        characters = vm.mergeBookCharacterAlias(book.id, alias, target)
                        markCharacterChanged()
                    }
                },
                onSplitAlias = { alias ->
                    paneScope.launch {
                        characters = vm.splitBookCharacterAlias(book.id, alias)
                        markCharacterChanged()
                    }
                },
                availableVoices = availableVoices,
                onSetVoice = { name, modelId ->
                    paneScope.launch {
                        characters = vm.setBookCharacterVoice(book.id, name, modelId)
                        markCharacterChanged()
                    }
                },
                onRemoveBatch = { names ->
                    paneScope.launch {
                        characters = vm.removeBookCharacters(book.id, names)
                        markCharacterChanged()
                    }
                },
                regenerateChapterIndex = pendingRegenerateChapter,
                onRegenerateChapter = {
                    val ch = pendingRegenerateChapter
                    pendingRegenerateChapter = null
                    if (ch != null) vm.regenerateChapterAudio(book.id, ch)
                },
                onDismissRegenerate = { pendingRegenerateChapter = null },
                modifier = Modifier.weight(1f),
            )
        } else if (tab == 2) {
            // ===== 标注列表：和目录同级，点击跳转到划线所在位置 =====
            if (annotations.isEmpty()) {
                Text(
                    "还没有标注。\n在正文里长按选中文字，操作栏点「划线」。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp),
                )
            } else {
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 8.dp),
                ) {
                    // key 含起止段+起止字符+时间：只靠「章+起点」在
                    // 一条划线是另一条子集时（起点相同）会重复 → Compose 直接崩
                    itemsIndexed(
                        annotations,
                        key = { _, a ->
                            "${a.chapter}_${a.startParagraph}_${a.startChar}_${a.endParagraph}_${a.endChar}_${a.time}"
                        },
                    ) { _, an ->
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clickable {
                                        // 跳转到划线所在位置：读一章拿到段落结构，
                                        // 把阅读位置落到起点段的首句，再开章
                                        paneScope.launch {
                                            val ch = vm
                                                .readChapterForPrefetch(book.id, an.chapter)
                                            val firstSentence = if (ch != null) {
                                                val (_, paras) = TxtParser.splitByParagraph(ch.content)
                                                paras.getOrNull(an.startParagraph)?.first ?: 0
                                            } else 0
                                            // 跨章必须走 jumpTo：它会先读目标章、把句号换成字符偏移再落盘；
                                            // 直接 saveReadingPosition + open 会把偏移写成 0，落到章首
                                            vm.jumpTo(
                                                an.chapter,
                                                firstSentence,
                                                if (hearMode) HearBookSession.OpenIntent.Listen()
                                                else HearBookSession.OpenIntent.Read(),
                                            )
                                        }
                                    }
                            ) {
                                Text(
                                    "${catalog.displayTitle(an.chapter)} · 第${an.startParagraph + 1}段",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    // 摘录按当前简繁展示（库里存原文）
                                    ScriptConverter.convert(an.text, book.script),
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (an.note.isNotBlank()) {
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        "备注：${an.note}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Text(
                                "备注",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { editingNote = an }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                            )
                            Text(
                                "删除",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        paneScope.launch {
                                            progress.removeAnnotation(book.id, an)
                                            annotations = progress.annotationsOf(book.id)
                                        }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    }
                }
            }
            // 备注编辑框：保存后刷新列表；删划线时备注跟着消失（同一行）
            editingNote?.let { target ->
                var draft by remember(target) { mutableStateOf(target.note) }
                AlertDialog(
                    onDismissRequest = { editingNote = null },
                    title = { Text("备注") },
                    text = {
                        OutlinedTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            placeholder = { Text("给这条划线留句话…") },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            val t = target
                            editingNote = null
                            paneScope.launch {
                                progress.updateAnnotationNote(book.id, t, draft.trim())
                                annotations = progress.annotationsOf(book.id)
                            }
                        }) { Text("保存") }
                    },
                    dismissButton = {
                        TextButton(onClick = { editingNote = null }) { Text("取消") }
                    }
                )
            }
        } else if (tab == 3) {
            // ===== 书签：点一行跳回去（按 charOffset 换算成句）=====
            if (bookmarks.isEmpty()) {
                Text(
                    "还没有书签。\n在正文里长按选中文字点「书签」，或点正文顶部「＋书签」钉住当前位置。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp),
                )
            } else {
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 8.dp),
                ) {
                    itemsIndexed(
                        bookmarks,
                        key = { _, b -> "${b.chapter}_${b.charOffset}" },
                    ) { _, bm ->
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        paneScope.launch {
                                            vm.jumpToOffset(
                                                bm.chapter, bm.charOffset,
                                                if (hearMode) HearBookSession.OpenIntent.Listen()
                                                else HearBookSession.OpenIntent.Read(),
                                            )
                                        }
                                    }
                                    .padding(vertical = 2.dp),
                            ) {
                                Text(
                                    catalog.displayTitle(bm.chapter),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    // 列表里按当前简繁设置展示（库里存的永远是原文）
                                    ScriptConverter.convert(bm.snippet, book.script),
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                "删除",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        paneScope.launch {
                                            progress.removeBookmark(book.id, bm)
                                            bookmarks = progress.bookmarksOf(book.id)
                                        }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    }
                }
            }
        } else {
        // 章内阅读百分比由上面的 LaunchedEffect 一次性读好（原先是每行打 lambda 现查库）。
        // key 里不能带 tasks：生成期间 tasks 每秒变好几次，会拖着全章目重排
        val chapterListState = rememberLazyListState()
        // 进目录：瞬间定位到当前章，不要"从第 1 章滚过来"
        LaunchedEffect(book.id) {
            val target = textProgress?.first
                ?: playingChapter.takeIf { it >= 0 }
                ?: return@LaunchedEffect
            runCatching { chapterListState.scrollToItem(target.coerceAtLeast(0)) }
        }
        // 朗读切章才做平滑跟随（第一次不算）；搜索时不跟随，别跟用户抢列表
        var lastFollowedChapter by remember { mutableStateOf(-1) }
        var titleQuery by remember(book.id) { mutableStateOf("") }
        LaunchedEffect(playingChapter) {
            if (playingChapter < 0) return@LaunchedEffect
            if (titleQuery.isNotBlank()) return@LaunchedEffect
            if (lastFollowedChapter == -1) {
                lastFollowedChapter = playingChapter
                return@LaunchedEffect
            }
            if (playingChapter == lastFollowedChapter) return@LaunchedEffect
            lastFollowedChapter = playingChapter
            runCatching { chapterListState.animateScrollToItem(playingChapter) }
        }

        // 卷分组：按导入时解析的 volume 聚合（保持原顺序），无卷的书退回平铺
        val volumeGroups: List<Pair<String, List<ChapterMeta>>> =
            remember(book.chapters) { book.chapters.groupBy { it.volume }.toList() }
        val hasVolume = volumeGroups.any { it.first.isNotEmpty() }
        var collapsed by remember(book.id) { mutableStateOf(setOf<String>()) }
        // 章名搜索：过滤 + 高亮 + 自动定位首个。搜索时平铺，不分组
        val trimmedQuery = titleQuery.trim()
        val filtered: List<ChapterMeta>? = remember(book.chapters, catalog, trimmedQuery) {
            if (trimmedQuery.isEmpty()) null
            else book.chapters.filter {
                it.title.contains(trimmedQuery, ignoreCase = true) ||
                    catalog.displayTitle(it.index).contains(trimmedQuery, ignoreCase = true)
            }
        }
        LaunchedEffect(filtered) {
            if (!filtered.isNullOrEmpty()) runCatching { chapterListState.scrollToItem(0) }
        }
        OutlinedTextField(
            value = titleQuery,
            onValueChange = { titleQuery = it },
            placeholder = { Text("搜索章名") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
        )

        // 展示行：搜索时平铺过滤结果；否则按卷分组（折叠的卷只留 header）
        val rows: List<DirRow> = remember(volumeGroups, collapsed, filtered, hasVolume) {
            buildList {
                val list = filtered
                if (list != null) {
                    list.forEach { add(DirRow.Item(it)) }
                } else if (!hasVolume) {
                    volumeGroups.flatMapTo(this) { (_, cs) -> cs.map { DirRow.Item(it) } }
                } else {
                    for ((vol, cs) in volumeGroups) {
                        val label = vol.ifEmpty { "未分卷" }
                        add(DirRow.Header(label, cs.size, label in collapsed))
                        if (label !in collapsed) cs.forEach { add(DirRow.Item(it)) }
                    }
                }
            }
        }

        val hasBottomBar = tab == 0 && (hearMode || selectMode)
        LazyColumn(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .then(if (hasBottomBar) Modifier else Modifier.navigationBarsPadding()),
            state = chapterListState,
            contentPadding = PaddingValues(bottom = 84.dp)
        ) {
            for (r in rows) {
                when (r) {
                    is DirRow.Header -> stickyHeader(key = "vol-${r.volume}") {
                        VolumeHeader(
                            volume = r.volume,
                            count = r.count,
                            collapsed = r.collapsed,
                            onToggle = {
                                collapsed = if (r.collapsed) collapsed - r.volume
                                else collapsed + r.volume
                            },
                        )
                    }
                    is DirRow.Item -> {
                        val c = r.chapter
                        item(key = "ch-${c.index}") {
                            val task = tasks[c.index]
                            val isReady = readySet.contains(c.index)
                            val total = if (task != null && task.total > 0) task.total else c.groupCount
                            val done = task?.done ?: if (isReady) total else 0
                            val state = when {
                                !hearMode -> ChapterState.NONE
                                task?.state == HearBookSession.TaskState.FAILED -> ChapterState.FAILED
                                isReady -> ChapterState.DONE
                                task?.state == HearBookSession.TaskState.RUNNING -> ChapterState.RUNNING
                                task?.state == HearBookSession.TaskState.QUEUED -> ChapterState.QUEUED
                                done > 0 -> ChapterState.PARTIAL
                                else -> ChapterState.NONE
                            }

                            ChapterRow(
                                index = c.index + 1,
                                title = catalog.displayTitle(c.index),
                                state = state,
                                done = done,
                                total = total,
                                highlight = textProgress?.first == c.index,
                                playing = playingChapter == c.index,
                                readPercent = chapterPercents.getOrElse(c.index) { 0 },
                                selectMode = selectMode,
                                selected = selected[c.index] == true,
                                highlightQuery = trimmedQuery,
                                onClick = { if (selectMode) onSelect(c.index) else onOpenChapter(c.index) },
                                onLongClick = { if (!selectMode) onLongPressChapter(c.index) },
                            )
                        }
                    }
                }
            }
        }
        } // end: 目录分支（showAnnotations == false）

        // 底部批量条：多选时一定要出现，否则没法退出
        if (tab == 0 && (hearMode || selectMode)) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 3.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!selectMode) {
                        BottomAction("多选", onToggleSelectMode)
                        BottomAction("生成全部未完", onGenerateRest)
                        Spacer(Modifier.weight(1f))
                        BottomAction("停止", onStop)
                    } else {
                        BottomAction("取消", onToggleSelectMode)
                        BottomAction("全选", onToggleSelectAll)
                        Spacer(Modifier.weight(1f))
                        BottomAction("生成选中(${selected.size})", onGenerateSelected, primary = true)
                    }
                }
            }
        }

        footer()
        }
    }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ChapterRow(
    index: Int,
    title: String,
    state: ChapterState,
    done: Int,
    total: Int,
    highlight: Boolean,
    playing: Boolean,
    readPercent: Int,
    selectMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    /** 章名搜索命中词：非空时标出第一处 */
    highlightQuery: String = "",
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(
                when {
                    playing -> MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                    highlight -> MaterialTheme.colorScheme.primary.copy(alpha = 0.04f)
                    else -> Color.Transparent
                }
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 多选时才显示勾选框；平时不显示序号列——章节名里本来就带「第X章」，
        // 再补一列数字变成「111 第111章 …」，又丑又冗余
        if (selectMode) {
            Box(
                Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(
                        if (selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surfaceContainerHighest
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (selected) {
                    Icon(
                        Icons.Rounded.Check, null,
                        Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.onPrimary
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
        }

        Column(Modifier.weight(1f)) {
            Text(
                highlightTitle(
                    title,
                    highlightQuery,
                    SpanStyle(background = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                ),
                style = MaterialTheme.typography.bodyLarge,
                color = if (playing || highlight) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (readPercent > 0) {
                Spacer(Modifier.height(3.dp))
                Text(
                    if (readPercent >= 100) "已读 100%" else "已读 $readPercent%",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (readPercent >= 100) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (state == ChapterState.RUNNING || state == ChapterState.PARTIAL ||
                state == ChapterState.QUEUED
            ) {
                Spacer(Modifier.height(3.dp))
                LinearProgressIndicator(
                    progress = { if (total > 0) done.toFloat() / total else 0f },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                )
            }
        }

        Spacer(Modifier.width(10.dp))
        ChapterBadge(state, done, total)
    }
}

@Composable
internal fun ChapterBadge(state: ChapterState, done: Int, total: Int) {
    val pct = if (total > 0) (done * 100 / total) else 0
    val text: String
    val color: Color
    when (state) {
        ChapterState.DONE -> {
            text = "已完成"; color = MaterialTheme.colorScheme.primary
        }
        ChapterState.RUNNING -> {
            text = "$pct%"; color = MaterialTheme.colorScheme.primary
        }
        ChapterState.QUEUED -> {
            text = "$pct%"; color = MaterialTheme.colorScheme.onSurfaceVariant
        }
        ChapterState.PARTIAL -> {
            text = "$pct%"; color = MaterialTheme.colorScheme.onSurfaceVariant
        }
        ChapterState.FAILED -> {
            text = "失败"; color = MaterialTheme.colorScheme.error
        }
        ChapterState.NONE -> {
            text = ""; color = MaterialTheme.colorScheme.outline
        }
    }
    if (text.isNotEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (state == ChapterState.DONE) {
                Icon(
                    Icons.Rounded.Check, null,
                    Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(3.dp))
            }
            Text(
                text,
                style = MaterialTheme.typography.labelMedium,
                color = color
            )
        }
    }
}

@Composable
internal fun BottomAction(text: String, onClick: () -> Unit, primary: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = if (primary) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    )
}

// =====================================================================
// 阅读
// =====================================================================

