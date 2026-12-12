package com.github.maplesukid.lreader.core.data.api

import com.github.maplesukid.lreader.core.model.settings.ReplaceRule
import kotlinx.coroutines.flow.Flow

interface ReplaceRuleStore {
    fun observe(): Flow<List<ReplaceRule>>
    suspend fun all(): List<ReplaceRule>
    suspend fun save(rule: ReplaceRule): Long
    suspend fun delete(id: Long)
    suspend fun version(): String
}
