import com.android.build.gradle.LibraryExtension
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.getByType

/**
 * Android + Compose 模块统一配置：Compose 开关与 BOM 依赖集中在这里。
 */
plugins {
    id("lreader.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

extensions.configure<LibraryExtension> {
    buildFeatures {
        compose = true
    }
}

dependencies {
    val bom = platform(libs.findLibrary("compose-bom").get())
    add("implementation", bom)
    add("implementation", libs.findBundle("compose").get())
    add("implementation", libs.findBundle("compose-material3").get())
    add("implementation", libs.findLibrary("lifecycle-runtime-compose").get())
    add("implementation", libs.findLibrary("lifecycle-viewmodel-compose").get())
}
