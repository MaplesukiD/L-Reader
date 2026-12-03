package com.github.maplesukid.database.hearbook

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.github.maplesukid.database.dao.HearBookDao
import com.github.maplesukid.database.entities.hearbook.AnnotationEntity
import com.github.maplesukid.database.entities.hearbook.AudioChapterEntity
import com.github.maplesukid.database.entities.hearbook.AudioGroupEntity
import com.github.maplesukid.database.entities.hearbook.AudioProgressEntity
import com.github.maplesukid.database.entities.hearbook.BookEntity
import com.github.maplesukid.database.entities.hearbook.ChapterEntity
import com.github.maplesukid.database.entities.hearbook.ChapterReadEntity
import com.github.maplesukid.database.entities.hearbook.DailyStatsEntity
import com.github.maplesukid.database.entities.hearbook.ProgressEntity
import splitties.init.appCtx

/**
 * 阅读域数据库（一期）。
 *
 * - 8 张表、version = 1、exportSchema = false，不生成 schemas/。
 * - **新文件名** `hearbook.db`：旧 `systts.db` 不迁移，由 [cleanupLegacy] 在二期接线时物理删除，
 *   避免打开旧库触发 Room 校验崩溃。
 * - 不建外键、不用 CASCADE；删除只走 [HearBookDao.deleteBookCascade]。
 */
@Database(
    version = 2,
    exportSchema = false,
    entities = [
        BookEntity::class,
        ChapterEntity::class,
        ProgressEntity::class,
        ChapterReadEntity::class,
        AnnotationEntity::class,
        DailyStatsEntity::class,
        AudioChapterEntity::class,
        AudioGroupEntity::class,
        AudioProgressEntity::class,
    ],
)
abstract class HearBookDatabase : RoomDatabase() {
    abstract fun dao(): HearBookDao

    companion object {
        const val DB_NAME = "hearbook.db"

        @Volatile
        private var instance: HearBookDatabase? = null

        fun get(context: Context): HearBookDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                HearBookDatabase::class.java,
                DB_NAME,
            ).allowMainThreadQueries()
                // 自用项目、无历史用户：版本升级直接重建，不做迁移
                .fallbackToDestructiveMigration()
                .build().also { instance = it }
        }

    }
}

/** 全局单例，用法与旧 `dbm` 对齐，便于二期替换调用点 */
val hdb: HearBookDatabase by lazy { HearBookDatabase.get(appCtx) }
