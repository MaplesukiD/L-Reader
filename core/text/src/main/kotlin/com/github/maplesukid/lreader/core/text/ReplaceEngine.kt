package com.github.maplesukid.lreader.core.text

import com.github.maplesukid.lreader.core.model.settings.ReplaceRule
import com.github.maplesukid.lreader.core.model.settings.ReplaceScope
import com.github.maplesukid.lreader.core.model.settings.rulesVersion

/**
 * Pure replacement-rule engine. Room entity mapping lives in `core:data`, never here.
 */
object ReplaceEngine {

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
     * Applies enabled rules in (sort, id) order. Compilation and replacement are
     * guarded so a bad replacement string cannot crash the reader.
     */
    fun apply(text: String, scope: ReplaceScope, rules: List<ReplaceRule>): String {
        if (text.isEmpty() || rules.isEmpty()) return text
        var out = text
        for (r in rules.sortedWith(compareBy({ it.sort }, { it.id }))) {
            if (!r.enabled) continue
            if (r.scope != ReplaceScope.ALL && r.scope != scope) continue
            val re = compiledRegex(r.pattern) ?: continue
            out = runCatching { re.replace(out, r.replacement) }.getOrDefault(out)
        }
        return out
    }

    /**
     * Version of the active rule set, used by audio signatures and search-index
     * invalidation. Empty sets are stable at "0".
     */
    fun version(rules: List<ReplaceRule>): String = rulesVersion(rules)

    fun defaults(): List<ReplaceRule> = listOf(
        ReplaceRule(name = "去回车符", pattern = "\r", replacement = "", scope = ReplaceScope.ALL, sort = 10),
        ReplaceRule(name = "全角空格转半角", pattern = "　", replacement = " ", scope = ReplaceScope.ALL, sort = 20),
        ReplaceRule(name = "去乱码替换符", pattern = "�", replacement = "", scope = ReplaceScope.ALL, sort = 30),
        ReplaceRule(
            name = "删链接行",
            pattern = "(?m)^.*?(https?://|www\\.)\\S*.*$",
            replacement = "",
            scope = ReplaceScope.ALL,
            sort = 40,
        ),
        ReplaceRule(
            name = "删广告行",
            pattern = "(?m)^.*?(本书首发|最新章节.+请到|盗版必究|请支持正版|未完待续.+请搜索).*$",
            replacement = "",
            scope = ReplaceScope.ALL,
            sort = 50,
        ),
        ReplaceRule(name = "压缩连续空行", pattern = "\n{3,}", replacement = "\n\n", scope = ReplaceScope.ALL, sort = 60),
    )
}
