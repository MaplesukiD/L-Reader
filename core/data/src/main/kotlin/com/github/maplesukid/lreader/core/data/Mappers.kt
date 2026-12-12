package com.github.maplesukid.lreader.core.data

import com.github.maplesukid.lreader.core.database.entity.AnnotationEntity
import com.github.maplesukid.lreader.core.database.entity.AudioProgressEntity
import com.github.maplesukid.lreader.core.database.entity.BookEntity
import com.github.maplesukid.lreader.core.database.entity.BookmarkEntity
import com.github.maplesukid.lreader.core.database.entity.ChapterEntity
import com.github.maplesukid.lreader.core.database.entity.ChapterIndexRow
import com.github.maplesukid.lreader.core.database.entity.ProgressEntity
import com.github.maplesukid.lreader.core.database.entity.ReplaceRuleEntity
import com.github.maplesukid.lreader.core.model.annotation.Annotation
import com.github.maplesukid.lreader.core.model.annotation.Bookmark
import com.github.maplesukid.lreader.core.model.annotation.TextRange
import com.github.maplesukid.lreader.core.model.book.BookDetails
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.book.BookSummary
import com.github.maplesukid.lreader.core.model.chapter.ChapterDocument
import com.github.maplesukid.lreader.core.model.chapter.ChapterSummary
import com.github.maplesukid.lreader.core.model.progress.ListeningPosition
import com.github.maplesukid.lreader.core.model.progress.ReadingPosition
import com.github.maplesukid.lreader.core.model.settings.ReplaceRule
import com.github.maplesukid.lreader.core.model.settings.ReplaceScope
import com.github.maplesukid.lreader.core.model.settings.Script

internal fun BookEntity.toSummary(): BookSummary = BookSummary(
    id = BookId(id),
    title = title,
    author = author,
    chapterCount = chapterCount,
    totalChars = totalChars,
    lastReadAtEpochMillis = lastReadAt,
    group = group,
    script = Script.fromWire(script),
    hasCover = hasCover,
    groupSize = groupSize,
    firstGroupSize = firstGroupSize,
)

internal fun BookEntity.toDetails(): BookDetails = BookDetails(
    summary = toSummary(),
    importedAtEpochMillis = importedAt,
)

internal fun ChapterIndexRow.toSummary(): ChapterSummary = ChapterSummary(
    index = idx,
    title = title,
    chars = chars,
    plannedGroups = plannedGroups,
    volume = volume,
)

internal fun ChapterEntity.toDocument(bookId: BookId, script: Script): ChapterDocument =
    ChapterDocument(
        bookId = bookId,
        index = idx,
        title = title,
        content = content,
        script = script,
    )

internal fun ProgressEntity.toReadingPosition(): ReadingPosition = ReadingPosition(
    bookId = BookId(bookId),
    chapterIndex = chapterIndex,
    charOffset = charOffset,
)

internal fun AudioProgressEntity.toListeningPosition(): ListeningPosition = ListeningPosition(
    bookId = BookId(bookId),
    chapterIndex = chapter,
    groupIndex = groupIndex,
)

internal fun AnnotationEntity.toModel(): Annotation = Annotation(
    id = id,
    range = TextRange(
        chapterIndex = chapterIndex,
        startSentence = startSentence,
        startChar = startChar,
        endSentence = endSentence,
        endChar = endChar,
    ),
    text = text,
    style = style,
    note = note,
    createdAtEpochMillis = createdAt,
)

internal fun Annotation.toEntity(bookId: BookId): AnnotationEntity = AnnotationEntity(
    id = id,
    bookId = bookId.value,
    chapterIndex = range.chapterIndex,
    startSentence = range.startSentence,
    startChar = range.startChar,
    endSentence = range.endSentence,
    endChar = range.endChar,
    text = text,
    style = style,
    createdAt = createdAtEpochMillis,
    note = note,
)

internal fun BookmarkEntity.toModel(): Bookmark = Bookmark(
    id = id,
    chapterIndex = chapter,
    charOffset = charOffset,
    snippet = snippet,
    createdAtEpochMillis = createdAt,
)

internal fun Bookmark.toEntity(bookId: BookId): BookmarkEntity = BookmarkEntity(
    id = id,
    bookId = bookId.value,
    chapter = chapterIndex,
    charOffset = charOffset,
    snippet = snippet,
    createdAt = createdAtEpochMillis,
)

internal fun ReplaceRuleEntity.toModel(): ReplaceRule = ReplaceRule(
    id = id,
    name = name,
    pattern = pattern,
    replacement = replacement,
    scope = ReplaceScope.fromWire(scope),
    enabled = enabled,
    sort = sort,
)

internal fun ReplaceRule.toEntity(): ReplaceRuleEntity = ReplaceRuleEntity(
    id = id,
    name = name,
    pattern = pattern,
    replacement = replacement,
    scope = scope.wireValue,
    enabled = enabled,
    sort = sort,
)
