package com.github.maplesukid.tts.local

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

    /** 系统语音（已从默认目录移除，仅保留常量兼容历史数据） */
    const val SYSTEM = "system"

    /** 女青全文：标贝纯中文 Matcha + Vocos 22.05kHz 高清播音女声 */
    const val FEMALE_YOUNG = "baker_female"

    /** 男青全文：Piper zh_CN-chaowen-medium 沉稳男声（22.05kHz，适合旁白） */
    const val MALE_YOUNG = "chaowen_male"

    /** 情绪男声：vits-zh-hf-fanchen-wnj 凡尘男声（16kHz，情绪起伏强，适合男声对白） */
    const val MALE_EMOTION = "wnj_male"

    // 兼容历史版本与旧持久化键值迁移的别名
    const val MELO = FEMALE_YOUNG
    const val MULTI_ROLE = MALE_EMOTION
    const val KOKORO = MALE_EMOTION

    val all: List<TtsModelInfo> = listOf(
        TtsModelInfo(
            id = MALE_YOUNG,
            name = "沉稳男声 - 超文",
            sampleRate = 22050,
            version = "piper-chaowen-v3",
            voices = listOf(TtsVoice(0, "沉稳男声")),
            sizeMb = 65,
            summary = "清朗平稳、久听不累，适合全文旁白",
        ),
        TtsModelInfo(
            id = MALE_EMOTION,
            name = "情绪男声 - 凡尘",
            sampleRate = 16000,
            version = "vits-fanchen-wnj-v1",
            voices = listOf(TtsVoice(0, "情绪男声")),
            sizeMb = 125,
            summary = "语气起伏丰富、表现力强，适合男角色对话",
        ),
        TtsModelInfo(
            id = FEMALE_YOUNG,
            name = "清亮女声 - 标贝",
            sampleRate = 22050,
            version = "matcha-baker-22k-v2",
            voices = listOf(TtsVoice(0, "清亮女声")),
            sizeMb = 140,
            summary = "干净自然、清晰耐听，适合女角色对话或全书女声",
        ),
    )

    /** 音色短名（统一按 " - " 拆分，兼容历史 " ·" / "（"，全仓单一事实源） */
    fun shortName(modelId: String): String =
        byId(modelId).name
            .substringBefore(" - ")
            .substringBefore(" ·")
            .substringBefore("（")

    fun normalizeId(id: String): String = when (id) {
        "melo", "xiaoya_female", "matcha_female", "kokoro_female" -> FEMALE_YOUNG
        "kokoro_male" -> MALE_YOUNG
        "kokoro_v1_1", "kokoro" -> MALE_EMOTION
        else -> id
    }

    /** 各语音包独立存放，互不共享目录与下载进度 */
    fun sharedPackId(modelId: String): String = normalizeId(modelId)

    fun defaultVoiceId(modelId: String): Int = 0

    fun byId(id: String): TtsModelInfo {
        val norm = normalizeId(id)
        return all.firstOrNull { it.id == norm } ?: all.first()
    }

    /** 音色名，找不到就退回「默认」 */
    fun voiceName(modelId: String, voiceId: Int): String =
        byId(modelId).voices.firstOrNull { it.id == voiceId }?.name ?: "默认"
}
