package com.github.maplesukid.database.hearbook

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.github.maplesukid.database.dao.HearBookDao
import com.github.maplesukid.database.entities.hearbook.AnnotationEntity
import com.github.maplesukid.database.entities.hearbook.AudioChapterEntity
import com.github.maplesukid.database.entities.hearbook.AudioGroupEntity
import com.github.maplesukid.database.entities.hearbook.AudioProgressEntity
import com.github.maplesukid.database.entities.hearbook.BookEntity
import com.github.maplesukid.database.entities.hearbook.BookmarkEntity
import com.github.maplesukid.database.entities.hearbook.ChapterEntity
import com.github.maplesukid.database.entities.hearbook.ChapterFtsEntity
import com.github.maplesukid.database.entities.hearbook.ChapterReadEntity
import com.github.maplesukid.database.entities.hearbook.DailyStatsEntity
import com.github.maplesukid.database.entities.hearbook.ProgressEntity
import com.github.maplesukid.database.entities.hearbook.ReplaceRuleEntity
import splitties.init.appCtx

/**
 * 阅读域数据库。
 *
 * - v3 新增 `chapter_fts` 虚拟表（全文索引，P3）：一句一行，标题占 sent = -1。
 * - v4（P6）：`bookmark` 新表；`annotation` 加 `note` 列；`book` 加 `script` 列。
 * - v5（P9）：`replace_rule` 新表（文本替换规则）；`chapter` 加 `volume` 列（卷名）；
 *   `book` 加 `group`（书架分组）、`ftsRulesV`（索引所用规则版本）列；
 *   `daily_stats` 主键改 (date, bookId)（单本维度），老总量行 bookId 记空串。
 * - **新文件名** `hearbook.db`：旧 `systts.db` 不迁移，由 [cleanupLegacy] 在二期接线时物理删除，
 *   避免打开旧库触发 Room 校验崩溃。
 * - 不建外键、不用 CASCADE；删除只走 [HearBookDao.deleteBookCascade]。
 */
@Database(
    version = 6,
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
abstract class HearBookDatabase : RoomDatabase() {
    abstract fun dao(): HearBookDao

    companion object {
        const val DB_NAME = "hearbook.db"

        /**
         * v2 → v3：只建 FTS 虚拟表，不碰任何已有数据。
         * 旧书的索引由 [HearBookRepository.ensureFts] 在打开时后台补（读一遍正文），
         * 迁移本身不做数据搬运——虚拟表没有可迁移的行。
         *
         * CREATE 语句必须和 schemas/3.json 里 Room 生成的完全一致，
         * 由单测 MigrationTest 锁死，改了任何一边都会红。
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(CREATE_CHAPTER_FTS)
            }
        }

        const val CREATE_CHAPTER_FTS =
            "CREATE VIRTUAL TABLE IF NOT EXISTS `chapter_fts` USING FTS4(" +
                "`bookId` TEXT NOT NULL, `idx` INTEGER NOT NULL, " +
                "`sent` INTEGER NOT NULL, `text` TEXT NOT NULL, `raw` TEXT NOT NULL)"

        /**
         * v3 → v4：只做加法，不碰已有数据。
         * - bookmark 新表（书签）；
         * - annotation 加 note 列（划线备注，默认空）；
         * - book 加 script 列（简繁设置，默认 orig = 原文）。
         *
         * CREATE 语句必须和 schemas/4.json 里 Room 生成的完全一致，
         * 由单测 MigrationTest 锁死，改了任何一边都会红。
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(CREATE_BOOKMARK)
                db.execSQL("ALTER TABLE `annotation` ADD COLUMN `note` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `book` ADD COLUMN `script` TEXT NOT NULL DEFAULT 'orig'")
            }
        }

        /**
         * v4 → v5：只做加法 + daily_stats 主键重建。
         * - replace_rule 新表；
         * - chapter 加 volume，book 加 `group`/`ftsRulesV`（group 是关键字，必须反引号）；
         * - daily_stats 主键改 (date, bookId)：SQLite 不支持改主键，走新表复制。
         *   老总量行 bookId 记空串，含义不变（不知道是哪本书的）。
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(CREATE_REPLACE_RULE)
                db.execSQL("ALTER TABLE `chapter` ADD COLUMN `volume` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `book` ADD COLUMN `group` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `book` ADD COLUMN `ftsRulesV` TEXT NOT NULL DEFAULT ''")
                db.execSQL(CREATE_DAILY_STATS_NEW)
                db.execSQL(
                    "INSERT INTO `daily_stats_new` (`date`, `bookId`, `readSeconds`, `listenSeconds`) " +
                        "SELECT `date`, '', `readSeconds`, `listenSeconds` FROM `daily_stats`",
                )
                db.execSQL("DROP TABLE `daily_stats`")
                db.execSQL("ALTER TABLE `daily_stats_new` RENAME TO `daily_stats`")
            }
        }

        const val CREATE_REPLACE_RULE =
            "CREATE TABLE IF NOT EXISTS `replace_rule` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`name` TEXT NOT NULL, " +
                "`pattern` TEXT NOT NULL, " +
                "`replacement` TEXT NOT NULL, " +
                "`scope` TEXT NOT NULL, " +
                "`enabled` INTEGER NOT NULL, " +
                "`sort` INTEGER NOT NULL)"

        const val CREATE_DAILY_STATS_NEW =
            "CREATE TABLE IF NOT EXISTS `daily_stats_new` (" +
                "`date` TEXT NOT NULL, " +
                "`bookId` TEXT NOT NULL, " +
                "`readSeconds` INTEGER NOT NULL, " +
                "`listenSeconds` INTEGER NOT NULL, " +
                "PRIMARY KEY(`date`, `bookId`))"

        const val CREATE_BOOKMARK =
            "CREATE TABLE IF NOT EXISTS `bookmark` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`bookId` TEXT NOT NULL, `chapter` INTEGER NOT NULL, " +
                "`charOffset` INTEGER NOT NULL, `snippet` TEXT NOT NULL, " +
                "`createdAt` INTEGER NOT NULL)"

        /**
         * v5 → v6：支持同章多音色/多角色音频桶共存（切音色不删旧音频索引）。
         * 音频索引属于可重建缓存，直接重建 audio_chapter / audio_group，不碰书籍、正文、进度与书签。
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `audio_chapter`")
                db.execSQL("DROP TABLE IF EXISTS `audio_group`")
                db.execSQL(CREATE_AUDIO_CHAPTER_V6)
                db.execSQL(CREATE_AUDIO_GROUP_V6)
            }
        }

        const val CREATE_AUDIO_CHAPTER_V6 =
            "CREATE TABLE IF NOT EXISTS `audio_chapter` (" +
                "`bookId` TEXT NOT NULL, `idx` INTEGER NOT NULL, " +
                "`bucket` TEXT NOT NULL, `signature` TEXT NOT NULL, " +
                "`done` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                "PRIMARY KEY(`bookId`, `idx`, `bucket`))"

        const val CREATE_AUDIO_GROUP_V6 =
            "CREATE TABLE IF NOT EXISTS `audio_group` (" +
                "`bookId` TEXT NOT NULL, `idx` INTEGER NOT NULL, " +
                "`bucket` TEXT NOT NULL, `g` INTEGER NOT NULL, " +
                "`s0` INTEGER NOT NULL, `s1` INTEGER NOT NULL, " +
                "`chars` INTEGER NOT NULL, `durMs` INTEGER NOT NULL, " +
                "`bytes` INTEGER NOT NULL, " +
                "PRIMARY KEY(`bookId`, `idx`, `bucket`, `g`))"

        @Volatile
        private var instance: HearBookDatabase? = null

        fun get(context: Context): HearBookDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                HearBookDatabase::class.java,
                DB_NAME,
            )
                // 不再「升级即清库」：未来的 schema 变更必须显式写 Migration，
                // 否则打开时直接抛异常（宁可打不开，也不静默删掉书和划线）。
                // 降级仍允许重建（装回旧版本才会遇到）。
                .addMigrations(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                .fallbackToDestructiveMigrationFrom(1)
                .fallbackToDestructiveMigrationOnDowngrade()
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .build().also { instance = it }
        }

    }
}

/** 全局单例，用法与旧 `dbm` 对齐，便于二期替换调用点 */
val hdb: HearBookDatabase by lazy { HearBookDatabase.get(appCtx) }
