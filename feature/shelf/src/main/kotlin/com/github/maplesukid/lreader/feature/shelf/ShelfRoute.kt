package com.github.maplesukid.lreader.feature.shelf

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.github.maplesukid.lreader.core.model.book.BookId
import com.github.maplesukid.lreader.core.model.book.BookSummary
import com.github.maplesukid.lreader.core.model.chapter.ChapterSummary
import com.github.maplesukid.lreader.core.model.settings.Script
import com.github.maplesukid.lreader.core.usecase.ObserveChaptersUseCase
import com.github.maplesukid.lreader.core.usecase.ObserveShelfUseCase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ShelfRoute(
    observeShelf: ObserveShelfUseCase,
    observeChapters: ObserveChaptersUseCase,
    onBookClick: (BookSummary) -> Unit,
    onOpenListen: (BookSummary) -> Unit = {},
    onOpenSettings: () -> Unit = {},
    showSettingsAction: Boolean = false,
    onImportClick: () -> Unit = {},
    loadCover: suspend (BookId) -> ByteArray? = { null },
    onSaveCover: suspend (BookId, ByteArray) -> Boolean = { _, _ -> false },
    onDeleteCover: suspend (BookId) -> Unit = {},
    onRenameBook: (suspend (BookId, String) -> Unit)? = null,
    onSetBookScript: (suspend (BookId, Script) -> Unit)? = null,
    onDeleteBook: (suspend (BookId) -> Unit)? = null,
) {
    val vm: ShelfViewModel = viewModel(
        factory = viewModelFactory {
            initializer { ShelfViewModel(observeShelf) }
        },
    )
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var detailBook by remember { mutableStateOf<BookSummary?>(null) }
    var detailChapters by remember { mutableStateOf<List<ChapterSummary>>(emptyList()) }
    var detailCover by remember { mutableStateOf<ByteArray?>(null) }
    var coverVersion by remember { mutableIntStateOf(0) }
    var coverTargetId by remember { mutableStateOf<BookId?>(null) }

    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        val target = coverTargetId
        coverTargetId = null
        if (uri == null || target == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            }
            if (bytes != null && onSaveCover(target, bytes)) {
                coverVersion++
                if (detailBook?.id == target) detailCover = bytes
            }
        }
    }

    LaunchedEffect(detailBook, coverVersion) {
        val b = detailBook
        if (b == null) {
            detailChapters = emptyList()
            detailCover = null
        } else {
            detailChapters = runCatching { observeChapters(b.id) }.getOrDefault(emptyList())
            detailCover = withContext(Dispatchers.IO) { runCatching { loadCover(b.id) }.getOrNull() }
        }
    }

    detailBook?.let { book ->
        BookDetailDialog(
            book = book,
            chapters = detailChapters,
            coverBytes = detailCover,
            onChangeCover = {
                coverTargetId = book.id
                coverPicker.launch("image/*")
            },
            onClearCover = {
                scope.launch {
                    onDeleteCover(book.id)
                    detailCover = null
                    coverVersion++
                }
            },
            onRename = onRenameBook?.let { fn ->
                { newTitle ->
                    scope.launch {
                        fn(book.id, newTitle)
                        detailBook = book.copy(title = newTitle)
                    }
                }
            },
            onScriptChange = onSetBookScript?.let { fn ->
                { newScript ->
                    scope.launch {
                        fn(book.id, newScript)
                        detailBook = book.copy(script = newScript)
                    }
                }
            },
            onDelete = onDeleteBook?.let { fn ->
                {
                    detailBook = null
                    scope.launch { fn(book.id) }
                }
            },
            onDismiss = { detailBook = null },
            onRead = {
                detailBook = null
                onBookClick(book)
            },
            onListen = {
                detailBook = null
                onOpenListen(book)
            },
            onChapter = { _ ->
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
        onOpenSettings = onOpenSettings,
        showSettingsAction = showSettingsAction,
        onOpenListen = onOpenListen,
        onBookDetails = { detailBook = it },
        onQueryChange = vm::setQuery,
        onSortChange = vm::setSortMode,
        coverOf = loadCover,
        coverVersion = coverVersion,
    )
}
