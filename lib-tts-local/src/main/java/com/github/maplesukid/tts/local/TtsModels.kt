package com.github.maplesukid.tts.local

/**
 * 语音引擎与离线语音包目录（方案 A：本体不内置模型，按需从国内镜像下载到应用私有存储）。
 *
 * 四大听书模式：
 * 1. `system`：系统本地 TTS（兜底免下载，0 MB）
 * 2. `baker_female`：女青全文（标贝纯中文 Matcha + Vocos，无英文口音）
 * 3. `wnj_male`：男青全文（纯中文青年男声 VITS）
 * 4. `kokoro_v1_1`：多角色多声线（Kokoro v1.1-zh 100 个纯中文男女声线，支持智能按上下文切换角色）
 */
object TtsModels {

    /** 系统语音：不占体积不需下载，开箱即用兜底 */
    const val SYSTEM = "system"

    /** 女青全文：标贝纯中文女青年（Matcha + Vocos） */
    const val FEMALE_YOUNG = "baker_female"

    /** 男青全文：纯中文男青年（VITS wnj） */
    const val MALE_YOUNG = "wnj_male"

    /** 多角色多声线：Kokoro v1.1-zh（含 55 女青 + 45 男青） */
    const val MULTI_ROLE = "kokoro_v1_1"

    // 兼容旧代码引用的别名
    const val MELO = FEMALE_YOUNG
    const val KOKORO = MULTI_ROLE

    /** 多角色模型精选女声 ID（zf 3..57）与男声 ID（zm 58..102），用于自动按说话人性别分配声线 */
    val multiRoleFemaleIds = listOf(3, 6, 10, 14, 18, 22)
    val multiRoleMaleIds = listOf(58, 60, 62, 65, 68, 72)

    val all: List<TtsModelInfo> = listOf(
        TtsModelInfo(
            id = SYSTEM,
            name = "系统语音（兜底）",
            sampleRate = 16000,
            version = "system-v1",
            voices = emptyList(),
            sizeMb = 0,
            summary = "不占存储空间、免下载，调用设备系统语音引擎",
        ),
        TtsModelInfo(
            id = FEMALE_YOUNG,
            name = "女青全文 · 标贝纯中文",
            sampleRate = 22050,
            version = "baker-v1",
            voices = listOf(TtsVoice(0, "标准女青")),
            sizeMb = 126,
            summary = "纯中文标贝女声数据集（Matcha+Vocos），吐字清晰无洋腔",
        ),
        TtsModelInfo(
            id = MALE_YOUNG,
            name = "男青全文 · 纯中文男声",
            sampleRate = 16000,
            version = "wnj-v1",
            voices = listOf(TtsVoice(0, "青年男声")),
            sizeMb = 118,
            summary = "纯中文单人青年男声模型，适合小说全文旁白朗读",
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
            sizeMb = 180,
            summary = "Kokoro v1.1 中文版（含男女声线），自动识别旁白与男女角色对话切换",
        ),
    )

    fun normalizeId(id: String): String = when (id) {
        "melo" -> FEMALE_YOUNG
        "kokoro" -> MULTI_ROLE
        else -> id
    }

    fun byId(id: String): TtsModelInfo {
        val norm = normalizeId(id)
        return all.firstOrNull { it.id == norm } ?: all.first()
    }

    /** 音色名，找不到就退回「默认」 */
    fun voiceName(modelId: String, voiceId: Int): String =
        byId(modelId).voices.firstOrNull { it.id == voiceId }?.name ?: "默认"
}
