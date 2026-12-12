package com.github.maplesukid.lreader.core.text

import com.github.maplesukid.lreader.core.model.settings.ReplaceRule
import com.github.maplesukid.lreader.core.model.settings.ReplaceScope

/**
 * Single entry point for sentence/paragraph/group parsing.
 *
 * Display, playback and audio synthesis must all use this result so their group
 * boundaries cannot drift apart.
 */
object ChapterParser {

    /** Character offset -> sentence index: binary search for the last start <= offset. */
    fun sentenceIndexAt(starts: IntArray, offset: Int): Int {
        if (starts.isEmpty()) return 0
        var lo = 0
        var hi = starts.size - 1
        var ans = 0
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (starts[mid] <= offset) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return ans
    }

    fun parse(
        title: String = "",
        content: String,
        firstMax: Int,
        restMax: Int,
        rules: List<ReplaceRule> = emptyList(),
    ): ParsedChapter {
        val rt = ReplaceEngine.apply(title, ReplaceScope.DISPLAY, rules)
        val rc = ReplaceEngine.apply(content, ReplaceScope.DISPLAY, rules)
        val (sents, paras) = TocParser.splitByParagraph(rc)
        val groups = TocParser.groupSentencesAdaptive(sents, firstMax, restMax)

        // Absolute sentence starts include separators; summing sentence lengths is wrong.
        val starts = IntArray(sents.size)
        var pos = 0
        for (i in sents.indices) {
            val at = rc.indexOf(sents[i], pos)
            if (at < 0) {
                starts[i] = pos.coerceIn(0, rc.length)
            } else {
                starts[i] = at
                pos = at + sents[i].length
            }
        }

        val offs = groups.map { g ->
            val n = g.last - g.first + 1
            IntArray(n + 1).also { arr ->
                for (k in 0 until n) {
                    arr[k + 1] = arr[k] + (sents.getOrNull(g.first + k)?.length ?: 0)
                }
            }
        }

        return ParsedChapter(
            title = rt,
            sentences = sents,
            paragraphs = paras,
            groups = groups,
            charOffsets = offs,
            sentenceStarts = starts,
            source = rc,
        )
    }
}
