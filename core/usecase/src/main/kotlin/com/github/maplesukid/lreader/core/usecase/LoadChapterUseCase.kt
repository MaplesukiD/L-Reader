package com.github.maplesukid.lreader.core.usecase

import com.github.maplesukid.lreader.core.data.api.BookQueries
import com.github.maplesukid.lreader.core.data.api.ChapterQueries
import com.github.maplesukid.lreader.core.data.api.ReplaceRuleStore
import com.github.maplesukid.lreader.core.model.book.BookDetails
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.text.ChapterParser
import com.github.maplesukid.lreader.core.text.ParsedChapter

data class LoadedChapter(
    val book: BookDetails,
    val chapterIndex: Int,
    val title: String,
    val parsed: ParsedChapter,
)

class LoadChapterUseCase(
    private val books: BookQueries,
    private val chapters: ChapterQueries,
    private val rules: ReplaceRuleStore,
) {
    suspend operator fun invoke(bookId: BookId, chapterIndex: Int): LoadedChapter? {
        val book = books.book(bookId) ?: return null
        val document = chapters.document(bookId, chapterIndex) ?: return null
        val parsed = ChapterParser.parse(
            title = document.title,
            content = document.content,
            firstMax = book.summary.firstGroupSize,
            restMax = book.summary.groupSize,
            rules = rules.all(),
        )
        return LoadedChapter(
            book = book,
            chapterIndex = chapterIndex,
            title = document.title,
            parsed = parsed,
        )
    }
}
