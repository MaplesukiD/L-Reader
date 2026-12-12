package com.github.maplesukid.lreader.core.text

/** "第909章第九场" -> "第909章 第九场": one space between number and title. */
fun splitChapterTitle(title: String): String {
    val t = title.trim()
    if (t.isEmpty()) return t
    val m = CHAPTER_NO_PREFIX.find(t) ?: return t
    val name = m.groupValues[2].trim()
    return if (name.isEmpty()) m.groupValues[1] else "${m.groupValues[1]} $name"
}

val CHAPTER_NO_PREFIX =
    Regex("""^(第\s*[0-9一二三四五六七八九十百千万零〇两]+\s*[章回节卷集部篇])\s*(.+)$""")
