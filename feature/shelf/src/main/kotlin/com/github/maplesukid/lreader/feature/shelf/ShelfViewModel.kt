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

    val state: StateFlow<ShelfUiState> = combine(
        observeShelf(),
        selectedGroup,
    ) { books, group ->
        val groups = books.map { it.group }.filter { it.isNotBlank() }.distinct()
        ShelfUiState(
            books = if (group == null) books else books.filter { it.group == group },
            groups = groups,
            selectedGroup = group,
            loading = false,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ShelfUiState())

    fun selectGroup(group: String?) {
        selectedGroup.value = group
    }
}
