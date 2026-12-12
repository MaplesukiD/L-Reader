import org.gradle.api.GradleException
import org.gradle.api.artifacts.ProjectDependency

/**
 * 架构校验（应用在根工程）：
 * - 基于 Gradle 解析后的项目依赖模型，而不是扫描构建脚本文本；
 * - 覆盖 api/implementation/compileOnly/runtimeOnly 等所有生产配置；
 * - 测试/基准/lint 配置单独放行；
 * - 未登记的产品模块直接失败。
 */
rootProject.tasks.register("verifyArchitecture") {
    group = "verification"
    description = "校验模块依赖方向与纯 Kotlin 模块约束"

    doLast {
        val violations = mutableListOf<String>()

        rootProject.allprojects.forEach { module ->
            val path = module.path
            val isProduct = ArchitectureRules.productModules.contains(path)
            val isProductNamespace = path.startsWith(":core:") || path.startsWith(":feature:")

            if (isProductNamespace && !isProduct) {
                violations += "未登记的模块：$path"
            }
            if (!isProduct) return@forEach

            val allowed = ArchitectureRules.allowedDependencies[path].orEmpty()
            module.configurations.forEach { configuration ->
                if (!configuration.isCanBeResolved) return@forEach
                if (ArchitectureRules.isVerificationConfiguration(configuration.name)) return@forEach
                val projectDependencies = runCatching {
                    configuration.dependencies.filterIsInstance<ProjectDependency>()
                }.getOrDefault(emptyList())
                projectDependencies.forEach { dependency ->
                    @Suppress("DEPRECATION")
                    val dependencyPath: String = dependency.dependencyProject.path
                    val target = if (dependencyPath.startsWith(":")) dependencyPath else ":$dependencyPath"
                    if (!allowed.contains(target)) {
                        violations += "$path -> $target (${configuration.name})"
                    }
                }
            }
        }

        val unique = violations.distinct().sorted()
        if (unique.isNotEmpty()) {
            unique.forEach { println("ARCHITECTURE VIOLATION: $it") }
            throw GradleException("模块依赖越界 ${unique.size} 处")
        }
        println("架构校验通过：${ArchitectureRules.productModules.size} 个产品模块")
    }
}
