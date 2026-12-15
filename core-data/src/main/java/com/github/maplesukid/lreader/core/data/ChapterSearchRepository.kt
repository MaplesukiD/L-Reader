package com.github.maplesukid.lreader.core.data

import com.github.maplesukid.database.entities.hearbook.ChapterFtsEntity
import com.github.maplesukid.database.dao.HearBookDao

/**
 * 全书 FTS4 倒排索引维护与检索协作者。
 * 索引建在替换规则处理后的文本上；查询先过同一套规则再按简繁脚本转写去重。
 */
internal class ChapterSearchRepository(
    private val daoProvider: () -> HearBookDao,
    private val rulesProvider: suspend () -> List<ReplaceRule>,
    private val rulesVersionProvider: suspend () -> String,
) {
    private val dao get() = daoProvider()

    /**
     * 和 [TxtParser.spaceForFts] 配对——索引和查询必须用同一个函数处理。
     */
    fun ftsRowsOf(
        bookId: String,
        idx: Int,
        title: String,
        content: String,
        rules: List<ReplaceRule> = emptyList(),
    ): List<ChapterFtsEntity> {
        val rt = ReplaceRules.apply(title, ReplaceRules.SCOPE_INDEX, rules)
        val rc = ReplaceRules.apply(content, ReplaceRules.SCOPE_INDEX, rules)
        val out = ArrayList<ChapterFtsEntity>(64)
        out += ChapterFtsEntity(bookId, idx, -1, TxtParser.spaceForFts(rt), rt)
        val sents = TxtParser.splitSentences(rc)
        for ((i, sent) in sents.withIndex()) {
            if (sent.isNotBlank()) out += ChapterFtsEntity(bookId, idx, i, TxtParser.spaceForFts(sent), sent)
        }
        return out
    }

    /**
     * 索引兜底 + 规则变更重建：没索引、或索引用的规则版本对不上当前，
     * 就删了重建（先删后建：中途被杀下次进来重新删建，可断点续跑）。
     */
    suspend fun ensureFts(bookId: String) {
        val rulesV = rulesVersionProvider()
        val applied = dao.book(bookId)?.ftsRulesV ?: ""
        if (dao.ftsRowCount(bookId) > 0 && applied == rulesV) return
        val rules = rulesProvider()
        dao.deleteFtsOfBook(bookId)
        val count = dao.chapterCount(bookId)
        if (count <= 0) {
            dao.updateBookFtsRulesV(bookId, rulesV)
            return
        }
        val batch = ArrayList<ChapterFtsEntity>(512)
        for (i in 0 until count) {
            val content = dao.chapterContent(bookId, i) ?: continue
            val title = dao.chapterTitle(bookId, i) ?: ""
            batch += ftsRowsOf(bookId, i, title, content, rules)
            if (batch.size >= 512) {
                dao.insertFts(batch.toList())
                batch.clear()
            }
        }
        if (batch.isNotEmpty()) dao.insertFts(batch)
        dao.updateBookFtsRulesV(bookId, rulesV)
    }

    /**
     * 全书搜索走倒排索引：毫秒级，不再逐章读盘。返回 (章, 句, 片段)。
     */
    suspend fun searchFts(bookId: String, rawQuery: String, limit: Int = 200): List<FtsHit> {
        val script = dao.book(bookId)?.script ?: ScriptConverter.ORIG
        val ruled = ReplaceRules.apply(rawQuery, ReplaceRules.SCOPE_INDEX, rulesProvider())
        val queries = ScriptConverter.queryVariants(ruled, script)
            .mapNotNull { TxtParser.buildFtsQuery(it) }
            .distinct()
        if (queries.isEmpty()) return emptyList()
        val seen = HashSet<Pair<Int, Int>>()
        val out = ArrayList<FtsHit>()
        for (match in queries) {
            if (out.size >= limit) break
            val rows = runCatching { dao.searchFts(bookId, match, limit) }.getOrDefault(emptyList())
            for (row in rows) {
                val key = row.idx to row.sent.coerceAtLeast(0)
                if (seen.add(key)) {
                    out.add(
                        FtsHit(
                            chapter = row.idx,
                            // 标题行 sent = -1：跳到该章第 0 句
                            sentence = row.sent.coerceAtLeast(0),
                            snippet = row.snippet,
                        )
                    )
                }
            }
        }
        return out
    }
}
