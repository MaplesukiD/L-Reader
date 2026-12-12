package com.github.maplesukid.lreader.core.usecase

import com.github.maplesukid.lreader.core.data.api.ChapterQueries
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.chapter.ChapterSummary

class ObserveChaptersUseCase(
    private val chapters: ChapterQueries,
) {
    suspend operator fun invoke(bookId: BookId): List<ChapterSummary> = chapters.chapters(bookId)
}
