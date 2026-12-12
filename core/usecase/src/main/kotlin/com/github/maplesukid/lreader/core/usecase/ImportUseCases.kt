package com.github.maplesukid.lreader.core.usecase

import com.github.maplesukid.lreader.core.data.api.ImportStore
import com.github.maplesukid.lreader.core.data.api.NewBook
import com.github.maplesukid.lreader.core.data.api.NewChapter
import com.github.maplesukid.lreader.core.data.api.SearchDocument
import com.github.maplesukid.lreader.core.data.api.SearchIndexStore
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.settings.ReplaceRule
import com.github.maplesukid.lreader.core.model.settings.ReplaceScope
import com.github.maplesukid.lreader.core.model.settings.Script
import com.github.maplesukid.lreader.core.model.settings.rulesVersion
import com.github.maplesukid.lreader.core.text.ChapterParser
import com.github.maplesukid.lreader.core.text.ReplaceEngine
import com.github.maplesukid.lreader.core.text.TextChapter
import com.github.maplesukid.lreader.core.text.TocParser
import com.github.maplesukid.lreader.core.text.TocParser.TocRuleGroup
import java.util.UUID

data class ImportPreviewChapter(
    val index: Int,
    val title: String,
    val chars: Int,
    val volume: String = "",
)

data class ImportPreview(
    val bookTitle: String,
    val totalChars: Int,
    val chapters: List<ImportPreviewChapter>,
    val rawChapters: List<TextChapter> = emptyList(),
)

data class ImportOptions(
    val title: String,
    val author: String,
    val script: Script,
    val toc: TocRuleGroup,
    val groupSize: Int,
    val firstGroupSize: Int,
    val replaceRules: List<ReplaceRule>,
    val importedAtEpochMillis: Long,
)

class PreviewImportUseCase {
    operator fun invoke(text: String, toc: TocRuleGroup): ImportPreview {
        val chapters = TocParser.splitChapters(text, toc)
        return ImportPreview(
            bookTitle = chapters.firstOrNull()?.title?.trim().orEmpty(),
            totalChars = chapters.sumOf { it.content.length },
            chapters = chapters.mapIndexed { index, chapter ->
                ImportPreviewChapter(index, chapter.title, chapter.content.length, chapter.volume)
            },
            rawChapters = chapters,
        )
    }
}

class CommitImportUseCase(
    private val importStore: ImportStore,
    private val searchIndex: SearchIndexStore,
) {
    suspend operator fun invoke(text: String, options: ImportOptions): BookId =
        commitChapters(TocParser.splitChapters(text, options.toc), options)

    suspend fun commitChapters(chapters: List<TextChapter>, options: ImportOptions): BookId {
        val bookId = BookId(UUID.randomUUID().toString())
        val newChapters = chapters.mapIndexed { index, chapter ->
            val parsed = ChapterParser.parse(
                title = chapter.title,
                content = chapter.content,
                firstMax = options.firstGroupSize,
                restMax = options.groupSize,
                rules = options.replaceRules,
            )
            NewChapter(
                index = index,
                title = chapter.title,
                content = chapter.content,
                plannedGroups = parsed.groups.size,
                volume = chapter.volume,
            )
        }
        importStore.commit(
            NewBook(
                id = bookId,
                title = options.title.ifBlank { chapters.firstOrNull()?.title.orEmpty() },
                author = options.author,
                script = options.script,
                groupSize = options.groupSize,
                firstGroupSize = options.firstGroupSize,
                ftsRulesVersion = rulesVersion(options.replaceRules),
                importedAtEpochMillis = options.importedAtEpochMillis,
            ),
            newChapters,
        )
        searchIndex.replace(bookId, buildSearchDocuments(chapters, options.replaceRules))
        importStore.publish(bookId)
        return bookId
    }

    private fun buildSearchDocuments(
        chapters: List<com.github.maplesukid.lreader.core.text.TextChapter>,
        rules: List<ReplaceRule>,
    ): List<SearchDocument> = buildList {
        chapters.forEachIndexed { index, chapter ->
            val title = ReplaceEngine.apply(chapter.title, ReplaceScope.INDEX, rules)
            val content = ReplaceEngine.apply(chapter.content, ReplaceScope.INDEX, rules)
            add(
                SearchDocument(
                    chapterIndex = index,
                    sentenceIndex = -1,
                    matchText = TocParser.spaceForFts(title),
                    rawText = title,
                )
            )
            TocParser.splitSentences(content).forEachIndexed { sentence, text ->
                add(
                    SearchDocument(
                        chapterIndex = index,
                        sentenceIndex = sentence,
                        matchText = TocParser.spaceForFts(text),
                        rawText = text,
                    )
                )
            }
        }
    }
}
