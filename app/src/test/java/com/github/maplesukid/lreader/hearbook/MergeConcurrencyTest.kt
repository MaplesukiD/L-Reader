package com.github.maplesukid.lreader.hearbook

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.github.maplesukid.database.hearbook.HearBookDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import splitties.init.injectAsAppCtx
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.PI
import kotlin.math.sin
import com.github.maplesukid.lreader.hearbook.data.HearBookRepository
import com.github.maplesukid.lreader.hearbook.audio.WavUtils

/**
 * 整章合并已下线（ExoPlayer 原生支持组文件无缝连续播放，不再拼 chapter.wav）：
 * tryMergeChapter 恒返回 0、不落盘。并发调用同样返回 0、不留 .tmp、不动组文件。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MergeConcurrencyTest {

    private val appCtx: Context
        get() = ApplicationProvider.getApplicationContext()

    private lateinit var db: HearBookDatabase
    private lateinit var repo: HearBookRepository
    private val bid = "merge-b1"
    private val sig = "testsig|v1|16000|0|-1|4|120_400|1|orig"

    @Before
    fun setUp() {
        // hdb 单例走 splitties.appCtx：Robolectric 下 App Startup 不跑，手动注入
        // 内存库隔离：不共用 hdb 文件单例，避免跨测试类污染
        appCtx.injectAsAppCtx()
        db = Room.inMemoryDatabaseBuilder(
            appCtx,
            HearBookDatabase::class.java,
        ).allowMainThreadQueries().build()
        repo = HearBookRepository(appCtx, db)
        runBlocking {
            repo.markChapterReady(bid, 0, sig)
            val bucket = HearBookRepository.bucketFor(sig)
            for (g in 0 until 3) {
                val pcm = ByteArray(16_000 * 2)
                for (i in 0 until 16_000) {
                    val v = (5_000 * sin(2 * PI * 440 * i / 16_000)).toInt()
                    pcm[i * 2] = (v and 0xFF).toByte()
                    pcm[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
                }
                WavUtils.writeWav(repo.groupFile(bid, 0, g, bucket), pcm, 16_000)
            }
        }
    }

    @After
    fun tearDown() {
        runCatching { db.close() }
        runCatching { File(File(appCtx.filesDir, "hearbook"), bid).deleteRecursively() }
    }

    @Test
    fun concurrentMergesProduceSingleFile() {
        val bucket = HearBookRepository.bucketFor(sig)
        val (a, b) = runBlocking {
            val x = async(Dispatchers.IO) { repo.tryMergeChapter(bid, 0, bucket, 3, sig) }
            val y = async(Dispatchers.IO) { repo.tryMergeChapter(bid, 0, bucket, 3, sig) }
            x.await() to y.await()
        }
        assertEquals("合并已下线：直接返回 0", 0, a)
        assertEquals("合并已下线：直接返回 0", 0, b)

        val dir = repo.bucketDir(bid, 0, bucket)
        val wavs = dir.listFiles()?.filter { it.isFile } ?: emptyList()
        assertEquals(
            "只保留 3 个组文件，不生成 chapter.wav",
            setOf("0.m4a", "1.m4a", "2.m4a"),
            wavs.map { it.name }.toSet(),
        )
        assertTrue("不能留 .tmp", wavs.none { it.extension == "tmp" })
        assertTrue(
            "不生成 chapter.wav",
            !repo.mergedChapterFile(bid, 0, bucket).exists(),
        )

        // 再调一次同样返回 0且不产生文件
        val again = runBlocking { repo.tryMergeChapter(bid, 0, bucket, 3, sig) }
        assertEquals(0, again)
        assertTrue(
            "不生成 chapter.wav",
            !repo.mergedChapterFile(bid, 0, bucket).exists(),
        )
    }
}
