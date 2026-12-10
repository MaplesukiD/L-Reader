package com.github.maplesukid.tts.local

/**
 * 语音引擎与离线语音包目录（方案 A：本体不内置模型，按需从阿里云 ModelScope 镜像下载到应用私有存储）。
 *
 * 四大听书模式：
 * 1. `system`：系统本地 TTS（兜底免下载，0 MB）
 * 2. `kokoro_female`：女青全文（基于 Kokoro v1.1 中文自然女声，语调流畅无机械感）
 * 3. `kokoro_male`：男青全文（基于 Kokoro v1.1 中文自然男声，沉稳清朗无机械感）
 * 4. `kokoro_v1_1`：多角色自动配音（Kokoro v1.1 中文男女声线智能切换）
 *
 * 离线高清三模式共用同一个 `kokoro_v1_1` 模型包（约 185 MB），下载一次即可全部解锁，不重复占用空间。
 */
object TtsModels {

    /** 系统语音：不占体积不需下载，开箱即用兜底 */
    const val SYSTEM = "system"

    /** 女青全文：Kokoro v1.1 中文女青年 */
    const val FEMALE_YOUNG = "kokoro_female"

    /** 男青全文：Kokoro v1.1 中文男青年 */
    const val MALE_YOUNG = "kokoro_male"

    /** 多角色多声线：Kokoro v1.1-zh（含 55 女青 + 45 男青） */
    const val MULTI_ROLE = "kokoro_v1_1"

    // 兼容旧版本与持久化键值迁移的别名
    const val MELO = FEMALE_YOUNG
    const val KOKORO = MULTI_ROLE

    /** 多角色模型精选女声 ID（zf 3..57）与男声 ID（zm 58..102），用于自动按说话人性别分配声线 */
    val multiRoleFemaleIds = listOf(3, 10, 18, 6, 14, 22)
    val multiRoleMaleIds = listOf(58, 62, 68, 60, 65, 72)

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
            name = "女青全文 · 高清中文",
            sampleRate = 24000,
            version = "kokoro-v1_1",
            voices = listOf(
                TtsVoice(3, "女青 · 清亮"),
                TtsVoice(10, "女青 · 温柔"),
                TtsVoice(18, "少女 · 灵动"),
            ),
            sizeMb = 200,
            summary = "高清自然中文女声（需先下载上方离线高清语音库，下载一次全解锁）",
        ),
        TtsModelInfo(
            id = MALE_YOUNG,
            name = "男青全文 · 高清中文",
            sampleRate = 24000,
            version = "kokoro-v1_1",
            voices = listOf(
                TtsVoice(58, "男青 · 沉稳"),
                TtsVoice(62, "男青 · 清朗"),
                TtsVoice(68, "男青 · 磁性"),
            ),
            sizeMb = 200,
            summary = "高清自然中文青年男声（旁白质感自然，与高清语音库共用权重）",
        ),
        TtsModelInfo(
            id = MULTI_ROLE,
            name = "多角色自动配音",
            sampleRate = 24000,
            version = "kokoro-v1_1",
            voices = listOf(
                TtsVoice(3, "女青 · 清亮"),
                TtsVoice(10, "女青 · 温柔"),
                TtsVoice(18, "少女 · 灵动"),
                TtsVoice(58, "男青 · 沉稳"),
                TtsVoice(62, "男青 · 清朗"),
                TtsVoice(68, "男青 · 磁性"),
            ),
            sizeMb = 200,
            summary = "自动识别旁白与男女角色对话切换声线（含全部高清男女音色）",
        ),
    )

    fun normalizeId(id: String): String = when (id) {
        "melo", "baker_female" -> FEMALE_YOUNG
        "wnj_male" -> MALE_YOUNG
        "kokoro" -> MULTI_ROLE
        else -> id
    }

    /** 底层物理语音包目录键：女青/男青/多角色共用同一份 Kokoro v1.1 权重 */
    fun sharedPackId(modelId: String): String = when (normalizeId(modelId)) {
        SYSTEM -> SYSTEM
        FEMALE_YOUNG, MALE_YOUNG, MULTI_ROLE -> MULTI_ROLE
        else -> normalizeId(modelId)
    }

    fun defaultVoiceId(modelId: String): Int = when (normalizeId(modelId)) {
        FEMALE_YOUNG -> 3
        MALE_YOUNG -> 58
        MULTI_ROLE -> 3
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
