pluginManagement {
    repositories {
        gradlePluginPortal()
        google()
        mavenCentral()
    }
    includeBuild("build-logic")
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven(url = "https://jitpack.io")
    }
}

rootProject.name = "L-Reader"

include(":app")

include(":core:model")
include(":core:text")
include(":core:common")
include(":core:ui")
include(":core:diagnostics")
include(":core:data-api")
include(":core:database")
include(":core:data")
include(":core:audio-api")
include(":core:audio")
include(":core:tts-api")
include(":core:tts")
include(":core:usecase")
include(":core:session")
include(":core:update-api")
include(":core:update")

include(":feature:shelf")
include(":feature:reader")
include(":feature:listen")
include(":feature:settings")
include(":feature:update")

// 性能工具模块：不参与产品依赖白名单，也不产生发布产物。
include(":macrobenchmark")
include(":baselineprofile")
