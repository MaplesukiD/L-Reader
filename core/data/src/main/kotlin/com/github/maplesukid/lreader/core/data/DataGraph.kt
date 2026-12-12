package com.github.maplesukid.lreader.core.data

import android.content.Context
import com.github.maplesukid.lreader.core.data.api.AnnotationStore
import com.github.maplesukid.lreader.core.data.api.AudioMetadataStore
import com.github.maplesukid.lreader.core.data.api.BookCommands
import com.github.maplesukid.lreader.core.data.api.BookCoverStore
import com.github.maplesukid.lreader.core.data.api.BookQueries
import com.github.maplesukid.lreader.core.data.api.BookmarkStore
import com.github.maplesukid.lreader.core.data.api.ChapterQueries
import com.github.maplesukid.lreader.core.data.api.ImportStore
import com.github.maplesukid.lreader.core.data.api.ProgressStore
import com.github.maplesukid.lreader.core.data.api.ReadingStatsStore
import com.github.maplesukid.lreader.core.data.api.ReplaceRuleStore
import com.github.maplesukid.lreader.core.data.api.SearchIndexStore
import com.github.maplesukid.lreader.core.data.api.SearchStore
import com.github.maplesukid.lreader.core.data.api.SettingsStore

/**
 * The only data composition point exposed to app: ports, never Room types.
 * Implementations and the database stay private to core:data.
 */
class DataGraph internal constructor(
    val bookQueries: BookQueries,
    val bookCommands: BookCommands,
    val chapterQueries: ChapterQueries,
    val progress: ProgressStore,
    val annotations: AnnotationStore,
    val bookmarks: BookmarkStore,
    val replaceRules: ReplaceRuleStore,
    val search: SearchStore,
    val imports: ImportStore,
    val searchIndex: SearchIndexStore,
    val audioMetadata: AudioMetadataStore,
    val settings: SettingsStore,
    val readingStats: ReadingStatsStore,
    val covers: BookCoverStore,
    private val closeAction: () -> Unit,
) : AutoCloseable {
    override fun close() = closeAction()
}

object DataGraphFactory {
    fun create(context: Context): DataGraph {
        val database = DatabaseFactory.create(context)
        val books = RoomBookStore(database)
        val settings = DataStoreSettingsStore(context)
        return DataGraph(
            bookQueries = books,
            bookCommands = books,
            chapterQueries = books,
            progress = RoomProgressStore(database),
            annotations = RoomAnnotationStore(database),
            bookmarks = RoomBookmarkStore(database),
            replaceRules = RoomReplaceRuleStore(database),
            search = RoomSearchStore(database),
            imports = RoomImportStore(database),
            searchIndex = RoomSearchIndexStore(database),
            audioMetadata = RoomAudioMetadataStore(database),
            settings = settings,
            readingStats = RoomReadingStatsStore(database),
            covers = FileBookCoverStore(context, books),
            closeAction = { database.close() },
        )
    }
}
