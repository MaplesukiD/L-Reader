package com.github.maplesukid.lreader.hearbook.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import com.github.maplesukid.lreader.hearbook.audio.AudioCodec
import com.github.maplesukid.lreader.hearbook.data.ChapterCatalog
import com.github.maplesukid.lreader.hearbook.data.HearBookRepository
import com.github.maplesukid.lreader.hearbook.session.HearBookSession
import com.github.maplesukid.lreader.hearbook.session.HearBookViewModel

// =====================================================================
// 生成队列
// =====================================================================

@Composable
fun HearBookQueueScreen() {
    val vm: HearBookViewModel = viewModel()
    val tasks by vm.tasks.collectAsState()
    val book by vm.book.collectAsState()
    val catalog = remember(book?.id, book?.chapters?.size, book?.script) {
        book?.let(ChapterCatalog::forBook)
    }

    Column(Modifier.fillMaxSize()) {
        if (tasks.isEmpty()) {
            EmptyLine("当前没有生成任务")
        } else {
            LazyColumn(contentPadding = PaddingValues(top = 8.dp, bottom = 84.dp)) {
                items(tasks.entries.sortedBy { it.key }.toList(), key = { it.key }) { e ->
                    val t = e.value
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            catalog?.displayTitle(e.key) ?: "第 ${e.key + 1} 章",
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            when (t.state) {
                                HearBookSession.TaskState.QUEUED -> "排队中"
                                HearBookSession.TaskState.RUNNING -> "生成中"
                                HearBookSession.TaskState.READY -> "已完成"
                                HearBookSession.TaskState.FAILED -> "失败：${t.error ?: ""}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = when (t.state) {
                                HearBookSession.TaskState.FAILED -> MaterialTheme.colorScheme.error
                                HearBookSession.TaskState.READY -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    HorizontalDivider(
                        Modifier.padding(horizontal = 20.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                    )
                }
            }
        }
    }
}

// =====================================================================
// 章节音频管理（直接扫磁盘，不依赖"当前打开的书"）
// =====================================================================

private data class AudioItem(
    val bookId: String,
    val bookName: String,
    val chapter: Int,
    val title: String,
    val count: Int,
    val bytes: Long,
)

private fun fmtSize(b: Long): String =
    if (b <= 0) "0 MB" else String.format(java.util.Locale.ROOT, "%.1f MB", b / 1024f / 1024f)

/** 扫描缓存：音频没变动（audioGeneration 没变）就直接复用，避免每次进页面遍历上万文件 */
private var audioCacheGen = -1
private var audioCacheList: List<AudioItem> = emptyList()

/** 扫描所有书的音频目录，返回磁盘上真实存在的每一章 */
private suspend fun scanAllAudio(repo: HearBookRepository): List<AudioItem> {
    val gen = HearBookRepository.audioGeneration
    if (gen == audioCacheGen) return audioCacheList

    val out = mutableListOf<AudioItem>()
    for (m in repo.books()) {
        val bookDir = repo.bookDir(m.id)
        val dirs = bookDir.listFiles() ?: continue
        var catalog: ChapterCatalog? = null
        var catalogLoaded = false
        for (d in dirs) {
            if (!d.isDirectory || !d.name.startsWith("a")) continue
            val ch = d.name.removePrefix("a").toIntOrNull() ?: continue
            // 只统计分桶内的文件：桶外散文件是旧版本遗留，等池淘汰/清缓存时整章删掉
            val files = repo.bucketAudioFiles(m.id, ch)
            if (files.isEmpty()) continue
            if (!catalogLoaded) {
                catalogLoaded = true
                catalog = repo.readMeta(m.id)?.let(ChapterCatalog::forBook)
            }
            val resolvedTitle = catalog?.displayTitle(ch)
                ?: repo.chapterTitle(m.id, ch)?.let { raw ->
                    val cleaned = ChapterCatalog.cleanTitle(raw)
                    if (cleaned.isEmpty()) "第 ${ch + 1} 章" else "第 ${ch + 1} 章 $cleaned"
                }
                ?: "第 ${ch + 1} 章"
            out.add(
                AudioItem(
                    bookId = m.id,
                    bookName = m.name,
                    chapter = ch,
                    title = resolvedTitle,
                    count = files.size,
                    bytes = files.sumOf { it.length() },
                )
            )
        }
    }
    val sorted = out.sortedWith(compareBy({ it.bookName }, { it.chapter }))
    audioCacheList = sorted
    audioCacheGen = gen
    return sorted
}

@Composable
fun HearBookAudioScreen() {
    val vm: HearBookViewModel = viewModel()
    val context = LocalContext.current
    val repo = remember { HearBookRepository(context) }
    val scope = rememberCoroutineScope()

    var audios by remember { mutableStateOf<List<AudioItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var busyChapter by remember { mutableStateOf(-1) }
    var tip by remember { mutableStateOf("") }
    var confirmClearAll by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<AudioItem?>(null) }

    fun reload() {
        scope.launch {
            loading = true
            audios = withContext(Dispatchers.IO) { scanAllAudio(repo) }
            loading = false
        }
    }

    LaunchedEffect(Unit) { reload() }

    // 操作提示 4 秒后自动消失，不长期挂在页面顶部
    LaunchedEffect(tip) {
        if (tip.isNotEmpty()) {
            delay(4000)
            tip = ""
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (loading) "正在扫描…"
                else "共 ${audios.size} 章音频，占用 ${fmtSize(audios.sumOf { it.bytes })}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            Text(
                "刷新",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable { reload() }
            )
            Spacer(Modifier.width(16.dp))
            Text(
                "清空全部",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.clickable { confirmClearAll = true }
            )
        }

        if (confirmClearAll) {
            HearConfirmDialog(
                title = "清空全部音频？",
                message = "所有书的已生成音频都会被删除（共 ${audios.size} 章，占用 ${fmtSize(audios.sumOf { it.bytes })}），书和进度保留。",
                confirmText = "清空",
                onConfirm = {
                    confirmClearAll = false
                    scope.launch {
                        vm.quiesceAudioTasks()
                        withContext(Dispatchers.IO) { repo.clearAllAudio() }
                        vm.clearAudioState()
                        reload()
                        tip = "已清空所有音频"
                    }
                },
                onDismiss = { confirmClearAll = false }
            )
        }

        if (tip.isNotEmpty()) {
            Text(
                tip,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
            )
        }

        if (!loading && audios.isEmpty()) {
            EmptyLine("还没有任何音频。\n在目录里点生成，或直接点播放边生成边听。")
        } else {
            LazyColumn {
                items(audios, key = { "${it.bookId}_${it.chapter}" }) { item ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
                        Text(
                            item.bookName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1
                        )
                        Spacer(Modifier.height(2.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                item.title,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                            )
                            Text(
                                "${item.count} 段 / ${fmtSize(item.bytes)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Text(
                                "播放",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable {
                                    vm.playBookChapter(item.bookId, item.chapter)
                                    tip = "开始播放《${item.bookName}》${item.title}"
                                }
                            )
                            Text(
                                "删除",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.clickable { pendingDelete = item }
                            )
                            Text(
                                if (busyChapter == item.chapter) "导出中…" else "导出并分享",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable {
                                    if (busyChapter >= 0) return@clickable
                                    busyChapter = item.chapter
                                    tip = "正在合并…"
                                    scope.launch {
                                        val r = withContext(Dispatchers.IO) {
                                            exportChapterAudio(
                                                context, repo, item.bookId, item.chapter,
                                                "${item.bookName}_第${item.chapter + 1}章_${item.title}"
                                            )
                                        }
                                        busyChapter = -1
                                        if (r == null) {
                                            tip = "导出失败：没有可用的音频文件"
                                        } else {
                                            tip = "已导出 ${r.name}（${fmtSize(r.bytes)}），选择应用发送即可"
                                            shareAudio(context, FileProvider.getUriForFile(
                                                context,
                                                "${context.packageName}.fileprovider",
                                                r.file
                                            ))
                                        }
                                    }
                                }
                            )
                        }
                    }
                    HorizontalDivider(
                        Modifier.padding(horizontal = 20.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                    )
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }

        val del = pendingDelete
        if (del != null) {
            HearConfirmDialog(
                title = "删除这一章音频？",
                message = "《${del.bookName}》${del.title}（${fmtSize(del.bytes)}）将被删除，下次听会重新生成。",
                confirmText = "删除",
                onConfirm = {
                    pendingDelete = null
                    scope.launch {
                        vm.quiesceAudioTasks()
                        withContext(Dispatchers.IO) {
                            repo.clearChapterAudio(del.bookId, del.chapter)
                        }
                        vm.clearAudioState()
                        reload()
                        tip = "已删除《${del.bookName}》${del.title} 音频"
                    }
                },
                onDismiss = { pendingDelete = null }
            )
        }
    }
}

@Composable
private fun EmptyLine(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 24.dp)
    )
}

// =====================================================================
// WAV 合并导出（只写到 App 内部 cache，不碰公共目录）
// =====================================================================

data class ExportedAudio(val file: File, val name: String, val bytes: Long)

private fun le32(b: ByteArray, off: Int): Int =
    (b[off].toInt() and 0xff) or
            ((b[off + 1].toInt() and 0xff) shl 8) or
            ((b[off + 2].toInt() and 0xff) shl 16) or
            ((b[off + 3].toInt() and 0xff) shl 24)

private fun writeLe32(b: ByteArray, off: Int, v: Int) {
    b[off] = (v and 0xff).toByte()
    b[off + 1] = ((v shr 8) and 0xff).toByte()
    b[off + 2] = ((v shr 16) and 0xff).toByte()
    b[off + 3] = ((v shr 24) and 0xff).toByte()
}

/** 找到 wav 里 data 块起点和长度 */
private fun dataChunk(b: ByteArray): Pair<Int, Int>? {
    if (b.size < 44) return null
    if (!(b[0] == 'R'.code.toByte() && b[1] == 'I'.code.toByte() &&
                b[2] == 'F'.code.toByte() && b[3] == 'F'.code.toByte())
    ) return null
    var i = 12
    while (i + 8 <= b.size) {
        val id = String(b, i, 4, Charsets.US_ASCII)
        val size = le32(b, i + 4)
        if (id == "data") {
            val start = i + 8
            val len = if (size > 0 && start + size <= b.size) size else b.size - start
            return start to len
        }
        if (size <= 0) break
        i += 8 + size + (size and 1)
    }
    return null
}

/**
 * 把一章的所有分段音频拼成整章音频（`.m4a` 或历史 `.wav`），写在 App 内的临时目录，导出后立即可以分享。
 * 不写公共目录：卸载 App 不留垃圾，也不会被系统媒体库收录。
 */
fun exportChapterAudio(
    ctx: Context,
    repo: HearBookRepository,
    bookId: String,
    chapter: Int,
    fileName: String,
): ExportedAudio? = runCatching {
    // 只导出最近用过的桶（当前音色/引擎）：多桶混拼是不同声音的乱烩
    val bucket = repo.newestBucket(bookId, chapter) ?: return null
    val rawFiles = repo.bucketDir(bookId, chapter, bucket).listFiles()
        ?.filter {
            it.isFile &&
                (it.extension.equals("m4a", ignoreCase = true) || it.extension.equals("wav", ignoreCase = true)) &&
                AudioCodec.isReadable(it) &&
                it.nameWithoutExtension.toIntOrNull() != null
        }
        ?: return null
    val files = rawFiles
        .groupBy { it.nameWithoutExtension.toInt() }
        .toSortedMap()
        .values
        .map { list ->
            list.firstOrNull { it.extension.equals("m4a", ignoreCase = true) } ?: list.first()
        }
    if (files.isEmpty()) return null

    val outDir = File(ctx.cacheDir, "export").apply { if (!exists()) mkdirs() }
    // 只保留一份，避免 cache 里越堆越多
    outDir.listFiles()?.forEach { it.delete() }

    val safeName = fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(60)
    val m4aFiles = files.filter { it.extension.equals("m4a", ignoreCase = true) }
    if (m4aFiles.size == files.size) {
        val out = File(outDir, "$safeName.m4a")
        if (AudioCodec.concatM4a(m4aFiles, out)) {
            return ExportedAudio(out, out.name, out.length())
        }
    }

    val wavFiles = files.filter { it.extension.equals("wav", ignoreCase = true) }
    if (wavFiles.isEmpty()) return null
    val firstBytes = wavFiles.first().readBytes()
    val firstChunk = dataChunk(firstBytes) ?: return null
    val header = firstBytes.copyOfRange(0, firstChunk.first)
    val out = File(outDir, "$safeName.wav")

    val raf = RandomAccessFile(out, "rw")
    raf.setLength(0)
    raf.write(header)
    var dataLen = 0L
    try {
        for (f in wavFiles) {
            val bytes = f.readBytes()
            val chunk = dataChunk(bytes) ?: continue
            raf.write(bytes, chunk.first, chunk.second)
            dataLen += chunk.second
        }
        val h = header.copyOf()
        writeLe32(h, 4, (36 + dataLen).toInt())
        writeLe32(h, 40, dataLen.toInt())
        raf.seek(0)
        raf.write(h)
    } finally {
        raf.close()
    }
    if (dataLen <= 0) null else ExportedAudio(out, out.name, dataLen)
}.getOrNull()

/** 分享纯文本（书籍详情页导出用方法和导出音频同一套 FileProvider） */
fun shareTxt(ctx: Context, file: File) {
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    ctx.startActivity(Intent.createChooser(intent, "分享纯文本").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** 分享导出音频 */
fun shareAudio(ctx: Context, uri: Uri) {
    runCatching {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "audio/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(
            Intent.createChooser(send, "分享音频").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    }
}
