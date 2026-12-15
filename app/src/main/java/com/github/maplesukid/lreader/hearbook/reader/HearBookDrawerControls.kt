package com.github.maplesukid.lreader.hearbook.reader

import com.github.maplesukid.lreader.hearbook.data.AppSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import com.github.maplesukid.lreader.hearbook.data.ChapterCatalog
import com.github.maplesukid.lreader.hearbook.data.ReadingProgress


@Composable
internal fun OpacitySliderRow(
    label: String,
    value: Int,
    min: Int,
    max: Int,
    onChange: (Int) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(10.dp))
        Slider(
            value = value / 100f,
            onValueChange = { f -> onChange((f * 100f).roundToInt().coerceIn(min, max)) },
            valueRange = (min / 100f)..(max / 100f),
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            "$value%",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun NumericInputRow(
    label: String,
    value: Int,
    min: Int,
    max: Int,
    step: Int,
    unit: String,
    onCommit: (Int) -> Unit,
) {
    var raw by remember(value) { mutableStateOf(value.toString()) }
    val focusManager = LocalFocusManager.current
    val parsed = raw.toIntOrNull()
    val isValid = parsed != null && parsed in min..max

    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(
                "$min–$max $unit",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FilledTonalIconButton(
            onClick = {
                focusManager.clearFocus()
                onCommit((value - step).coerceIn(min, max))
            },
            enabled = value > min,
            modifier = Modifier.size(34.dp),
        ) {
            Icon(Icons.Rounded.Remove, contentDescription = "减小$label", modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .width(64.dp)
                .height(34.dp)
                .border(
                    width = 1.dp,
                    color = if (isValid || raw.isEmpty()) MaterialTheme.colorScheme.outline
                    else MaterialTheme.colorScheme.error,
                    shape = RoundedCornerShape(8.dp),
                )
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            BasicTextField(
                value = raw,
                onValueChange = { next ->
                    // 仅接受整数数字输入；非法或越界字符不入参
                    if (next.isEmpty() || (next.length <= 3 && next.all { it.isDigit() })) {
                        raw = next
                        val n = next.toIntOrNull()
                        if (n != null && n in min..max) {
                            onCommit(n)
                        }
                    }
                },
                singleLine = true,
                textStyle = TextStyle(
                    color = if (isValid || raw.isEmpty()) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.error,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        val n = raw.toIntOrNull()
                        if (n != null && n in min..max) onCommit(n) else raw = value.toString()
                        focusManager.clearFocus()
                    }
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { st ->
                        if (!st.isFocused) {
                            val n = raw.toIntOrNull()
                            if (n == null || n !in min..max) raw = value.toString()
                        }
                    },
            )
        }
        Spacer(Modifier.width(8.dp))
        FilledTonalIconButton(
            onClick = {
                focusManager.clearFocus()
                onCommit((value + step).coerceIn(min, max))
            },
            enabled = value < max,
            modifier = Modifier.size(34.dp),
        ) {
            Icon(Icons.Rounded.Add, contentDescription = "增大$label", modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
internal fun DrawerSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/**
 * 唯一全书阅读进度条 + 上/下一章切换按钮。
 * 拖动期间仅在本组件内部更新临时预览位置，松手再触发外部跳转与章节重算，
 * 避免拖滑时每像素重组整页阅读界面。
 */
@Composable
internal fun ReaderProgressBar(
    chapter: Int = 0,
    chapterTitles: List<String> = emptyList(),
    chapterChars: List<Int> = emptyList(),
    /** 调用方传进来的规范目录；不传则按原始标题兜底 */
    catalog: ChapterCatalog? = null,
    bookFraction: Float,
    onBookScrubEnd: (Float) -> Unit,
    onPrevChapter: () -> Unit = {},
    onNextChapter: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var localScrub by remember { mutableStateOf<Float?>(null) }
    val frac = (localScrub ?: bookFraction).coerceIn(0f, 1f)
    val curTitle = catalog?.displayTitle(chapter)
        ?: chapterTitles.getOrNull(chapter)?.let(::splitChapterTitle)
        ?: "第 ${chapter + 1} 章"
    val scrubLabel = localScrub?.let { f ->
        if (chapterChars.isNotEmpty()) {
            val (ch, _) = ReadingProgress.locateBookPosition(chapterChars, f)
            catalog?.displayTitle(ch)
                ?: ("第${ch + 1}章 " + chapterTitles.getOrNull(ch)?.let(::splitChapterTitle)?.take(10).orEmpty())
        } else {
            "全书 ${(f * 100f).roundToInt()}%"
        }
    }
    val labelText = scrubLabel ?: curTitle
    val pctText = "${(frac * 100f).roundToInt()}%"

    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = labelText,
                style = MaterialTheme.typography.labelMedium,
                color = if (scrubLabel != null) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = pctText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onPrevChapter,
                enabled = chapter > 0,
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                    contentDescription = "上一章",
                )
            }
            Slider(
                value = frac,
                onValueChange = { localScrub = it },
                onValueChangeFinished = {
                    val f = localScrub
                    localScrub = null
                    if (f != null) onBookScrubEnd(f)
                },
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onNextChapter,
                enabled = chapterTitles.isEmpty() || chapter + 1 < chapterTitles.size,
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = "下一章",
                )
            }
        }
    }
}

/** 页脚：左下 页码/总页数，右下 时间 + 电量图形 */
@Composable
fun ReaderFooter(pageText: String, color: Color) {
    val ctx = LocalContext.current
    var now by remember { mutableStateOf("") }
    var level by remember { mutableStateOf(1f) }

    LaunchedEffect(Unit) {
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (true) {
            now = fmt.format(Date())
            delay(20_000)
        }
    }
    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                val l = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val s = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
                if (l >= 0 && s > 0) level = l.toFloat() / s
            }
        }
        runCatching {
            ctx.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }
        onDispose { runCatching { ctx.unregisterReceiver(receiver) } }
    }

    val tint = color.copy(alpha = 0.45f)
    Row(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 22.dp, end = 22.dp, top = 2.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(pageText, fontSize = 11.sp, color = tint)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(now, fontSize = 11.sp, color = tint)
            Spacer(Modifier.width(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .width(13.dp)
                        .height(7.dp)
                        .border(1.dp, tint, RoundedCornerShape(2.dp))
                        .padding(1.dp)
                ) {
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(level.coerceIn(0f, 1f))
                            .background(tint, RoundedCornerShape(1.dp))
                    )
                }
                Box(
                    Modifier
                        .width(1.5.dp)
                        .height(3.dp)
                        .background(tint, RoundedCornerShape(1.dp))
                )
            }
        }
    }
}

