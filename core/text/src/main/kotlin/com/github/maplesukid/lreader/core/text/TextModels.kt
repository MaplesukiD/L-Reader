package com.github.maplesukid.lreader.core.text

/** One chapter produced by TXT splitting, before it receives a BookId/storage id. */
data class TextChapter(
    val title: String,
    val content: String,
    val volume: String = "",
)

/**
 * Parsed chapter payload used by the reader/listening features.
 *
 * `sentenceStarts` are absolute character offsets inside [source], including
 * whitespace/newlines; they must not be reconstructed by summing sentence lengths.
 */
data class ParsedChapter(
    val title: String,
    val sentences: List<String>,
    val paragraphs: List<IntRange>,
    val groups: List<IntRange>,
    val charOffsets: List<IntArray>,
    val sentenceStarts: IntArray,
    val source: String,
)
