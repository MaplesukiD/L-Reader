package com.github.maplesukid.lreader.hearbook

/**
 * 导入时的章节组装器：纯 Kotlin，无 Android/Room 依赖，可单测。
 *
 * 输入是解析顺序的（标题， 正文），输出是实际要写的章节。
 * [ImportPlanChapter] 按解析顺序一一对应（[accept] 内部计数，不需要调用方传序号）。
 *
 * - drop：整章丢弃（parsedIdx 照增，后面的对齐不错位）；
 * - 改名：空标题视为没改；
 * - 拆分优先于合并：关键词命中的行成为新章标题，之后的内容另起一章；
 * - 合并：拼进上一章（还攒在手里的那章），上一章不存在时当普通章。
 */
class ImportAssembler(
    private val plans: List<ImportPlanChapter>,
    private val onWrite: suspend (title: String, text: String, volume: String) -> Unit,
) {
    private var heldTitle: String? = null
    private var heldText: String? = null
    private var heldVolume: String? = null
    private var parsedIdx = 0

    suspend fun accept(rawTitle: String, rawText: String, volume: String = "") {
        if (rawText.isEmpty()) return
        val plan = plans.getOrNull(parsedIdx)
        parsedIdx++
        if (plan?.drop == true) return
        val newTitle = plan?.title?.takeIf { it.isNotBlank() } ?: rawTitle
        val splitKw = plan?.splitKeyword?.takeIf { it.isNotBlank() }
        if (splitKw != null) {
            val lines = rawText.split('\n')
            val at = lines.indexOfFirst { it.contains(splitKw) }
            if (at > 0 && lines.subList(at + 1, lines.size).any { it.isNotBlank() }) {
                val firstPart = lines.subList(0, at).joinToString("\n").trim()
                val rest = lines.subList(at + 1, lines.size).joinToString("\n").trim()
                if (firstPart.isNotEmpty()) {
                    flush()
                    heldTitle = newTitle
                    heldText = firstPart
                    heldVolume = volume
                }
                flush()
                if (rest.isNotEmpty()) {
                    heldTitle = lines[at].trim().take(40)
                    heldText = rest
                    heldVolume = volume
                }
                return
            }
        }
        if (plan?.mergeUp == true && heldTitle != null && heldText != null) {
            heldText = (heldText + "\n" + rawText).trim()
            return
        }
        flush()
        heldTitle = newTitle
        heldText = rawText
        heldVolume = volume
    }

    suspend fun flush() {
        val t = heldTitle
        val b = heldText
        val v = heldVolume
        heldTitle = null
        heldText = null
        heldVolume = null
        if (t != null && b != null) onWrite(t, b, v ?: "")
    }
}
