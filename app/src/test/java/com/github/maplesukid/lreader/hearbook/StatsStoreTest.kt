package com.github.maplesukid.lreader.hearbook

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.github.maplesukid.database.hearbook.HearBookDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx
import com.github.maplesukid.lreader.hearbook.data.ReadingStatsStore

/**
 * 单本维度统计：同天分书累加、互不串扰；连续阅读天数至少覆盖"今天有/没有"的分支。
 * （跨天断点续跑靠 daily_stats 按天行天然可断点，这里只验聚合口径。）
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StatsStoreTest {

    private val appCtx: Context
        get() = ApplicationProvider.getApplicationContext()

    private lateinit var db: HearBookDatabase
    private lateinit var store: ReadingStatsStore

    @Before
    fun setUp() {
        appCtx.injectAsAppCtx()
        // 内存库隔离：不共用 hdb 文件单例，避免跨测试类污染
        db = Room.inMemoryDatabaseBuilder(
            appCtx,
            HearBookDatabase::class.java,
        ).allowMainThreadQueries().build()
        store = ReadingStatsStore(appCtx, db)
    }

    @After
    fun tearDown() {
        runCatching { db.close() }
    }

    @Test
    fun perBookTotalsAreIsolated() = runBlocking {
        store.addReadSeconds("st1", 60)
        store.addListenSeconds("st1", 30)
        store.addReadSeconds("st2", 10)

        assertEquals(60, store.totalReadSeconds("st1"))
        assertEquals(30, store.totalListenSeconds("st1"))
        assertEquals(10, store.totalReadSeconds("st2"))
        assertEquals(60, store.readSeconds(0, "st1"))
        assertEquals(0, store.readSeconds(0, "unknown-book"))

        // 全书合计含两本
        assertTrue(store.readSeconds(0) >= 70)
        assertEquals(30, store.listenSeconds(0))

        // 今天读了 → 连续天数至少 1；没读过的书是 0
        assertEquals(1, store.readStreakDays("st1"))
        assertEquals(0, store.readStreakDays("never-read"))

        // 近 7 天口径与逐天累加一致
        assertEquals(store.totalReadSeconds("st1"), store.weekReadSeconds("st1"))
    }
}
