/**
 * 模块依赖白名单：唯一权威来源。
 *
 * 规则：
 * - 产品模块必须登记；未登记即失败。
 * - 每个模块声明的 project 依赖必须命中白名单（api/implementation/runtimeOnly 等所有生产配置）。
 * - 测试/基准配置单独放行，不参与产品边界。
 */
object ArchitectureRules {

    val productModules: Set<String> = setOf(
        ":app",
        ":feature:shelf",
        ":feature:reader",
        ":feature:listen",
        ":feature:settings",
        ":feature:update",
        ":core:model",
        ":core:text",
        ":core:common",
        ":core:ui",
        ":core:diagnostics",
        ":core:data-api",
        ":core:database",
        ":core:data",
        ":core:audio-api",
        ":core:audio",
        ":core:tts-api",
        ":core:tts",
        ":core:usecase",
        ":core:session",
        ":core:update-api",
        ":core:update",
    )

    /** 纯 Kotlin 模块：禁止 Android/Compose/Room/app/feature 依赖。 */
    val pureModules: Set<String> = setOf(
        ":core:model",
        ":core:text",
        ":core:common",
        ":core:diagnostics",
        ":core:data-api",
        ":core:audio-api",
        ":core:tts-api",
        ":core:update-api",
        ":core:usecase",
        ":core:session",
    )

    val allowedDependencies: Map<String, Set<String>> = mapOf(
        ":app" to setOf(
            ":feature:shelf", ":feature:reader", ":feature:listen", ":feature:settings", ":feature:update",
            ":core:model", ":core:text", ":core:common", ":core:ui", ":core:diagnostics",
            ":core:data-api", ":core:data", ":core:database",
            ":core:audio-api", ":core:audio", ":core:tts-api", ":core:tts",
            ":core:usecase", ":core:session", ":core:update-api", ":core:update",
        ),
        ":feature:shelf" to setOf(":core:model", ":core:ui", ":core:usecase", ":core:session"),
        ":feature:reader" to setOf(
            ":core:model", ":core:text", ":core:ui", ":core:usecase", ":core:session",
        ),
        ":feature:listen" to setOf(
            ":core:model", ":core:ui", ":core:usecase", ":core:session", ":core:audio-api", ":core:tts-api",
        ),
        ":feature:settings" to setOf(":core:model", ":core:ui", ":core:usecase", ":core:session"),
        ":feature:update" to setOf(":core:ui", ":core:update-api"),
        ":core:session" to setOf(":core:model", ":core:usecase", ":core:audio-api", ":core:diagnostics"),
        ":core:usecase" to setOf(
            ":core:model", ":core:text", ":core:data-api", ":core:audio-api", ":core:tts-api", ":core:diagnostics",
        ),
        ":core:data" to setOf(
            ":core:data-api", ":core:database", ":core:model", ":core:common", ":core:diagnostics",
        ),
        ":core:audio" to setOf(
            ":core:audio-api", ":core:data-api", ":core:model", ":core:text", ":core:tts-api", ":core:diagnostics",
        ),
        ":core:tts" to setOf(":core:tts-api"),
        ":core:update" to setOf(":core:update-api", ":core:diagnostics"),
        ":core:text" to setOf(":core:model", ":core:common"),
        ":core:ui" to emptySet(),
        ":core:database" to emptySet(),
        ":core:model" to emptySet(),
        ":core:common" to emptySet(),
        ":core:diagnostics" to setOf(":core:common"),
        ":core:data-api" to setOf(":core:model", ":core:common"),
        ":core:audio-api" to setOf(":core:model", ":core:common"),
        ":core:tts-api" to setOf(":core:model"),
        ":core:update-api" to emptySet(),
    )

    /** 非生产配置：单独放行，避免测试实现影响模块边界。 */
    fun isVerificationConfiguration(name: String): Boolean {
        val lower = name.lowercase()
        return lower.contains("test") || lower.contains("benchmark") || lower.contains("lint")
    }
}
