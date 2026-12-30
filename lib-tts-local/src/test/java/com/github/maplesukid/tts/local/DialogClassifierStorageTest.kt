package com.github.maplesukid.tts.local

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * [DialogClassifierStorage] 下载器回归测试：
 * 使用 java.base 的 [ServerSocket] 轻量 HTTP 测试服务在本地闭环验证全量下载、HTTP Range 断点续传、
 * 已完整 `.part` 零流量收尾、坏包自动重试、断流续传、416 越界恢复与取消保留 `.part`。
 */
class DialogClassifierStorageTest {

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun newTempDir(prefix: String): File =
        File(System.getProperty("java.io.tmpdir"), "${prefix}_${System.nanoTime()}").apply { mkdirs() }

    private fun startServer(
        handler: (path: String, rangeHeader: String?) -> Triple<Int, Map<String, String>, ByteArray>,
    ): Pair<TestHttpServer, String> {
        val server = TestHttpServer(handler)
        return server to "http://127.0.0.1:${server.port}"
    }

    private fun parseRangeStart(rangeHeader: String?): Long? {
        if (rangeHeader.isNullOrBlank()) return null
        val m = Regex("""bytes=(\d+)-""").find(rangeHeader) ?: return null
        return m.groupValues[1].toLongOrNull()
    }

    @Test
    fun freshDownloadVerifiesSha256AndCleansStaleFiles() {
        val dir = newTempDir("dcs_fresh")
        val dataA = ByteArray(1024) { (it * 31 + 7).toByte() }
        val dataB = ByteArray(2048) { (it * 17 + 3).toByte() }
        val specs = listOf(
            DialogClassifierStorage.ModelFileSpec("a.bin", dataA.size.toLong(), sha256(dataA)),
            DialogClassifierStorage.ModelFileSpec("b.bin", dataB.size.toLong(), sha256(dataB)),
        )
        val stale = File(dir, "legacy_old.onnx").apply { writeText("stale") }
        val (server, baseUrl) = startServer { path, _ ->
            when (path) {
                "a.bin" -> Triple(200, emptyMap(), dataA)
                "b.bin" -> Triple(200, emptyMap(), dataB)
                else -> Triple(404, emptyMap(), ByteArray(0))
            }
        }
        try {
            var lastProgress = 0f
            val res = runBlocking {
                DialogClassifierStorage.downloadPackToDir(
                    dir = dir,
                    files = specs,
                    urlProvider = { "$baseUrl/${it.name}" },
                    maxRetries = 2,
                    emitState = false,
                    onProgress = { lastProgress = it },
                )
            }
            assertTrue("下载应成功：${res.exceptionOrNull()}", res.isSuccess)
            assertEquals(1f, lastProgress, 1e-5f)
            assertArrayEquals(dataA, File(dir, "a.bin").readBytes())
            assertArrayEquals(dataB, File(dir, "b.bin").readBytes())
            assertFalse("旧遗留文件应在完成后自动清理", stale.exists())
        } finally {
            server.stop(0)
            dir.deleteRecursively()
        }
    }

    @Test
    fun resumesFromPartialPartFileUsingHttpRange206() {
        val dir = newTempDir("dcs_resume")
        val payload = ByteArray(90_000) { (it * 13 + 5).toByte() }
        val split = 40_000
        val spec = DialogClassifierStorage.ModelFileSpec("model.onnx", payload.size.toLong(), sha256(payload))
        File(dir, "model.onnx.part").writeBytes(payload.copyOfRange(0, split))

        var seenRange: String? = null
        val (server, baseUrl) = startServer { _, range ->
            seenRange = range
            val start = parseRangeStart(range)?.toInt() ?: 0
            if (start > 0 && start < payload.size) {
                Triple(206, emptyMap(), payload.copyOfRange(start, payload.size))
            } else {
                Triple(200, emptyMap(), payload)
            }
        }
        try {
            val res = runBlocking {
                DialogClassifierStorage.downloadPackToDir(
                    dir = dir,
                    files = listOf(spec),
                    urlProvider = { "$baseUrl/${it.name}" },
                    maxRetries = 2,
                    emitState = false,
                )
            }
            assertTrue("Range 续传应成功：${res.exceptionOrNull()}", res.isSuccess)
            assertEquals("bytes=$split-", seenRange)
            assertFalse(".part 文件应已提升并移除", File(dir, "model.onnx.part").exists())
            assertArrayEquals(payload, File(dir, "model.onnx").readBytes())
        } finally {
            server.stop(0)
            dir.deleteRecursively()
        }
    }

    @Test
    fun promotesAlreadyCompleteValidPartWithoutNetworkRequest() {
        val dir = newTempDir("dcs_zero_net")
        val payload = ByteArray(4096) { (it * 7 + 1).toByte() }
        val spec = DialogClassifierStorage.ModelFileSpec("ready.onnx", payload.size.toLong(), sha256(payload))
        File(dir, "ready.onnx.part").writeBytes(payload)

        val requests = AtomicInteger(0)
        val (server, baseUrl) = startServer { _, _ ->
            requests.incrementAndGet()
            Triple(500, emptyMap(), ByteArray(0))
        }
        try {
            val res = runBlocking {
                DialogClassifierStorage.downloadPackToDir(
                    dir = dir,
                    files = listOf(spec),
                    urlProvider = { "$baseUrl/${it.name}" },
                    maxRetries = 1,
                    emitState = false,
                )
            }
            assertTrue(res.isSuccess)
            assertEquals("已完整且校验通过的 .part 不应再发网络请求", 0, requests.get())
            assertArrayEquals(payload, File(dir, "ready.onnx").readBytes())
            assertFalse(File(dir, "ready.onnx.part").exists())
        } finally {
            server.stop(0)
            dir.deleteRecursively()
        }
    }

    @Test
    fun recoversFromCorruptSha256PartAndRetriesSuccessfully() {
        val dir = newTempDir("dcs_corrupt")
        val good = ByteArray(8192) { (it * 29 + 11).toByte() }
        val bad = ByteArray(8192) { 0x5A }
        val spec = DialogClassifierStorage.ModelFileSpec("checked.onnx", good.size.toLong(), sha256(good))

        val attempts = AtomicInteger(0)
        val (server, baseUrl) = startServer { _, _ ->
            if (attempts.incrementAndGet() == 1) Triple(200, emptyMap(), bad)
            else Triple(200, emptyMap(), good)
        }
        try {
            val res = runBlocking {
                DialogClassifierStorage.downloadPackToDir(
                    dir = dir,
                    files = listOf(spec),
                    urlProvider = { "$baseUrl/${it.name}" },
                    maxRetries = 2,
                    emitState = false,
                )
            }
            assertTrue("首次 SHA-256 失败后应自动删 .part 并重试成功：${res.exceptionOrNull()}", res.isSuccess)
            assertEquals(2, attempts.get())
            assertArrayEquals(good, File(dir, "checked.onnx").readBytes())
        } finally {
            server.stop(0)
            dir.deleteRecursively()
        }
    }

    @Test
    fun recoversFromTruncatedStreamViaRangeRetry() {
        val dir = newTempDir("dcs_trunc")
        val payload = ByteArray(10_000) { (it * 19 + 2).toByte() }
        val firstCut = 3_500
        val spec = DialogClassifierStorage.ModelFileSpec("trunc.onnx", payload.size.toLong(), sha256(payload))

        val attempts = AtomicInteger(0)
        var secondRange: String? = null
        val (server, baseUrl) = startServer { _, range ->
            val n = attempts.incrementAndGet()
            if (n == 1) {
                Triple(200, emptyMap(), payload.copyOfRange(0, firstCut))
            } else {
                secondRange = range
                val start = parseRangeStart(range)?.toInt() ?: 0
                Triple(206, emptyMap(), payload.copyOfRange(start, payload.size))
            }
        }
        try {
            val res = runBlocking {
                DialogClassifierStorage.downloadPackToDir(
                    dir = dir,
                    files = listOf(spec),
                    urlProvider = { "$baseUrl/${it.name}" },
                    maxRetries = 2,
                    emitState = false,
                )
            }
            assertTrue("首次断流后应保留 .part 并在重试时 Range 续传成功：${res.exceptionOrNull()}", res.isSuccess)
            assertEquals(2, attempts.get())
            assertEquals("bytes=$firstCut-", secondRange)
            assertArrayEquals(payload, File(dir, "trunc.onnx").readBytes())
        } finally {
            server.stop(0)
            dir.deleteRecursively()
        }
    }

    @Test
    fun recoversFromHttp416ByResettingPartAndRetrying() {
        val dir = newTempDir("dcs_416")
        val payload = ByteArray(4096) { (it * 3 + 9).toByte() }
        val spec = DialogClassifierStorage.ModelFileSpec("r416.onnx", payload.size.toLong(), sha256(payload))
        File(dir, "r416.onnx.part").writeBytes(payload.copyOfRange(0, 1000))

        val attempts = AtomicInteger(0)
        val (server, baseUrl) = startServer { _, range ->
            val n = attempts.incrementAndGet()
            if (n == 1 && range != null) {
                Triple(416, emptyMap(), ByteArray(0))
            } else {
                Triple(200, emptyMap(), payload)
            }
        }
        try {
            val res = runBlocking {
                DialogClassifierStorage.downloadPackToDir(
                    dir = dir,
                    files = listOf(spec),
                    urlProvider = { "$baseUrl/${it.name}" },
                    maxRetries = 2,
                    emitState = false,
                )
            }
            assertTrue("收到 416 后应重置 .part 并重试成功：${res.exceptionOrNull()}", res.isSuccess)
            assertEquals(2, attempts.get())
            assertArrayEquals(payload, File(dir, "r416.onnx").readBytes())
        } finally {
            server.stop(0)
            dir.deleteRecursively()
        }
    }

    @Test
    fun cancellationPreservesPartFileForSubsequentResume() {
        val dir = newTempDir("dcs_cancel")
        val payload = ByteArray(256 * 1024) { (it * 5 + 1).toByte() }
        val spec = DialogClassifierStorage.ModelFileSpec("cancel.onnx", payload.size.toLong(), sha256(payload))

        var resumedRange: String? = null
        val (server, baseUrl) = startServer { _, range ->
            val start = parseRangeStart(range)?.toInt() ?: 0
            if (start > 0 && start < payload.size) {
                resumedRange = range
                Triple(206, emptyMap(), payload.copyOfRange(start, payload.size))
            } else {
                Triple(200, emptyMap(), payload)
            }
        }
        try {
            var cancelled = false
            runBlocking {
                val job = launch {
                    try {
                        DialogClassifierStorage.downloadPackToDir(
                            dir = dir,
                            files = listOf(spec),
                            urlProvider = { "$baseUrl/${it.name}" },
                            maxRetries = 1,
                            emitState = false,
                            onProgress = { p ->
                                if (p >= 0.2f && p < 0.9f) {
                                    throw CancellationException("simulated user cancel")
                                }
                            },
                        )
                    } catch (_: CancellationException) {
                        cancelled = true
                    }
                }
                job.join()
            }
            assertTrue("应触发取消", cancelled)
            val part = File(dir, "cancel.onnx.part")
            assertTrue("用户取消下载后必须保留 .part 供断点续传", part.isFile && part.length() > 0L)
            assertFalse("取消后不应产出最终目标文件", File(dir, "cancel.onnx").exists())
            val savedLen = part.length()

            // 二次启动应直接从 savedLen 处 Range 断点续传并校验通过
            val resumed = runBlocking {
                DialogClassifierStorage.downloadPackToDir(
                    dir = dir,
                    files = listOf(spec),
                    urlProvider = { "$baseUrl/${it.name}" },
                    maxRetries = 1,
                    emitState = false,
                )
            }
            assertTrue("断点续传应成功：${resumed.exceptionOrNull()}", resumed.isSuccess)
            assertEquals("bytes=$savedLen-", resumedRange)
            assertArrayEquals(payload, File(dir, "cancel.onnx").readBytes())
        } finally {
            server.stop(0)
            dir.deleteRecursively()
        }
    }

    @Test
    fun deleteDuringDownloadPreventsStaleStateOverwriteAndFailureBumpsGeneration() {
        val dir = newTempDir("dcs_del_race")
        val payload = ByteArray(256 * 1024) { (it * 7 + 3).toByte() }
        val spec = DialogClassifierStorage.ModelFileSpec("race.onnx", payload.size.toLong(), sha256(payload))

        // 1. 下载失败时必须递增 generation，让设置页刷新断点字节数
        val (failServer, failUrl) = startServer { _, _ ->
            Triple(500, emptyMap(), ByteArray(0))
        }
        try {
            val genBefore = DialogClassifierStorage.generation.value
            val failRes = runBlocking {
                DialogClassifierStorage.downloadPackToDir(
                    dir = dir,
                    files = listOf(spec),
                    urlProvider = { "$failUrl/${it.name}" },
                    maxRetries = 1,
                    emitState = true,
                )
            }
            assertTrue("HTTP 500 应返回失败", failRes.isFailure)
            assertTrue(
                "失败后应递增 generation 触发设置页刷新",
                DialogClassifierStorage.generation.value > genBefore,
            )
            assertTrue(DialogClassifierStorage.progress.value.error != null)
        } finally {
            failServer.stop(0)
        }

        // 2. 下载进行中调用 deleteDirAndReset：旧协程退出绝不得反手把 progress 覆写成「已取消 + 旧字节数」
        val (okServer, okUrl) = startServer { _, _ ->
            Triple(200, emptyMap(), payload)
        }
        try {
            var triggeredDelete = false
            var cancelled = false
            runBlocking {
                val job = launch {
                    try {
                        DialogClassifierStorage.downloadPackToDir(
                            dir = dir,
                            files = listOf(spec),
                            urlProvider = { "$okUrl/${it.name}" },
                            maxRetries = 1,
                            emitState = true,
                            onProgress = { p ->
                                if (!triggeredDelete && p >= 0.2f && p < 0.9f) {
                                    triggeredDelete = true
                                    DialogClassifierStorage.deleteDirAndReset(dir)
                                }
                            },
                        )
                    } catch (_: CancellationException) {
                        cancelled = true
                    }
                }
                job.join()
            }
            assertTrue("应触发删除清理", triggeredDelete)
            assertTrue("删除后在途下载应因 deleteEpoch 立即取消退出", cancelled)
            val snap = DialogClassifierStorage.progress.value
            assertFalse("删除后不得处于下载态", snap.downloading)
            assertEquals("已取消旧协程绝不得反手覆写旧字节数", 0L, snap.downloadedBytes)
            assertEquals("已取消旧协程绝不得反手覆写 currentFile 为已取消", "", snap.currentFile)
            assertFalse("删除后的目录不应残留半截 .part", File(dir, "race.onnx.part").exists())
        } finally {
            okServer.stop(0)
            dir.deleteRecursively()
        }
    }
}

/**
 * 仅依赖 java.base 的最小 HTTP/1.1 测试服务（Android unitTest 编译类路径不提供 jdk.httpserver）。
 * 每请求返回 Content-Length 并关闭连接，支持 GET 路径、Range 请求头、自定义状态码与响应头。
 */
private class TestHttpServer(
    private val handler: (path: String, rangeHeader: String?) -> Triple<Int, Map<String, String>, ByteArray>,
) {
    private val serverSocket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val executor = Executors.newCachedThreadPool()
    val port: Int = serverSocket.localPort

    init {
        Thread {
            while (!serverSocket.isClosed) {
                val socket = runCatching { serverSocket.accept() }.getOrNull() ?: break
                executor.execute { handle(socket) }
            }
        }.apply {
            isDaemon = true
            name = "dialog-storage-test-http"
            start()
        }
    }

    private fun handle(socket: Socket) {
        socket.use { s ->
            runCatching {
                s.soTimeout = 5_000
                val reader = s.getInputStream().bufferedReader(Charsets.UTF_8)
                val requestLine = reader.readLine() ?: return@runCatching
                var range: String? = null
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    val idx = line.indexOf(':')
                    if (idx > 0 && line.substring(0, idx).trim().equals("Range", ignoreCase = true)) {
                        range = line.substring(idx + 1).trim()
                    }
                }
                val path = requestLine.split(' ').getOrNull(1).orEmpty().substringBefore('?').removePrefix("/")
                val (code, headers, body) = handler(path, range)
                val out = s.getOutputStream()
                val reason = when (code) {
                    200 -> "OK"
                    206 -> "Partial Content"
                    416 -> "Range Not Satisfiable"
                    else -> "Status"
                }
                val head = buildString {
                    append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n")
                    for ((k, v) in headers) append(k).append(": ").append(v).append("\r\n")
                    append("Content-Length: ").append(body.size).append("\r\n")
                    append("Accept-Ranges: bytes\r\n")
                    append("Connection: close\r\n\r\n")
                }
                out.write(head.toByteArray(Charsets.UTF_8))
                var offset = 0
                while (offset < body.size) {
                    val n = minOf(8192, body.size - offset)
                    out.write(body, offset, n)
                    offset += n
                }
                out.flush()
            }
        }
    }

    @Suppress("UNUSED_PARAMETER")
    fun stop(delaySeconds: Int) {
        runCatching { serverSocket.close() }
        executor.shutdownNow()
    }
}
