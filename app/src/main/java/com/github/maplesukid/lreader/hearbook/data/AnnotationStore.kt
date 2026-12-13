package com.github.maplesukid.lreader.hearbook.data

import android.content.Context
import com.github.maplesukid.database.entities.hearbook.AnnotationEntity
import com.github.maplesukid.database.hearbook.hdb

/**
 * 划线（字符级区间）读写。
 *
 * 从 [HearBookProgress] 拆出来：它原先同时管进度、统计、标注、设置四类数据，
 * 改一处就要在 400 行里找上下文。这里只负责 annotation 表的往返。
 */
class AnnotationStore(context: Context) {

    private val dao get() = hdb.dao()

    suspend fun list(bookId: String): List<HearAnnotation> =
        dao.annotations(bookId).map { it.toModel() }

    /** 按章查：阅读页只关心当前章 */
    suspend fun listOfChapter(bookId: String, chapter: Int): List<HearAnnotation> =
        dao.annotationsOfChapter(bookId, chapter).map { it.toModel() }

    /**
     * 新增一条划线。重叠规则：
     *  - 新划线**完全包含**旧划线 → 旧的删掉（只保留新的）
     *  - 只是交叉 → 两条都留（渲染时交叉处按层数换色）
     */
    suspend fun add(bookId: String, an: HearAnnotation) {
        for (e in dao.annotations(bookId)) {
            if (an.contains(e.toModel())) dao.deleteAnnotation(e.id)
        }
        dao.insertAnnotation(an.toEntity(bookId))
    }

    suspend fun remove(bookId: String, an: HearAnnotation) {
        for (e in dao.annotations(bookId)) {
            if (!e.sameSpan(an)) continue
            dao.deleteAnnotation(e.id)
        }
    }

    private fun AnnotationEntity.sameSpan(an: HearAnnotation): Boolean =
        chapterIndex == an.chapter && startSentence == an.startParagraph &&
            startChar == an.startChar && endSentence == an.endParagraph && endChar == an.endChar

    /** 备注追加/修改：按区间定位到同一条（同一套匹配规则，和删除一致） */
    suspend fun updateNote(bookId: String, an: HearAnnotation, note: String) {
        for (e in dao.annotations(bookId)) {
            if (!e.sameSpan(an)) continue
            dao.updateAnnotationNote(
                bookId, e.chapterIndex, e.startSentence, e.startChar,
                e.endSentence, e.endChar, note,
            )
        }
    }

    private fun AnnotationEntity.toModel(): HearAnnotation = HearAnnotation(
        chapter = chapterIndex,
        startParagraph = startSentence,
        startChar = startChar,
        endParagraph = endSentence,
        endChar = endChar,
        text = text,
        time = createdAt,
        note = note,
    )

    private fun HearAnnotation.toEntity(bookId: String): AnnotationEntity = AnnotationEntity(
        bookId = bookId,
        chapterIndex = chapter,
        startSentence = startParagraph,
        startChar = startChar,
        endSentence = endParagraph,
        endChar = endChar,
        text = text,
        style = 0,
        createdAt = if (time > 0L) time else System.currentTimeMillis(),
        note = note,
    )
}
