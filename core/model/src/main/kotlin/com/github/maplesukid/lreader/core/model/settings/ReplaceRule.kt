package com.github.maplesukid.lreader.core.model.settings

import java.security.MessageDigest

enum class ReplaceScope(val wireValue: String) {
    ALL("all"),
    DISPLAY("display"),
    INDEX("index"),
    ;

    companion object {
        fun fromWire(value: String): ReplaceScope =
            entries.firstOrNull { it.wireValue == value } ?: ALL
    }
}

/** User-defined text replacement rule; no Room entity here. */
data class ReplaceRule(
    val id: Long = 0L,
    val name: String,
    val pattern: String,
    val replacement: String,
    val scope: ReplaceScope = ReplaceScope.ALL,
    val enabled: Boolean = true,
    val sort: Int = 0,
)

/** Stable short hash of active rules; used by audio signatures and FTS invalidation. */
fun rulesVersion(rules: List<ReplaceRule>): String {
    val active = rules.filter { it.enabled }
        .sortedWith(compareBy({ it.sort }, { it.id }))
    if (active.isEmpty()) return "0"
    val joined = active.joinToString("\u0000") {
        "${it.pattern}\u0000${it.replacement}\u0000${it.scope.wireValue}"
    }
    val md5 = MessageDigest.getInstance("MD5").digest(joined.toByteArray())
    return md5.joinToString("") { "%02x".format(it) }.take(8)
}
