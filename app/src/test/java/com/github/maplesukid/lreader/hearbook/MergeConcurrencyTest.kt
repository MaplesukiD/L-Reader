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
 * 整章合并并发：开章懒合并 + 生成完成合并可能同时撞上同一章。
 * 锁内二次检查保证只拼一次、不留 .tmp，两次调用返回同一时长。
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
        assertTrue("两次都应成功", a > 0 && b > 0)
        assertEquals("锁内二次检查：第二次直接复用", a, b)

        val dir = repo.bucketDir(bid, 0, bucket)
        val wavs = dir.listFiles()?.filter { it.isFile } ?: emptyList()
        assertEquals(
            "只能有一个 chapter.wav + 3 个组文件",
            setOf("0.wav", "1.wav", "2.wav", "chapter.wav"),
            wavs.map { it.name }.toSet(),
        )
        assertTrue("不能留 .tmp", wavs.none { it.extension == "tmp" })

        // 已存在直接返回：再调一次不重写（mtime 不变）
        val out = repo.mergedChapterFile(bid, 0, bucket)
        val mtime = out.lastModified()
        Thread.sleep(50)
        val again = runBlocking { repo.tryMergeChapter(bid, 0, bucket, 3, sig) }
        assertEquals(a, again)
        assertEquals(mtime, out.lastModified())
    }
}
