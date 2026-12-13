package com.github.maplesukid.lreader.hearbook.reader

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily

/** 阅读背景调色板（底色、正文色、辅助文字色） */
internal data class ReadPalette(
    val name: String,
    val bg: Color,
    val text: Color,
    val sub: Color,
)

internal val READ_THEMES = listOf(
    ReadPalette("冰川白", Color(0xFFF8F8F6), Color(0xFF222222), Color(0xFF7B7D82)),
    ReadPalette("暖羊皮", Color(0xFFF3ECD9), Color(0xFF3A3124), Color(0xFF877A66)),
    ReadPalette("水墨夜", Color(0xFF15171A), Color(0xFFC5CAD2), Color(0xFF767C85)),
    ReadPalette("豆沙青", Color(0xFFDCE8D5), Color(0xFF263829), Color(0xFF6B806E)),
    ReadPalette("雾霭灰", Color(0xFFE5E7EA), Color(0xFF2B2E33), Color(0xFF727780)),
)

internal val READ_FONTS = listOf(
    "默认" to FontFamily.Default,
    "衬线" to FontFamily.Serif,
    "等宽" to FontFamily.Monospace,
)
