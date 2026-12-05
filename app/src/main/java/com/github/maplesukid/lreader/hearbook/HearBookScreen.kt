@file:OptIn(kotlinx.coroutines.FlowPreview::class)

package com.github.maplesukid.lreader.hearbook

import android.Manifest
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs



internal val COVER_COLORS = listOf(
    Color(0xFF6D8B74), Color(0xFF9A7B4F), Color(0xFF7A6C9D),
    Color(0xFF4F7C9A), Color(0xFFA6706C), Color(0xFF5F7A6B),
    Color(0xFF8A6D8B), Color(0xFF6B7F8C),
)

internal fun coverColor(name: String): Color =
    COVER_COLORS[abs(name.hashCode()) % COVER_COLORS.size]

// ---------------- 阅读外观 ----------------

internal data class ReadPalette(val name: String, val bg: Color, val text: Color, val sub: Color)

internal val READ_THEMES = listOf(
    ReadPalette("纸白", Color(0xFFFAFAF7), Color(0xFF1F1F1F), Color(0xFF8A8A85)),
    ReadPalette("护眼", Color(0xFFF2E9D8), Color(0xFF3B3326), Color(0xFF8C8271)),
    ReadPalette("夜间", Color(0xFF15171A), Color(0xFFC9CDD4), Color(0xFF767C85)),
)

internal val READ_FONTS = listOf(
    "默认" to FontFamily.Default,
    "衬线" to FontFamily.Serif,
    "等宽" to FontFamily.Monospace,
)

/**
 * 听书/阅读主页（书架 → 目录 → 正文 三级，都在书架 tab 内）
 * - 正文点中间区域 = 呼出抽屉（播放控制 + 阅读设置），长按某句才"从这句播"
 * - 全局开关（听书模式/后台播放/倍速）从 HearBookViewModel 单一来源读，
 *   不在各页面镜像状态，避免设置页改了书架页不跟着变
 * - 目录长按进多选，章节右侧直接显示百分比和完成标记
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HearBookScreen(
    tab: Int = 0,
    onOpenSub: (Int) -> Unit = {},
    onSwitchTab: (Int) -> Unit = {},
    /** 二级页是否打开：打开时音量键交还系统，不再翻页 */
    contentBlocked: Boolean = false,
) {
    val context = LocalContext.current
    // ViewModel 构造即 init（拿 application Context），界面不再手动调一次
    val vm: HearBookViewModel = viewModel()

    val book by vm.book.collectAsState()
    val reader by vm.reader.collectAsState()
    // 单一页面路由：加载/返回/分支都看它，不再拼 book==null/reader==null/openingChapter
    val route by vm.uiState.collectAsState()
    val voiceLabel by vm.voice.collectAsState()
    val status by vm.status.collectAsState()

    val repo = remember { HearBookRepository(context) }
    val progress = remember { HearBookProgress(context) }
    val settings = remember { AppSettings.get(context) }
    val scope = rememberCoroutineScope()

    // 全局开关一律从会话单一来源读，不再每个页面实例各镜像一份
    // （以前设置页改了书架页不跟着变，就是镜像状态导致的）
    val hearMode by vm.hearMode.collectAsState()
    val bgPlay by vm.bgPlay.collectAsState()
    // 书架列表：Room Flow 推送，book 变动自动刷新，不再手写 reload。
    // 必须 remember：在组合里直接调 booksFlow() 每次重组都是新 Flow，订阅重启会重查整张表
    val booksFlow = remember(repo) { repo.booksFlow() }
    val books by booksFlow.collectAsState(initial = emptyList())
    /** 书架「继续第 X 章」：reloadBooks 时一次性预取，别在 item 里查库 */
    var lastReadMap by remember { mutableStateOf<Map<String, Pair<Int, Int>>>(emptyMap()) }
    /** 书架分组过滤：空 = 全部；长按书卡可改分组 */
    var selectedGroup by rememberSaveable { mutableStateOf("") }
    val allGroups = remember(books) {
        books.mapNotNull { it.group.takeIf { g -> g.isNotBlank() } }.distinct().sorted()
    }
    /** 书籍详情页：覆盖层，null = 关闭 */
    var detailBookId by rememberSaveable { mutableStateOf<String?>(null) }
    var toast by remember { mutableStateOf("") }
    /** 正在导入：任务 + (已导入章数, 总章数)，null = 没在导入 */
    var importJob by remember { mutableStateOf<Job?>(null) }
    var importProgress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    // 音色弹窗开关：旋转/进程重建后保持打开，不把用户踢出去
    var showEnginePicker by rememberSaveable { mutableStateOf(false) }
    var selectMode by remember { mutableStateOf(false) }
    val selected = remember { mutableStateMapOf<Int, Boolean>() }
    // 换书/回书架时清掉多选，避免旧选择带到下一本
    LaunchedEffect(book?.id) {
        selectMode = false
        selected.clear()
    }
    // 改名只存书 id + 输入框文字（BookMeta 存不进 saved state，id 就够了）
    var renameBookId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameText by rememberSaveable { mutableStateOf("") }

    // 只刷阅读进度：回目录时「上次读到」和每章百分比不能是旧快照。
    // 一次聚合查全（dao.allTextProgress），不再按书循环 N+1
    fun reloadReads() {
        scope.launch(Dispatchers.IO) {
            val reads = progress.allTextProgress()
            withContext(Dispatchers.Main) { lastReadMap = reads }
        }
    }

    LaunchedEffect(books) { reloadReads() }
    LaunchedEffect(route) {
        if (route is HearBookViewModel.ReaderUiState.Catalog) reloadReads()
    }

    // 切到设置 tab / 离开这本书才停声；正文 ↔ 目录不断播（边听边翻目录）。
    // App 退到后台由 onAppBackgrounded 处理，通知栏继续播。
    // 用上一帧的值判断方向：把 reader 放进 key 的话，"目录 → 正文"那一刻也会 dispose，
    // 此时读到的已经是"正文已打开"，会被误判成离开而立刻暂停。
    var lastTab by remember { mutableStateOf(tab) }
    var lastBookId by remember { mutableStateOf(book?.id) }
    LaunchedEffect(tab, book?.id) {
        val toSettings = tab == 2 && lastTab != 2
        val leftBook = lastBookId != null && book?.id == null
        if (toSettings || leftBook) vm.pause()
        lastTab = tab
        lastBookId = book?.id
    }

    // 回到这个页面时重新扫一遍磁盘，刷新"已生成"标记
    LaunchedEffect(Unit) {
        runCatching { vm.refreshChapters() }
    }

    // 返回键：正文 → 目录 → 书架，不退出 App。
    // 只有书架 tab 实例注册：设置 tab 也存活着同一份会话状态，
    // 不判 tab 的话在设置页按返回会误关正在读的书
    androidx.activity.compose.BackHandler(enabled = tab == 0 && route != HearBookViewModel.ReaderUiState.Shelf) {
        if (route is HearBookViewModel.ReaderUiState.Reading) vm.closeReader()
        else vm.backToShelf()
    }

    val notifPerm = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    var pendingCover by remember { mutableStateOf<BookMeta?>(null) }
    val pickCover = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        val b = pendingCover
        pendingCover = null
        if (uri != null && b != null) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    // 先读尺寸算出采样率，避免把 12MP 原图整个读进内存
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    context.contentResolver.openInputStream(uri)?.use {
                        android.graphics.BitmapFactory.decodeStream(it, null, bounds)
                    }
                    val maxSide = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
                    var sample = 1
                    while (maxSide / sample > 640) sample *= 2

                    val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                    val bmp = context.contentResolver.openInputStream(uri)?.use {
                        android.graphics.BitmapFactory.decodeStream(it, null, opts)
                    }
                    if (bmp != null) {
                        repo.coverFile(b.id).outputStream().use { out ->
                            bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out)
                        }
                        bmp.recycle()
                    }
                }
                withContext(Dispatchers.Main) { reloadReads() }
            }
        }
    }

    /** 导入预览：第一遍只读标题，确认后才写库。取消/关闭对话框直接删临时文件 */
    var importPreview by remember { mutableStateOf<ImportPreview?>(null) }
    var importName by remember { mutableStateOf("") }
    // 规则组：设置里的默认 + 导入对话框可临时切换（切换就重跑第一遍）
    val tocGroups = remember(repo) { repo.tocGroups() }
    val defaultGroupId by settings.tocGroup.collectAsState()
    fun defaultTocGroup(): TxtParser.TocRuleGroup =
        TxtParser.groupById(tocGroups, defaultGroupId)

    fun runPreview(tmp: File, name: String) {
        scope.launch(Dispatchers.IO) {
            try {
                val preview = repo.previewImport(tmp, group = defaultTocGroup())
                withContext(Dispatchers.Main) {
                    importName = name
                    importPreview = preview
                }
            } catch (e: Exception) {
                runCatching { tmp.delete() }
                HearBookLog.error("导入", e.message ?: "未知错误")
                withContext(Dispatchers.Main) { toast = "导入失败：${e.message}" }
            }
        }
    }

    /**
     * 提交一次导入（预览已确认/批量默认）：成功返回 BookMeta，失败抛异常。
     * tmp 无论成败都删；半成品书由 commitImport 自己回滚。
     */
    suspend fun commitOne(
        tmp: File,
        preview: ImportPreview,
        name: String,
        onProgress: (Int, Int) -> Unit,
    ): BookMeta {
        try {
            val meta = repo.commitImport(
                tmp, preview, name, progress.groupSize(),
                onProgress = onProgress,
            )
            HearBookLog.info("导入", "「${meta.name}」${meta.chapters.size} 章")
            return meta
        } finally {
            runCatching { tmp.delete() }
        }
    }

    fun startCommit(tmp: File, preview: ImportPreview, name: String) {
        val job = scope.launch(Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                val meta = commitOne(tmp, preview, name) { done, total ->
                    // 导入进度：大书要好几秒，让用户知道在干嘛、能取消
                    importProgress = done to total
                }
                importJob = null
                importProgress = null
                withContext(Dispatchers.Main) {
                    toast = "已导入「${meta.name}」共 ${meta.chapters.size} 章"
                    reloadReads()
                    vm.openBook(meta.id)
                }
            } catch (e: CancellationException) {
                importJob = null
                importProgress = null
                throw e
            } catch (e: Exception) {
                HearBookLog.error("导入", e.message ?: "未知错误")
                importJob = null
                importProgress = null
                withContext(Dispatchers.Main) { toast = "导入失败：${e.message}" }
            }
        }
        // 先登记再启动：launch 之后才赋值的话，启动瞬间点取消会点空
        importJob = job
        job.start()
    }

    // ---------------- 批量导入：多选 txt，逐本提交 ----------------
    var batchQueue by remember { mutableStateOf(BatchQueue()) }
    var showBatch by remember { mutableStateOf(false) }
    var batchRunning by remember { mutableStateOf(false) }

    fun runBatch(uris: Map<String, Uri>) {
        if (batchRunning || uris.isEmpty()) return
        batchRunning = true
        showBatch = true
        scope.launch(Dispatchers.IO) {
            val q = batchQueue
            var item = q.nextPending()
            while (item != null) {
                val cur = item
                cur.status = BatchQueue.Status.GENERATING
                var tmp: File? = null
                try {
                    tmp = File(context.cacheDir, "import_${System.currentTimeMillis()}.txt")
                    val uri = uris[cur.key] ?: error("文件不存在")
                    context.contentResolver.openInputStream(uri)?.use { ins ->
                        tmp.outputStream().use { ins.copyTo(it) }
                    }
                    val name = bookNameFromUri(context, uri) ?: cur.name
                    val preview = repo.previewImport(tmp, group = defaultTocGroup())
                    val meta = commitOne(tmp, preview, name) { done, total ->
                        cur.done = done
                        cur.total = total
                    }
                    cur.status = BatchQueue.Status.DONE
                    cur.chapters = meta.chapters.size
                } catch (e: CancellationException) {
                    cur.status = BatchQueue.Status.SKIPPED
                    runCatching { tmp?.delete() }
                    break
                } catch (e: Exception) {
                    cur.status = BatchQueue.Status.FAILED
                    cur.error = e.message
                    runCatching { tmp?.delete() }
                    HearBookLog.error("批量导入", "「${cur.name}」失败：${e.message}")
                }
                item = q.nextPending()
            }
            batchRunning = false
            withContext(Dispatchers.Main) {
                val ok = q.doneCount
                val fail = q.failedCount
                toast = "批量导入完成：成功 $ok 本" + if (fail > 0) "，失败 $fail 本" else ""
                reloadReads()
            }
        }
    }

    val pickMultiple = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val q = BatchQueue()
        q.enqueue(uris.mapIndexed { i, u -> u.toString() to (bookNameFromUri(context, u) ?: "未命名${i + 1}") })
        batchQueue = q
        runBatch(uris.associateBy({ it.toString() }, { it }))
    }

    val pickTxt = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            var tmp: File? = null
            try {
                // 旋转导致预览对话框丢失时，tmp 会 orphan 在 cache 里：
                // 没有导入任务在跑就顺手清掉超过 1 小时的（正在进行的导入不受影响）
                if (importJob == null) {
                    val cutoff = System.currentTimeMillis() - 3600_000
                    context.cacheDir.listFiles { f ->
                        f.isFile && f.name.startsWith("import_") && f.lastModified() < cutoff
                    }?.forEach { runCatching { it.delete() } }
                }
                tmp = File(context.cacheDir, "import_${System.currentTimeMillis()}.txt")
                context.contentResolver.openInputStream(uri)?.use { ins ->
                    tmp.outputStream().use { ins.copyTo(it) }
                }
                val name = bookNameFromUri(context, uri) ?: tmp.nameWithoutExtension
                withContext(Dispatchers.Main) { runPreview(tmp, name) }
            } catch (e: Exception) {
                runCatching { tmp?.delete() }
                HearBookLog.error("导入", e.message ?: "未知错误")
                withContext(Dispatchers.Main) { toast = "导入失败：${e.message}" }
            }
        }
    }

    val hint = if (toast.isNotEmpty()) toast else status
    val importing = importProgress
    // 操作提示 2.5 秒后自动消失，不长期挂在顶部
    LaunchedEffect(toast) {
        if (toast.isNotEmpty()) {
            delay(2500)
            toast = ""
        }
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        when (tab) {
            // ---------------- 设置 ----------------
            2 -> HearBookSettingsPane(
                hearMode = hearMode,
                bgPlay = bgPlay,
                onHearMode = { vm.setHearMode(it) },
                onBgPlay = { on ->
                    vm.setBgPlay(on)
                    if (on && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        runCatching { notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS) }
                    }
                },
                onOpenSub = onOpenSub,
            )

            // ---------------- 书架（内部再进目录 / 正文）----------------
            else -> when {
            // 没打开书 = 书架
            book == null -> {
                // 一次性 stat 出所有封面路径，别在 item 里每帧查文件
                val coverPaths = remember(books) {
                    books.associate { b ->
                        b.id to repo.coverFile(b.id).takeIf { it.exists() }?.absolutePath
                    }
                }
                ShelfPane(
                // repo.booksFlow() 已经按 book.lastReadAt DESC 排序，不用再在这里重排
                books = books,
                hint = hint,
                voiceLabel = voiceLabel.label,
                importing = importing,
                onCancelImport = {
                    importJob?.cancel()
                    importJob = null
                    importProgress = null
                    toast = "已取消导入"
                },                onOpen = { b ->
                    toast = ""
                    scope.launch { progress.touchBook(b.id) }
                    // 点书 = 进目录，不再直接跳正文
                    vm.openBook(b.id)
                },
                onContinue = { b ->
                    toast = ""
                    scope.launch { progress.touchBook(b.id) }
                    // 旁边的「继续」= 直接回到上次读到的地方
                    val last = lastReadMap[b.id]
                    if (last != null) {
                        vm.openBookChapter(b.id, last.first)
                    } else {
                        vm.openBook(b.id)
                    }
                },
                lastReadOf = { id -> lastReadMap[id] },
                coverPathOf = { id -> coverPaths[id] },
                onPickCover = { b ->
                    pendingCover = b
                    pickCover.launch("image/*")
                },
                onImport = { pickTxt.launch("text/plain") },
                onImportBatch = { pickMultiple.launch(arrayOf("text/plain")) },
                onSettings = { onSwitchTab(com.github.maplesukid.lreader.compose.PagerDestination.Settings.index) },
                onRename = { b ->
                    renameBookId = b.id
                    renameText = b.name
                },
                onClearAudio = { b ->
                    scope.launch(Dispatchers.IO) {
                        vm.quiesceAudioTasks()
                        repo.clearAudio(b.id)
                        withContext(Dispatchers.Main) {
                            toast = "已清掉「${b.name}」的音频"
                        }
                    }
                },
                onDelete = { b ->
                    scope.launch(Dispatchers.IO) {
                        repo.deleteBook(b.id)
                        progress.clearBook(b.id)
                        withContext(Dispatchers.Main) {
                            reloadReads()
                            toast = "已删除「${b.name}」"
                        }
                    }
                },
                onScriptCycle = { b ->
                    val next = when (b.script) {
                        ScriptConverter.HANS -> ScriptConverter.HANT
                        ScriptConverter.HANT -> ScriptConverter.ORIG
                        else -> ScriptConverter.HANS
                    }
                    scope.launch(Dispatchers.IO) {
                        vm.switchScript(b.id, next)
                        withContext(Dispatchers.Main) {
                            toast = "已切换为${ScriptConverter.label(next)}，旧划线位置可能轻微漂移"
                        }
                    }
                },
                onOpenTab = { b, tab ->
                    vm.pendingChapterTab = tab
                    vm.openBook(b.id)
                },
                onOpenDetail = { b -> detailBookId = b.id },
                groups = allGroups,
                selectedGroup = selectedGroup,
                onSelectGroup = { selectedGroup = it },
                onSetGroup = { b, g ->
                    scope.launch(Dispatchers.IO) {
                        repo.setBookGroup(b.id, g)
                        withContext(Dispatchers.Main) {
                            toast = if (g.isEmpty()) "已移出分组" else "已放入「${g}」"
                        }
                    }
                },
            )

            // 书籍详情页（覆盖层）：信息 + 重新分章 + 导出 txt + 分组/封面/清理/删除
            // 注意：这里仍在 book == null 分支里（subject-less when 不允许分支之间插语句）
            val detailId = detailBookId
            if (detailId != null) {
                BookDetailPane(
                    bookId = detailId,
                    onBack = { detailBookId = null },
                    onOpen = { id ->
                        detailBookId = null
                        vm.openBook(id)
                    },
                    onResplit = { id ->
                        scope.launch(Dispatchers.IO) {
                            vm.quiesceAudioTasks()
                            vm.stopAll()
                            val n = repo.resplitBook(id, defaultTocGroup())
                            vm.clearAudioState()
                            withContext(Dispatchers.Main) {
                                reloadReads()
                                toast = if (n > 0) "已重新分章：共 $n 章（音频与旧进度已清空）" else "重新分章失败"
                            }
                        }
                    },
                    onExportTxt = { id ->
                        scope.launch(Dispatchers.IO) {
                            val f = repo.exportBookTxt(id)
                            withContext(Dispatchers.Main) {
                                if (f == null) {
                                    toast = "导出失败：没有正文"
                                } else {
                                    shareTxt(context, f)
                                    toast = "已生成纯文本，选择应用发送"
                                }
                            }
                        }
                    },
                    onSetGroup = { id, g ->
                        scope.launch(Dispatchers.IO) {
                            repo.setBookGroup(id, g)
                            withContext(Dispatchers.Main) { toast = if (g.isEmpty()) "已移出分组" else "已放入「${g}」" }
                        }
                    },
                    onPickCover = { b -> pendingCover = b; pickCover.launch("image/*") },
                    onClearAudio = { b ->
                        scope.launch(Dispatchers.IO) {
                            vm.quiesceAudioTasks()
                            repo.clearAudio(b.id)
                            withContext(Dispatchers.Main) { toast = "已清掉「${b.name}」的音频" }
                        }
                    },
                    onDelete = { b ->
                        scope.launch(Dispatchers.IO) {
                            repo.deleteBook(b.id)
                            progress.clearBook(b.id)
                            withContext(Dispatchers.Main) {
                                detailBookId = null
                                reloadReads()
                                toast = "已删除「${b.name}」"
                            }
                        }
                    },
                )
            }

            if (showBatch) {
                BatchImportDialog(
                    queue = batchQueue,
                    running = batchRunning,
                    onCancelRest = {
                        batchQueue.cancelRest()
                        toast = "已取消剩余导入"
                    },
                    onDismiss = {
                        if (!batchRunning) {
                            showBatch = false
                            batchQueue = BatchQueue()
                        }
                    },
                )
            }
            }

            // ---------------- 阅读（目录 / 正文）----------------
            else -> when {
            route is HearBookViewModel.ReaderUiState.Loading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        "正在打开…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            reader == null -> {
                val b = book
                if (b == null) ReadingEmptyHint()
                else {
                    val readySet by vm.ready.collectAsState()
                    ChapterPane(
                        book = b,
                        engineLabel = voiceLabel.label,
                        hearMode = hearMode,
                        hint = hint,
                        selectMode = selectMode,
                        selected = selected,
                        textProgress = lastReadMap[b.id],
                        progress = progress,
                        onBack = {
                            if (selectMode) {
                                // 多选时返回 = 退出多选
                                selectMode = false
                                selected.clear()
                            } else {
                                vm.backToShelf()
                                toast = ""
                                reloadReads()
                                onSwitchTab(0)
                            }
                        },
                        onSettings = { onSwitchTab(com.github.maplesukid.lreader.compose.PagerDestination.Settings.index) },
                        onEngineClick = { showEnginePicker = true },
                        onOpenChapter = { ci ->
                            toast = ""
                            vm.open(
                                ci,
                                if (hearMode) HearBookSession.OpenIntent.Listen()
                                else HearBookSession.OpenIntent.Read(),
                            )
                        },
                        onContinue = { ci ->
                            toast = ""
                            vm.open(
                                ci,
                                if (hearMode) HearBookSession.OpenIntent.Listen()
                                else HearBookSession.OpenIntent.Read(),
                            )
                        },
                        onLongPressChapter = { ci ->
                            selectMode = true
                            selected[ci] = true
                        },
                        onToggleSelectMode = {
                            selectMode = !selectMode
                            if (!selectMode) selected.clear()
                        },
                        onToggleSelectAll = {
                            if (selected.size == b.chapters.size) selected.clear()
                            else b.chapters.forEach { selected[it.index] = true }
                        },
                        onSelect = { ci ->
                            if (selected[ci] == true) selected.remove(ci) else selected[ci] = true
                        },
                        onGenerateSelected = {
                            vm.batchChapters(selected.keys.toList())
                            selected.clear()
                            selectMode = false
                        },
                        onGenerateRest = {
                            vm.batchChapters(
                                b.chapters.filter { !readySet.contains(it.index) }.map { it.index }
                            )
                        },
                        onStop = { vm.cancelBatch() },
                    )
                }
            }

            // ---------------- 阅读 ----------------
            else -> {
                val r = reader
                if (r != null) {
                    ReaderPane(
                        reader = r,
                        hearMode = hearMode,
                        bookId = book?.id ?: "",
                        progress = progress,
                        onBack = { vm.closeReader() },
                        onSettings = { },
                        onHearMode = { vm.setHearMode(it) },
                        contentBlocked = contentBlocked,
                    )
                }
            }
            }
            }
        }
    }

    // ---------------- 设置面板 ----------------


    // ---------------- 朗读音色（Melo / Kokoro / 系统语音，多角色）----------------
    if (showEnginePicker) {
        var vs by remember { mutableStateOf(vm.voiceState()) }
        val curModel = com.github.maplesukid.tts.local.TtsModels.byId(vs.first)
        val isSystem = curModel.id == com.github.maplesukid.tts.local.TtsModels.SYSTEM
        // 系统语音列表跟设备走：打开弹窗时拉一次
        var sysVoices by remember(curModel.id) {
            mutableStateOf(emptyList<com.github.maplesukid.tts.local.SystemTtsEngine.SysVoice>())
        }
        LaunchedEffect(curModel.id) {
            if (isSystem) sysVoices = withContext(Dispatchers.IO) { vm.systemVoices() }
        }
        // 统一成 (id, name)：内置走 TtsModels，系统走设备列表
        val voiceOptions: List<Pair<Int, String>> = if (isSystem) {
            sysVoices.map { it.id to it.label }
        } else {
            curModel.voices.map { it.id to it.name }
        }
        AlertDialog(
            onDismissRequest = { showEnginePicker = false },
            title = { Text("朗读音色") },
            text = {
                Column {
                    Text("模型", style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        com.github.maplesukid.tts.local.TtsModels.all.forEach { m ->
                            val on = m.id == curModel.id
                            Text(
                                m.name,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (on) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .background(
                                        if (on) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.surfaceContainerHighest,
                                        RoundedCornerShape(8.dp)
                                    )
                                    .clickable {
                                        val firstVoice = if (m.id == com.github.maplesukid.tts.local.TtsModels.SYSTEM) 0
                                        else m.voices.firstOrNull()?.id ?: 0
                                        vm.setVoice(m.id, firstVoice, -1)
                                        vs = vm.voiceState()
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                    if (isSystem && sysVoices.isEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "这台设备没有可用的系统语音（可在系统设置里下载语音数据）。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Spacer(Modifier.height(14.dp))
                    Text("音色", style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        voiceOptions.forEach { (vid, vname) ->
                            val on = vid == vs.second
                            Text(
                                vname,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (on) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .background(
                                        if (on) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.surfaceContainerHighest,
                                        RoundedCornerShape(8.dp)
                                    )
                                    .clickable {
                                        vm.setVoice(vs.first, vid, vs.third)
                                        vs = vm.voiceState()
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Text("多角色朗读（引号里的对白换声音）", style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val off = vs.third < 0
                        Text(
                            "关闭",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (off) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .background(
                                    if (off) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.surfaceContainerHighest,
                                    RoundedCornerShape(8.dp)
                                )
                                .clickable {
                                    vm.setVoice(vs.first, vs.second, -1)
                                    vs = vm.voiceState()
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                        voiceOptions.forEach { (vid, vname) ->
                            val on = vid == vs.third
                            Text(
                                vname,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (on) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .background(
                                        if (on) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.surfaceContainerHighest,
                                        RoundedCornerShape(8.dp)
                                    )
                                    .clickable {
                                        vm.setVoice(vs.first, vs.second, vid)
                                        vs = vm.voiceState()
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                    if (voiceOptions.size <= 1 && !isSystem) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Melo 只有一个音色，多角色需要切到 Kokoro。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showEnginePicker = false }) { Text("完成") }
            }
        )
    }

    // ---------------- 导入预览 ----------------
    importPreview?.let { preview ->
        HearBookImportDialog(
            preview = preview,
            defaultName = importName,
            groups = tocGroups,
            onEncodingChange = { charset ->
                val tmp = preview.file
                scope.launch(Dispatchers.IO) {
                    try {
                        // 手动指定编码后保持：之后切规则也不再重跑自动探测
                        val again = repo.previewImport(tmp, encoding = charset, group = preview.ruleSet)
                        withContext(Dispatchers.Main) { importPreview = again }
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) { toast = "切换编码失败：${e.message}" }
                    }
                }
            },
            onRulesChange = { group ->
                val tmp = preview.file
                scope.launch(Dispatchers.IO) {
                    try {
                        val again = repo.previewImport(tmp, encoding = preview.encoding, group = group)
                        withContext(Dispatchers.Main) { importPreview = again }
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) { toast = "切换规则失败：${e.message}" }
                    }
                }
            },
            onConfirm = { name ->
                val tmp = preview.file
                importPreview = null
                startCommit(tmp, preview, name)
            },
            onDismiss = {
                runCatching { preview.file.delete() }
                importPreview = null
            },
        )
    }

    // ---------------- 改名 ----------------
    renameBookId?.let { bookId ->
        AlertDialog(
            onDismissRequest = { renameBookId = null },
            title = { Text("改名") },
            text = {
                TextField(value = renameText, onValueChange = { renameText = it }, singleLine = true)
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = renameText.trim()
                    renameBookId = null
                    if (name.isNotEmpty()) {
                        scope.launch(Dispatchers.IO) {
                            repo.renameBook(bookId, name)
                            withContext(Dispatchers.Main) {
                                // 书架列表由 booksFlow 自动推新，这里只刷新会话里的书名
                                vm.refreshBooksOnly()
                            }
                        }
                    }
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { renameBookId = null }) { Text("取消") }
            }
        )
    }
}

// =====================================================================
// 通用组件
// =====================================================================

private fun bookNameFromUri(context: android.content.Context, uri: Uri): String? {
    // SAF 的 lastPathSegment 常常是 msf:1000000123 这类 ID，必须查 DISPLAY_NAME
    runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
            null, null, null,
        )?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val name = c.getString(idx)?.substringBeforeLast('.')?.trim()
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
    }
    val s = uri.lastPathSegment ?: return null
    val name = s.substringAfterLast('/').substringBefore('?')
    if (name.isBlank()) return null
    return name.substringBeforeLast('.').ifBlank { name }
}

