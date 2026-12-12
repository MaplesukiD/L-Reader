package com.github.maplesukid.lreader.core.data

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import com.github.maplesukid.lreader.core.database.LReaderDatabase

/** Composition-root helper; owns the database filename and builder, not a global singleton. */
object DatabaseFactory {
    const val DB_NAME = "lreader.db"

    fun create(context: Context): LReaderDatabase = Room.databaseBuilder(
        context.applicationContext,
        LReaderDatabase::class.java,
        DB_NAME,
    )
        .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
        .build()
}
