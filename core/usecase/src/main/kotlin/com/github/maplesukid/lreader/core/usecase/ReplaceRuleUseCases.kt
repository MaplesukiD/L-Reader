package com.github.maplesukid.lreader.core.usecase

import com.github.maplesukid.lreader.core.data.api.ReplaceRuleStore
import com.github.maplesukid.lreader.core.model.settings.ReplaceRule
import kotlinx.coroutines.flow.Flow

class ObserveReplaceRulesUseCase(
    private val store: ReplaceRuleStore,
) {
    operator fun invoke(): Flow<List<ReplaceRule>> = store.observe()
}

class SaveReplaceRuleUseCase(
    private val store: ReplaceRuleStore,
) {
    suspend operator fun invoke(rule: ReplaceRule): Long = store.save(rule)
}

class DeleteReplaceRuleUseCase(
    private val store: ReplaceRuleStore,
) {
    suspend operator fun invoke(id: Long) = store.delete(id)
}
