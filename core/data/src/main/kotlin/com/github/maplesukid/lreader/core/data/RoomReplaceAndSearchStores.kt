package com.github.maplesukid.lreader.core.data

import com.github.maplesukid.lreader.core.data.api.ReplaceRuleStore
import com.github.maplesukid.lreader.core.data.api.SearchHit
import com.github.maplesukid.lreader.core.data.api.SearchStore
import com.github.maplesukid.lreader.core.database.LReaderDatabase
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.settings.ReplaceRule
import com.github.maplesukid.lreader.core.model.settings.rulesVersion
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class RoomReplaceRuleStore(
    private val db: LReaderDatabase,
) : ReplaceRuleStore {

    override fun observe(): Flow<List<ReplaceRule>> =
        db.replaceRuleDao().observeAll().map { rows -> rows.map { it.toModel() } }

    override suspend fun all(): List<ReplaceRule> =
        db.replaceRuleDao().all().map { it.toModel() }

    override suspend fun save(rule: ReplaceRule): Long {
        db.replaceRuleDao().upsert(rule.toEntity())
        return rule.id
    }

    override suspend fun delete(id: Long) {
        db.replaceRuleDao().delete(id)
    }

    override suspend fun version(): String = rulesVersion(all())
}

class RoomSearchStore(
    private val db: LReaderDatabase,
) : SearchStore {

    override suspend fun search(bookId: BookId, match: String, limit: Int): List<SearchHit> =
        db.searchDao().search(bookId.value, match, limit).map {
            SearchHit(
                chapterIndex = it.idx,
                sentenceIndex = it.sent,
                snippet = it.snippet,
            )
        }
}
