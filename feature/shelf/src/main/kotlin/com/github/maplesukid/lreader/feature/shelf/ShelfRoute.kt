package com.github.maplesukid.lreader.feature.shelf

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.github.maplesukid.lreader.core.model.book.BookSummary
import com.github.maplesukid.lreader.core.usecase.ObserveShelfUseCase

@Composable
fun ShelfRoute(
    observeShelf: ObserveShelfUseCase,
    onBookClick: (BookSummary) -> Unit,
    onOpenListen: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onImportClick: () -> Unit = {},
) {
    val vm: ShelfViewModel = viewModel(
        factory = viewModelFactory {
            initializer { ShelfViewModel(observeShelf) }
        },
    )
    val state by vm.state.collectAsState()
    ShelfScreen(
        state = state,
        onBookClick = onBookClick,
        onGroupSelected = vm::selectGroup,
        onImportClick = onImportClick,
        onRefresh = {},
        onOpenListen = onOpenListen,
        onOpenSettings = onOpenSettings,
    )
}
