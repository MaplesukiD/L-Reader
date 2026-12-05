package com.github.maplesukid.tts.local

/**
 * 内置模型与音色目录。
 *
 * - `melo`：MeloTTS zh_en int8，单音色，体积小、加载快，默认用它
 * - `kokoro`：Kokoro-82M multi-lang v1.0 int8，8 个中文音色，用于多角色朗读
 *
 * 音色 ID 是模型内部的 speaker id（Kokoro v1.0 文档：45~52 为中文音色）。
 */
object TtsModels {

    const val MELO = "melo"
    const val KOKORO = "kokoro"

    /** 系统语音：不占体积不断网，模型文件缺失时的退路；音色列表跟设备走 */
    const val SYSTEM = "system"

    val all: List<TtsModelInfo> = listOf(
        TtsModelInfo(
            id = MELO,
            name = "Melo 中文",
            sampleRate = 24000,
            version = "melo-v1",
            voices = listOf(TtsVoice(0, "默认女声")),
        ),
        TtsModelInfo(
            id = SYSTEM,
            name = "系统语音",
            sampleRate = 16000,
            version = "system-v1",
            voices = emptyList(),
        ),
        TtsModelInfo(
            id = KOKORO,
            name = "Kokoro 多音色",
            sampleRate = 24000,
            version = "kokoro-v1",
            voices = listOf(
                TtsVoice(45, "晓北"),
                TtsVoice(46, "晓妮"),
                TtsVoice(47, "晓晓"),
                TtsVoice(48, "晓伊"),
                TtsVoice(49, "云健"),
                TtsVoice(50, "云希"),
                TtsVoice(51, "云夏"),
                TtsVoice(52, "云扬"),
            ),
        ),
    )

    fun byId(id: String): TtsModelInfo =
        all.firstOrNull { it.id == id } ?: all.first()

    /** 音色名，找不到就退回「默认」 */
    fun voiceName(modelId: String, voiceId: Int): String =
        byId(modelId).voices.firstOrNull { it.id == voiceId }?.name ?: "默认"
}
