package com.github.maplesukid.lreader.core.usecase

import com.github.maplesukid.lreader.core.data.api.BookQueries
import com.github.maplesukid.lreader.core.data.api.ReplaceRuleStore
import com.github.maplesukid.lreader.core.data.api.SearchHit
import com.github.maplesukid.lreader.core.data.api.SearchStore
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.settings.ReplaceScope
import com.github.maplesukid.lreader.core.text.ReplaceEngine
import com.github.maplesukid.lreader.core.text.ScriptConverter
import com.github.maplesukid.lreader.core.text.TocParser

/**
 * Builds the FTS query in the application layer: replacement rules and script
 * conversion stay in core:text, while core:data only executes MATCH.
 */
class SearchBookUseCase(
    private val books: BookQueries,
    private val rules: ReplaceRuleStore,
    private val search: SearchStore,
) {
    data class Hit(
        val chapterIndex: Int,
        val sentenceIndex: Int,
        val snippet: String,
    )

    suspend fun hits(bookId: BookId, query: String, limit: Int = 80): List<Hit> =
        invoke(bookId, query, limit).map {
            Hit(it.chapterIndex, it.sentenceIndex, it.snippet)
        }

    suspend operator fun invoke(bookId: BookId, query: String, limit: Int = 200): List<SearchHit> {
        val raw = query.trim()
        if (raw.isEmpty()) return emptyList()
        val book = books.book(bookId) ?: return emptyList()
        val ruled = ReplaceEngine.apply(raw, ReplaceScope.INDEX, rules.all())
        val variants = ScriptConverter.queryVariants(ruled, book.summary.script)
        val seen = HashSet<Pair<Int, Int>>()
        val out = ArrayList<SearchHit>()
        for (variant in variants) {
            val match = TocParser.buildFtsQuery(variant) ?: continue
            for (hit in search.search(bookId, match, limit)) {
                if (seen.add(hit.chapterIndex to hit.sentenceIndex)) out.add(hit)
            }
        }
        return out
    }
}
