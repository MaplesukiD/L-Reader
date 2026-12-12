package com.github.maplesukid.lreader.feature.shelf

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.github.maplesukid.lreader.core.model.book.BookSummary
import com.github.maplesukid.lreader.core.model.chapter.ChapterSummary
import com.github.maplesukid.lreader.core.usecase.ObserveChaptersUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveShelfUseCase

@Composable
fun ShelfRoute(
    observeShelf: ObserveShelfUseCase,
    observeChapters: ObserveChaptersUseCase,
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
    var detailBook by remember { mutableStateOf<BookSummary?>(null) }
    var detailChapters by remember { mutableStateOf<List<ChapterSummary>>(emptyList()) }

    LaunchedEffect(detailBook) {
        detailChapters = detailBook?.let {
            runCatching { observeChapters(it.id) }.getOrDefault(emptyList())
        }.orEmpty()
    }

    detailBook?.let { book ->
        BookDetailDialog(
            book = book,
            chapters = detailChapters,
            onDismiss = { detailBook = null },
            onRead = {
                detailBook = null
                onBookClick(book)
            },
            onListen = {
                detailBook = null
                onOpenListen()
            },
            onChapter = { index ->
                detailBook = null
                onBookClick(book)
            },
        )
    }

    ShelfScreen(
        state = state,
        onBookClick = onBookClick,
        onGroupSelected = vm::selectGroup,
        onImportClick = onImportClick,
        onRefresh = {},
        onOpenListen = onOpenListen,
        onOpenSettings = onOpenSettings,
        onBookDetails = { detailBook = it },
    )
}
