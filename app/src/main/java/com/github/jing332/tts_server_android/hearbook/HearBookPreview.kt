package com.github.jing332.tts_server_android.hearbook

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

private val DEMO_SENTENCES = listOf(
    "夜色漫过江面，船夫哼着无人能懂的调子。",
    "李默裹紧了外套，南下的绿皮车晃了三天三夜。",
    "“到了江城，先找个地方住下来。”",
    "他对自己说。这样，故事就开始了！",
    "雨下得很大，屋檐滴水成帘。",
    "他推开客栈的门，问道：今晚还有房吗？",
)

/** 阅读+底部音频条长什么样：上面文章、下面可拖进度条，播到第4句 */
@Preview(name = "阅读+播放条", showBackground = true, showSystemUi = true)
@Composable
private fun HearReaderPreview() {
    MaterialTheme {
        Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("〈 目录", color = MaterialTheme.colorScheme.primary)
                Text("第一章 初入江城", style = MaterialTheme.typography.titleSmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("听书模式开", style = MaterialTheme.typography.bodySmall)
                Switch(checked = true, onCheckedChange = {})
            }
            Text("在播：第4句（点句可跳，拖条可跳）", style = MaterialTheme.typography.bodySmall)
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                itemsIndexed(DEMO_SENTENCES) { i, s ->
                    val selected = i == 3
                    Text(
                        s,
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        style = if (selected) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.fillMaxWidth()
                            .background(
                                if (selected) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surface
                            )
                            .padding(10.dp)
                    )
                }
            }
            Column(
                Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Slider(value = 3f, onValueChange = {}, valueRange = 0f..5f, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {}) { Text("上一句") }
                    Button(onClick = {}) { Text("暂停") }
                    OutlinedButton(onClick = {}) { Text("下一句") }
                    OutlinedButton(onClick = {}) { Text("停止") }
                    Text("4 / 6", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

/** 书架长什么样 */
@Preview(name = "书架", showBackground = true, showSystemUi = true)
@Composable
private fun HearLibraryPreview() {
    MaterialTheme {
        Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {}) { Text("导入txt") }
                Text("共 2 本", style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("听书模式开", style = MaterialTheme.typography.bodySmall)
                Switch(checked = true, onCheckedChange = {})
            }
            OutlinedButton(onClick = {}) { Text("继续：我的长篇 第3章 第5句") }
            listOf("我的长篇" to "听到第3章 · 共120章", "短篇合集" to "未开始").forEach { (name, sub) ->
                Column(Modifier.fillMaxWidth().padding(10.dp)) {
                    Text(name, style = MaterialTheme.typography.titleSmall)
                    Text(sub, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("改名", color = MaterialTheme.colorScheme.primary)
                        Text("删除", color = MaterialTheme.colorScheme.primary)
                        Text("清缓存", color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

/** 章节列表长什么样：✅=已生成秒开 ⏳=后台生成中 ○=没生成 */
@Preview(name = "章节列表", showBackground = true, showSystemUi = true)
@Composable
private fun HearChaptersPreview() {
    MaterialTheme {
        Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("我的长篇", style = MaterialTheme.typography.titleSmall)
            LinearProgressIndicator(progress = { 0.6f }, modifier = Modifier.fillMaxWidth())
            Text("后台预取中 6 / 10 章…", style = MaterialTheme.typography.bodySmall)
            listOf("✅ 第一章 初入江城", "✅ 第二章 夜雨", "⏳ 第三章 渡口", "○ 第四章 雾散", "○ 第五章 归途").forEach {
                Text(it, modifier = Modifier.fillMaxWidth().padding(10.dp))
            }
        }
    }
}
