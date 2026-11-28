package com.github.jing332.tts.speech.edge

import android.content.Context
import com.github.jing332.database.entities.systts.source.EdgeTtsSource
import com.github.jing332.tts.exception.EngineException
import com.github.jing332.tts.speech.EngineState
import com.github.jing332.tts.speech.TextToSpeechProvider
import com.github.jing332.tts.synthesizer.SystemParams
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * 微软 Edge 在线朗读引擎（免费，无需 Key）。
 *
 * 协议：连 Edge「大声朗读」用的 WebSocket，发 speech.config + SSML，收回 MP3 分片。
 * 注意 2024 年后服务端要求 Sec-MS-GEC 参数：
 *   SHA256( 100ns 时间戳(每 5 分钟取整) + TRUSTED_CLIENT_TOKEN ) 的十六进制大写。
 */
class EdgeTtsProvider(
    @Suppress("UNUSED_PARAMETER") context: Context,
) : TextToSpeechProvider<EdgeTtsSource>() {

    private companion object {
        const val WSS_BASE =
            "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1"
        const val OUTPUT_FORMAT = "audio-24khz-48kbitrate-mono-mp3"
        const val TIMEOUT_MS = 30_000L
    }

    override var state: EngineState = EngineState.Uninitialized()

    @Volatile
    private var current: WebSocket? = null

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    override fun isSyncPlay(source: EdgeTtsSource): Boolean = false

    override suspend fun onInit() {
        state = EngineState.Initialized
    }

    override fun onStop() {
        runCatching { current?.cancel() }
        current = null
    }

    override fun onDestroy() {
        onStop()
    }

    override suspend fun syncPlay(params: SystemParams, source: EdgeTtsSource) {
        throw EngineException("Edge 引擎不支持直接播放，请关闭『直接播放』")
    }

    override suspend fun getStream(params: SystemParams, source: EdgeTtsSource): InputStream {
        val text = params.text.trim()
        if (text.isEmpty()) throw EngineException("文本为空")

        val mp3 = synthesize(source, text, params)
        if (mp3.isEmpty()) throw EngineException("Edge 合成失败：没有收到音频数据")
        return ByteArrayInputStream(mp3)
    }

    // ------------------------------------------------------------------

    private suspend fun synthesize(
        source: EdgeTtsSource,
        text: String,
        params: SystemParams,
    ): ByteArray = withTimeoutOrNull(TIMEOUT_MS) {
        suspendCancellableCoroutine { cont ->
            val out = ByteArrayOutputStream()
            var finished = false

            fun finish(error: String? = null) {
                if (finished) return
                finished = true
                current = null
                if (error != null) {
                    if (cont.isActive) cont.resume(ByteArray(0))
                } else {
                    if (cont.isActive) cont.resume(out.toByteArray())
                }
            }

            val url = buildString {
                append(WSS_BASE)
                append("?TrustedClientToken=").append(EdgeTtsSource.TRUSTED_TOKEN)
                append("&ConnectionId=").append(UUID.randomUUID().toString().replace("-", ""))
                append("&Sec-MS-GEC=").append(secMsGec())
                append("&Sec-MS-GEC-Version=1-").append(EdgeTtsSource.CHROMIUM_VERSION)
            }

            val request = Request.Builder()
                .url(url)
                .header("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold")
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                            "(KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36 Edg/130.0.0.0"
                )
                .header("Pragma", "no-cache")
                .header("Cache-Control", "no-cache")
                .build()

            val listener = object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    runCatching {
                        webSocket.send(configMessage(source.outputFormat.ifBlank { OUTPUT_FORMAT }))
                        webSocket.send(ssmlMessage(source, text, params))
                    }.onFailure { finish(it.message) }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (text.contains("Path:turn.end")) {
                        runCatching { webSocket.close(1000, null) }
                        finish()
                    }
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    runCatching {
                        val b = bytes.toByteArray()
                        if (b.size < 2) return
                        val headerLen = ((b[0].toInt() and 0xff) shl 8) or (b[1].toInt() and 0xff)
                        if (headerLen <= 0 || 2 + headerLen > b.size) return
                        val header = String(b, 2, headerLen, Charsets.UTF_8)
                        if (!header.contains("Path:audio", ignoreCase = true)) return
                        val start = 2 + headerLen
                        out.write(b, start, b.size - start)
                    }.onFailure { finish(it.message) }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    finish(t.message ?: "WebSocket 连接失败")
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    finish()
                }
            }

            val ws = client.newWebSocket(request, listener)
            current = ws
            cont.invokeOnCancellation {
                runCatching { ws.cancel() }
                current = null
            }
        }
    } ?: ByteArray(0)

    private fun configMessage(format: String): String {
        val ts = timestamp()
        return buildString {
            append("X-Timestamp:").append(ts).append("\r\n")
            append("Content-Type:application/json; charset=utf-8\r\n")
            append("Path:speech.config\r\n\r\n")
            append(
                "{\"context\":{\"synthesis\":{\"audio\":{\"metadataoptions\":"
                        + "{\"sentenceBoundaryEnabled\":\"false\",\"wordBoundaryEnabled\":\"false\"},"
                        + "\"outputFormat\":\"" + format + "\"}}}}"
            )
        }
    }

    private fun ssmlMessage(source: EdgeTtsSource, text: String, params: SystemParams): String {
        val ts = timestamp()
        val reqId = UUID.randomUUID().toString().replace("-", "")
        val ratePct = ((params.speed.coerceIn(0.1f, 3f) - 1f) * 100).toInt()
        val pitchPct = ((params.pitch.coerceIn(0.1f, 3f) - 1f) * 50).toInt()
        val volPct = ((params.volume.coerceIn(0f, 2f) - 1f) * 100).toInt()

        val escaped = text
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")

        val ssml = "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' " +
                "xml:lang='${source.locale}'>" +
                "<voice name='${source.voice}'>" +
                "<prosody rate='${signed(ratePct)}%' pitch='${signed(pitchPct)}%' " +
                "volume='${signed(volPct)}%'>$escaped</prosody>" +
                "</voice></speak>"

        return buildString {
            append("X-RequestId:").append(reqId).append("\r\n")
            append("Content-Type:application/ssml+xml\r\n")
            append("X-Timestamp:").append(ts).append("Z\r\n")
            append("Path:ssml\r\n\r\n")
            append(ssml)
        }
    }

    private fun signed(v: Int): String = if (v >= 0) "+$v" else "$v"

    private fun timestamp(): String =
        SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("GMT") }
            .format(Date())

    /** Sec-MS-GEC：100ns 时间戳（每 5 分钟取整，字符串拼 7 个 0 避免 JS/Kotlin 精度问题） + 令牌 */
    private fun secMsGec(): String {
        var sec = System.currentTimeMillis() / 1000 + 11_644_473_600L
        sec -= sec % 300
        val ticks = sec.toString() + "0000000"
        val md = MessageDigest.getInstance("SHA-256")
        val digest = md.digest((ticks + EdgeTtsSource.TRUSTED_TOKEN).toByteArray(Charsets.US_ASCII))
        return digest.joinToString("") { "%02X".format(it) }
    }
}
