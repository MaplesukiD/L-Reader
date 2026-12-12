package com.github.maplesukid.lreader.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import com.github.maplesukid.lreader.core.database.dao.AnnotationDao
import com.github.maplesukid.lreader.core.database.dao.AudioDao
import com.github.maplesukid.lreader.core.database.dao.BookDao
import com.github.maplesukid.lreader.core.database.dao.BookmarkDao
import com.github.maplesukid.lreader.core.database.dao.ChapterDao
import com.github.maplesukid.lreader.core.database.dao.ProgressDao
import com.github.maplesukid.lreader.core.database.dao.ReplaceRuleDao
import com.github.maplesukid.lreader.core.database.dao.SearchDao
import com.github.maplesukid.lreader.core.database.dao.StatsDao
import com.github.maplesukid.lreader.core.database.entity.AnnotationEntity
import com.github.maplesukid.lreader.core.database.entity.AudioChapterEntity
import com.github.maplesukid.lreader.core.database.entity.AudioGroupEntity
import com.github.maplesukid.lreader.core.database.entity.AudioProgressEntity
import com.github.maplesukid.lreader.core.database.entity.BookEntity
import com.github.maplesukid.lreader.core.database.entity.BookmarkEntity
import com.github.maplesukid.lreader.core.database.entity.ChapterEntity
import com.github.maplesukid.lreader.core.database.entity.ChapterFtsEntity
import com.github.maplesukid.lreader.core.database.entity.ChapterReadEntity
import com.github.maplesukid.lreader.core.database.entity.DailyStatsEntity
import com.github.maplesukid.lreader.core.database.entity.ProgressEntity
import com.github.maplesukid.lreader.core.database.entity.ReplaceRuleEntity

/**
 * Pre-release Room baseline.
 *
 * This is intentionally version 1: the old development schema/migrations are not
 * supported. The app will uninstall/clear old data before this build is used.
 *
 * The database is an infrastructure leaf: it exposes split DAOs and no singleton,
 * no app Context and no repository/business behavior.
 */
@Database(
    version = 1,
    exportSchema = true,
    entities = [
        BookEntity::class,
        ChapterEntity::class,
        ProgressEntity::class,
        ChapterReadEntity::class,
        AnnotationEntity::class,
        BookmarkEntity::class,
        DailyStatsEntity::class,
        AudioChapterEntity::class,
        AudioGroupEntity::class,
        AudioProgressEntity::class,
        ChapterFtsEntity::class,
        ReplaceRuleEntity::class,
    ],
)
abstract class LReaderDatabase : RoomDatabase() {
    abstract fun bookDao(): BookDao
    abstract fun chapterDao(): ChapterDao
    abstract fun progressDao(): ProgressDao
    abstract fun statsDao(): StatsDao
    abstract fun annotationDao(): AnnotationDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun audioDao(): AudioDao
    abstract fun searchDao(): SearchDao
    abstract fun replaceRuleDao(): ReplaceRuleDao
}
