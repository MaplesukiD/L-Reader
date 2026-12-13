package com.github.maplesukid.lreader.hearbook.data

import com.github.maplesukid.database.entities.hearbook.ReplaceRuleEntity
import java.security.MessageDigest

/**
 * 文本替换规则（P9.1）。
 *
 * 统一入口：一处改，多处同源——
 * - 正文显示：[ChapterLoader.parse] 分句之前执行；
 * - 朗读/合成：走同一份 parse 结果，自然同源；
 * - 索引：建 FTS 行之前执行；搜索查询同样执行一遍后再分词。
 *
 * scope 语义：`all` 全场景；`display` 只显示与朗读；`index` 只索引与搜索查询。
 * （查询走 index 口径：索引建在规则后的文本上，查询不做同样的归一化就查不中。）
 */
data class ReplaceRule(
    val id: Long = 0L,
    val name: String,
    val pattern: String,
    val replacement: String,
    val scope: String = ReplaceRules.SCOPE_ALL,
    val enabled: Boolean = true,
    val sort: Int = 0,
) {
    fun toEntity() = ReplaceRuleEntity(
        id = id,
        name = name,
        pattern = pattern,
        replacement = replacement,
        scope = scope,
        enabled = enabled,
        sort = sort,
    )

    companion object {
        fun fromEntity(e: ReplaceRuleEntity) = ReplaceRule(
            id = e.id,
            name = e.name,
            pattern = e.pattern,
            replacement = e.replacement,
            scope = e.scope,
            enabled = e.enabled,
            sort = e.sort,
        )
    }
}

object ReplaceRules {

    const val SCOPE_ALL = "all"
    const val SCOPE_DISPLAY = "display"
    const val SCOPE_INDEX = "index"

    fun scopeLabel(scope: String): String = when (scope) {
        SCOPE_DISPLAY -> "仅显示"
        SCOPE_INDEX -> "仅索引"
        else -> "全部"
    }

    /** 保存前校验：编译不过的正则直接拦下，不入库 */
    fun isValidPattern(pattern: String): Boolean = runCatching {
        Regex(pattern)
        true
    }.getOrDefault(false)

    private val regexCache = java.util.concurrent.ConcurrentHashMap<String, Regex>()

    private fun compiledRegex(pattern: String): Regex? =
        regexCache[pattern] ?: runCatching { Regex(pattern) }.getOrNull()?.also {
            if (regexCache.size > 256) regexCache.clear()
            regexCache[pattern] = it
        }

    /**
     * 按 sort/id 排序依次执行；关掉的、scope 不对的跳过；
     * 编译与替换均用 runCatching 兜底，防止 replacement 含 `$` 或尾随 `\` 触发崩溃。
     */
    fun apply(text: String, scope: String, rules: List<ReplaceRule>): String {
        if (text.isEmpty() || rules.isEmpty()) return text
        var out = text
        for (r in rules.sortedWith(compareBy({ it.sort }, { it.id }))) {
            if (!r.enabled) continue
            if (r.scope != SCOPE_ALL && r.scope != scope) continue
            val re = compiledRegex(r.pattern) ?: continue
            out = runCatching { re.replace(out, r.replacement) }.getOrDefault(out)
        }
        return out
    }

    /**
     * 规则版本号：进音频签名 + FTS 重建判断。
     * 只看启用的规则（开关/增删改/排序都改变版本）；空规则集固定 "0"，
     * 无规则的用户签名不变，不触发无谓的重合成。
     */
    fun version(rules: List<ReplaceRule>): String {
        val active = rules.filter { it.enabled }
            .sortedWith(compareBy({ it.sort }, { it.id }))
        if (active.isEmpty()) return "0"
        val joined = active.joinToString("\u0000") {
            "${it.pattern}\u0000${it.replacement}\u0000${it.scope}"
        }
        val md5 = MessageDigest.getInstance("MD5").digest(joined.toByteArray())
        return md5.joinToString("") { "%02x".format(it) }.take(8)
    }

    /**
     * 内置默认规则：只做高确定性的清理，误伤正文的都不默认开。
     * - \r、�、连续空行：排版噪音；
     * - 含 URL 的整行、典型盗版/广告行：整行删除（留空行由空行压缩收掉，注意 sort 在后）。
     */
    fun defaults(): List<ReplaceRule> = listOf(
        ReplaceRule(name = "去回车符", pattern = "\r", replacement = "", scope = SCOPE_ALL, sort = 10),
        ReplaceRule(name = "全角空格转半角", pattern = "　", replacement = " ", scope = SCOPE_ALL, sort = 20),
        ReplaceRule(name = "去乱码替换符", pattern = "�", replacement = "", scope = SCOPE_ALL, sort = 30),
        ReplaceRule(
            name = "删链接行",
            pattern = "(?m)^.*?(https?://|www\\.)\\S*.*$",
            replacement = "",
            scope = SCOPE_ALL,
            sort = 40,
        ),
        ReplaceRule(
            name = "删广告行",
            pattern = "(?m)^.*?(本书首发|最新章节.+请到|盗版必究|请支持正版|未完待续.+请搜索).*$",
            replacement = "",
            scope = SCOPE_ALL,
            sort = 50,
        ),
        ReplaceRule(name = "压缩连续空行", pattern = "\n{3,}", replacement = "\n\n", scope = SCOPE_ALL, sort = 60),
    )
}
