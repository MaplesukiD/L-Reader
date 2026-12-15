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

    /** 男青全文：Piper zh_CN-chaowen-medium 清朗男声（22.05kHz） */
    const val MALE_YOUNG = "chaowen_male"

    /** 多角色多声线：Kokoro v1.1 中文版（内置多组男/女中文声线，单模型自由搭配旁白与对白） */
    const val MULTI_ROLE = "kokoro_v1_1"

    // 兼容历史版本与旧持久化键值迁移的别名
    const val MELO = FEMALE_YOUNG
    const val KOKORO = MULTI_ROLE

    val all: List<TtsModelInfo> = listOf(
        TtsModelInfo(
            id = MULTI_ROLE,
            name = "多角色 · Kokoro v1.1",
            sampleRate = 24000,
            version = "kokoro-v1_1",
            voices = listOf(
                TtsVoice(58, "男青 · 沉稳"),
                TtsVoice(62, "男青 · 清朗"),
                TtsVoice(68, "男青 · 磁性"),
                TtsVoice(3, "女青 · 清亮"),
                TtsVoice(10, "女青 · 温柔"),
                TtsVoice(18, "少女 · 灵动"),
            ),
            sizeMb = 180,
            summary = "Kokoro v1.1 中文多说话人模型（单模型内置 6 组精选男女声线，支持自由搭配旁白与对白）",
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
        "melo", "xiaoya_female", "matcha_female", "kokoro_female" -> FEMALE_YOUNG
        "wnj_male", "kokoro_male" -> MALE_YOUNG
        "kokoro_v1_1", "kokoro" -> MULTI_ROLE
        else -> id
    }

    /** 各语音包独立存放，互不共享目录与下载进度 */
    fun sharedPackId(modelId: String): String = normalizeId(modelId)

    fun defaultVoiceId(modelId: String): Int = when (normalizeId(modelId)) {
        MULTI_ROLE -> 58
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
