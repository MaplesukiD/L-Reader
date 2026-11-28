package com.github.jing332.database.entities.systts.source

import android.os.Parcelable
import com.github.jing332.database.entities.systts.BasicAudioFormat
import kotlinx.parcelize.Parcelize
import kotlinx.serialization.Serializable

/**
 * 微软 Edge 在线朗读（免费、无需 Key）。
 *
 * 走的是 Edge 浏览器「大声朗读」用的那条 WebSocket 通道，
 * 音色和 Azure 同源（晓晓 / 云希 / 云扬 …），但不需要订阅密钥。
 *
 * 返回的是 MP3，需要解码，所以 shouldDecode = true。
 */
@Parcelize
@Serializable
data class EdgeTtsSource(
    override val locale: String = "zh-CN",
    override val voice: String = "zh-CN-XiaoxiaoNeural",
    /** 1.0 = 正常语速；最终会换算成 SSML 的 rate 百分比 */
    val speed: Float = 1f,
    val pitch: Float = 1f,
    val volume: Float = 1f,
    /** 输出格式，Edge 支持 24kHz/48kbps mp3 */
    val outputFormat: String = "audio-24khz-48kbitrate-mono-mp3",
) : TextToSpeechSource() {

    override fun getKey(): String = "edge|$locale|$voice|$outputFormat"

    override fun shouldDecode(format: BasicAudioFormat): Boolean = true

    companion object {
        /** Azure / Edge 共用的受信任客户端令牌 */
        const val TRUSTED_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
        const val CHROMIUM_VERSION = "130.0.2849.68"

        /** 常用中文音色，供 UI 下拉选择 */
        val PRESET_VOICES: List<Pair<String, String>> = listOf(
            "zh-CN-XiaoxiaoNeural" to "晓晓 · 女（温柔）",
            "zh-CN-XiaoyiNeural" to "晓伊 · 女（活泼）",
            "zh-CN-YunxiNeural" to "云希 · 男（年轻）",
            "zh-CN-YunjianNeural" to "云健 · 男（浑厚）",
            "zh-CN-YunyangNeural" to "云扬 · 男（播报）",
            "zh-CN-YunxiaNeural" to "云夏 · 男（少年）",
            "zh-CN-liaoning-XiaobeiNeural" to "晓北 · 东北话",
            "zh-CN-shaanxi-XiaoniNeural" to "晓妮 · 陕西话",
        )
    }
}
