package com.github.maplesukid.lreader.hearbook.ui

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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import com.github.maplesukid.lreader.hearbook.data.BookMeta
import com.github.maplesukid.lreader.hearbook.data.ChapterCatalog
import com.github.maplesukid.lreader.hearbook.data.HearBookRepository
import com.github.maplesukid.lreader.hearbook.data.ScriptConverter

private data class SearchHit(
    val chapter: Int,
    val chapterTitle: String,
    val sentence: Int,
    val snippet: String,
)

/**
 * 书内搜索：点结果直接跳到那一章那一句，结果上限 200 条。
 *
 * 本章走内存（当前章句子直接匹配，零 IO）；
 * 全书走 FTS 倒排索引（毫秒级，不再逐章读盘 + 分句）。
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

    // 搜索框与本章/全书切换跨旋转保留；结果列表重算即可，不保存
    var query by rememberSaveable { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var truncated by remember { mutableStateOf(false) }
    // false = 本章（默认，秒出），true = 全书（走 FTS 索引，不建全量索引） */
    var searchAll by rememberSaveable { mutableStateOf(false) }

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
                // 本章：内存里直接匹配，零 IO。正文已按当前简繁转换过，
                // 查询词也转一份再比，用户用哪种写法输入都能命中。
                val qDisplay = ScriptConverter.convert(q, book.script)
                if (chapter >= 0) {
                    val title = book.chapters.getOrNull(chapter)?.title ?: ""
                    for ((i, s) in chapterSentences.withIndex()) {
                        if (!s.contains(q, ignoreCase = true) &&
                            (qDisplay == q || !s.contains(qDisplay, ignoreCase = true))
                        ) continue
                        out.add(SearchHit(chapter, title, i, s.take(80)))
                        if (out.size >= 200) {
                            cut = true
                            break
                        }
                    }
                }
                return@withContext out to cut
            }

            // 全书：走 FTS 倒排索引（毫秒级），不再逐章读盘。
            // 索引是按句建的，直接给出 (章, 句)；snippet 是命中那句的原文。
            // 索引建在原文上，repo 内部已用原文/转换两种写法各查一遍。
            val catalog = ChapterCatalog.forBook(book)
            // FTS 的多字查询是 "字 AND 字"，同句出现但不挨着也会命中；
            // snippet 就是整句原文，这里做一次精确包含过滤（两种脚本写法都认）
            val queryVariants = ScriptConverter.queryVariants(q, book.script)
            for (hit in repo.searchFts(book.id, q, 200)) {
                coroutineContext.ensureActive()
                if (queryVariants.none { hit.snippet.contains(it, ignoreCase = true) }) continue
                out.add(
                    SearchHit(
                        chapter = hit.chapter,
                        chapterTitle = catalog.displayTitle(hit.chapter),
                        sentence = hit.sentence,
                        snippet = ScriptConverter.convert(hit.snippet.take(80), book.script),
                    )
                )
            }
            if (out.size >= 200) cut = true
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
                                    h.chapterTitle,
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
