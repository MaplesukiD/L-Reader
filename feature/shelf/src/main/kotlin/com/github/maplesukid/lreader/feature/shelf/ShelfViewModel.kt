package com.github.maplesukid.lreader.feature.shelf

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.maplesukid.lreader.core.usecase.ObserveShelfUseCase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

class ShelfViewModel(
    observeShelf: ObserveShelfUseCase,
) : ViewModel() {

    private val selectedGroup = MutableStateFlow<String?>(null)
    private val searchQuery = MutableStateFlow("")
    private val sortMode = MutableStateFlow(0)

    val state: StateFlow<ShelfUiState> = combine(
        observeShelf(),
        selectedGroup,
        searchQuery,
        sortMode,
    ) { books, group, query, sort ->
        val groups = books.map { it.group }.filter { it.isNotBlank() }.distinct()
        val byGroup = if (group == null) books else books.filter { it.group == group }
        val q = query.trim()
        val filtered = if (q.isEmpty()) {
            byGroup
        } else {
            byGroup.filter {
                it.title.contains(q, ignoreCase = true) ||
                    it.author.contains(q, ignoreCase = true)
            }
        }
        val sorted = when (sort) {
            1 -> filtered.sortedBy { it.title }
            2 -> filtered.sortedByDescending { it.chapterCount }
            else -> filtered
        }
        ShelfUiState(
            books = sorted,
            groups = groups,
            selectedGroup = group,
            query = query,
            sortMode = sort,
            loading = false,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ShelfUiState())

    fun selectGroup(group: String?) {
        selectedGroup.value = group
    }

    fun setQuery(value: String) {
        searchQuery.value = value
    }

    fun setSortMode(mode: Int) {
        sortMode.value = mode
    }
}
