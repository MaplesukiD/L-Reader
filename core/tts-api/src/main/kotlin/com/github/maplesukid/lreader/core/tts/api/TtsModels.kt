package com.github.maplesukid.lreader.core.tts.api

/**
 * 语音引擎与离线语音包目录（方案 A：本体不内置模型，按需从国内镜像下载到应用私有存储）。
 *
 * 精简聚焦三大音色模式（移除多角色）：
 * 1. `system`：系统本地 TTS（兜底免下载，0 MB）
 * 2. `baker_female`：女青全文（标贝纯中文 Matcha + 22kHz Vocos，结巴分词+全套 FST，约 140 MB）
 * 3. `chaowen_male`：男青全文（Piper 中文 22kHz 超文清朗男声，纯中文拼音前端，约 65 MB）
 *
 * 两款离线语音包相互独立下载与存储（互不绑定进度条，可按需单独下载或清理）。
 */
object TtsModels {

    /** 系统语音：不占体积不需下载，开箱即用兜底 */
    const val SYSTEM = "system"

    /** 女青全文：标贝纯中文 Matcha + Vocos 22.05kHz 高清播音女声 */
    const val FEMALE_YOUNG = "baker_female"

    /** 男青全文：Piper zh_CN-chaowen-medium 清朗男声（22.05kHz） */
    const val MALE_YOUNG = "chaowen_male"

    // 兼容历史版本与旧持久化键值迁移的别名
    const val MELO = FEMALE_YOUNG

    val all: List<TtsModelInfo> = listOf(
        TtsModelInfo(
            id = SYSTEM,
            name = "系统语音（兜底）",
            sampleRate = 16000,
            version = "system-v1",
            voices = emptyList(),
            sizeMb = 0,
            summary = "免下载、不占存储空间，调用手机系统内置语音引擎",
        ),
        TtsModelInfo(
            id = FEMALE_YOUNG,
            name = "女青全文 · 标贝清朗",
            sampleRate = 22050,
            version = "matcha-baker-22k-v2",
            voices = listOf(TtsVoice(0, "标贝女声")),
            sizeMb = 140,
            summary = "22kHz 标贝录音棚纯中文女声（Matcha + Vocos 声码器，底噪干净无洋腔、带结巴分词词典）",
        ),
        TtsModelInfo(
            id = MALE_YOUNG,
            name = "男青全文 · 超文清朗",
            sampleRate = 22050,
            version = "piper-chaowen-v3",
            voices = listOf(TtsVoice(0, "超文男声")),
            sizeMb = 65,
            summary = "Piper 22kHz 高清中文男声（纯拼音词典断句，带自然句读换气停顿，仅 6 个文件）",
        ),
    )

    fun normalizeId(id: String): String = when (id) {
        "melo", "xiaoya_female", "matcha_female", "kokoro_female", "kokoro_v1_1", "kokoro" -> FEMALE_YOUNG
        "wnj_male", "kokoro_male" -> MALE_YOUNG
        else -> id
    }

    /** 各语音包独立存放，互不共享目录与下载进度 */
    fun sharedPackId(modelId: String): String = normalizeId(modelId)

    fun defaultVoiceId(modelId: String): Int = when (normalizeId(modelId)) {
        FEMALE_YOUNG -> 0
        MALE_YOUNG -> 0
        else -> 0
    }

    fun byId(id: String): TtsModelInfo {
        val norm = normalizeId(id)
        return all.firstOrNull { it.id == norm } ?: all.first()
    }

    /** 音色名，找不到就退回「默认」 */
    fun voiceName(modelId: String, voiceId: Int): String =
        byId(modelId).voices.firstOrNull { it.id == voiceId }?.name ?: "默认"
}
