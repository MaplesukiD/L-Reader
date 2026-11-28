package com.github.jing332.tts_server_android.hearbook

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private data class SearchHit(
    val chapter: Int,
    val chapterTitle: String,
    val sentence: Int,
    val snippet: String,
)

/**
 * 书内搜索：逐章读原文、按句匹配，点结果直接跳到那一章那一句。
 * 结果上限 200 条，避免大书把内存打爆。
 */
@Composable
fun HearBookSearchDialog(
    book: BookMeta,
    /** 当前所在章（-1 = 不在章节里） */
    chapter: Int,
    /** 当前章的句子（本章搜索直接用，不读盘） */
    chapterSentences: List<String>,
    onDismiss: () -> Unit,
    onJump: (chapter: Int, sentence: Int) -> Unit,
) {
    val context = LocalContext.current
    val repo = remember { HearBookRepository(context) }

    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var truncated by remember { mutableStateOf(false) }
    // false = 本章（默认，秒出），true = 全书（要读盘）
    var searchAll by remember { mutableStateOf(false) }

    LaunchedEffect(query, searchAll) {
        val q = query.trim()
        if (q.length < 2) {
            hits = emptyList()
            searching = false
            truncated = false
            return@LaunchedEffect
        }
        searching = true
        delay(350)

        val r = withContext(Dispatchers.IO) {
            val out = ArrayList<SearchHit>(64)
            var cut = false

            if (!searchAll) {
                // 本章：内存里直接匹配，零 IO
                if (chapter >= 0) {
                    val title = book.chapters.getOrNull(chapter)?.title ?: ""
                    for ((i, s) in chapterSentences.withIndex()) {
                        if (!s.contains(q, ignoreCase = true)) continue
                        out.add(SearchHit(chapter, title, i, s.take(80)))
                        if (out.size >= 200) {
                            cut = true
                            break
                        }
                    }
                }
                return@withContext out to cut
            }

            for (c in book.chapters) {
                if (out.size >= 200) {
                    cut = true
                    break
                }
                val ch = repo.readChapter(book.id, c.index) ?: continue
                val sentences = TxtParser.splitSentences(ch.content)
                for ((i, s) in sentences.withIndex()) {
                    if (!s.contains(q, ignoreCase = true)) continue
                    out.add(
                        SearchHit(
                            chapter = c.index,
                            chapterTitle = c.title,
                            sentence = i,
                            snippet = s.take(80),
                        )
                    )
                    if (out.size >= 200) {
                        cut = true
                        break
                    }
                }
            }
            out to cut
        }
        hits = r.first
        truncated = r.second
        searching = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (searchAll) "全书搜索" else "本章搜索", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(false to "本章", true to "全书").forEach { (all, label) ->
                        val on = searchAll == all
                        Text(
                            label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (on) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .background(
                                    if (on) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.surfaceContainerHighest,
                                    RoundedCornerShape(10.dp)
                                )
                                .clickable { searchAll = all }
                                .padding(horizontal = 14.dp, vertical = 6.dp)
                        )
                    }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text("输入至少 2 个字") },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                when {
                    searching -> Text(
                        "搜索中…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    query.trim().length >= 2 && hits.isEmpty() -> Text(
                        "没有找到",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    else -> Text(
                        if (truncated) "找到 ${hits.size} 条（只显示前 200 条）" else "找到 ${hits.size} 条",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(6.dp))
                LazyColumn(Modifier.fillMaxWidth().height(320.dp)) {
                    items(hits, key = { "${it.chapter}_${it.sentence}" }) { h ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onJump(h.chapter, h.sentence)
                                    onDismiss()
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "第 ${h.chapter + 1} 章 · ${h.chapterTitle}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    h.snippet,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}

/** 空态占位（搜索无结果时用不到，保留给其它页面） */
@Composable
fun SearchEmptyHint() {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("输入关键词开始搜索", style = MaterialTheme.typography.bodySmall)
    }
}
