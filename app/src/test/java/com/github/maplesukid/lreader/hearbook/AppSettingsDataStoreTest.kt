package com.github.maplesukid.lreader.hearbook

import com.github.maplesukid.lreader.hearbook.data.AppSettings
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * AppSettings DataStore 迁移测试（单方法有序，避免 DataStore 进程单例在方法间复用）。
 *
 * - 老 `hearbook_progress` SP 有值 → 首次 get() 自动迁入（值 + v3 翻页编号迁移都要对）；
 * - 没写过的值走默认值；
 * - setXxx 之后重建 AppSettings 单例 → 新值还在（证明 DataStore 是真相源，不是回读 SP）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppSettingsDataStoreTest {

    private val appCtx: Context
        get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        AppSettings.resetForTest()
        // DataStore 文件 + 老 SP 全清，从零开始
        runCatching {
            File(appCtx.filesDir, "datastore/app_settings.preferences_pb").delete()
        }
        runCatching {
            File(appCtx.filesDir.parent, "shared_prefs/hearbook_progress.xml").delete()
        }
    }

    @Test
    fun legacySpMigratedAndWritesPersist() {
        // ---- 1. 老 SP 预填（含老翻页编号 1 = 仿真）----
        appCtx.getSharedPreferences("hearbook_progress", Context.MODE_PRIVATE).edit()
            .putInt("read_font_size", 24)
            .putBoolean("skip_brackets", false)
            .putInt("read_mode", 1)
            .putString("read_font_path", "/fonts/a.ttf")
            .commit()

        val s = AppSettings.get(appCtx)
        assertEquals(24, s.fontSize.value)
        assertEquals(false, s.skipBrackets.value)
        // 老编号 1（仿真）→ 新编号 2（平移）
        assertEquals(2, s.readMode.value)
        assertEquals("/fonts/a.ttf", s.fontPath.value)
        // 没写过的值走默认值
        assertEquals(31, s.lineHeight.value)
        assertEquals(true, s.autoNext.value)

        // ---- 2. 写新值，重建单例，读回的必须是 DataStore 里的新值 ----
        s.setFontSize(26)
        s.setSkipBrackets(false)
        assertEquals(26, s.fontSize.value)

        // DataStore edit 异步落盘：轮询重建单例，直到读到新值
        val deadline = System.currentTimeMillis() + 10_000
        var reloaded = freshInstance()
        while (reloaded.fontSize.value != 26 && System.currentTimeMillis() < deadline) {
            Thread.sleep(100)
            reloaded = freshInstance()
        }
        assertEquals(26, reloaded.fontSize.value)
        assertEquals(false, reloaded.skipBrackets.value)
    }

    private fun freshInstance(): AppSettings {
        AppSettings.resetForTest()
        return AppSettings.get(appCtx)
    }
}
