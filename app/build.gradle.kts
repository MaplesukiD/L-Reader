import java.util.Properties

plugins {
    alias(libs.plugins.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.roborazzi)
}

// 版本号来自发布 tag；本地回退到最近的 vX.Y.Z。
fun resolveVersionName(): String {
    val ciTag = System.getenv("GITHUB_REF_NAME")
    if (ciTag != null && ciTag.startsWith("v")) return ciTag.substring(1)
    val described = providers.exec {
        commandLine("git", "describe", "--tags", "--abbrev=0", "--match", "v*")
        isIgnoreExitValue = true
    }.standardOutput.asText.get().trim()
    return if (Regex("""v\d+\.\d+\.\d+""").matches(described)) described.substring(1) else "1.1.1"
}

val appVersionName: String = resolveVersionName()
val appBuildTime: Long = System.currentTimeMillis() / 1000

android {
    namespace = "com.github.maplesukid.lreader"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.github.maplesukid.lreader"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        // 版本号每分钟递增：保证同一次提交重复编译也能覆盖安装
        versionCode = (appBuildTime / 60).toInt()
        versionName = appVersionName

        // sherpa-onnx 只提供 arm64 产物
        ndk { abiFilters += "arm64-v8a" }

        buildConfigField("long", "BUILD_TIME", "${appBuildTime}L")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        checkReleaseBuilds = false
        checkDependencies = true
    }

    signingConfigs {
        create("release") {
            val propsFile = rootProject.file("local.properties")
            if (propsFile.exists()) {
                val props = Properties()
                propsFile.inputStream().use { props.load(it) }
                val keyPath = props.getProperty("KEY_PATH")
                if (keyPath != null) {
                    storeFile = file(keyPath)
                    storePassword = props.getProperty("KEY_PASSWORD")
                    keyAlias = props.getProperty("ALIAS_NAME")
                    keyPassword = props.getProperty("ALIAS_PASSWORD")
                }
            }
        }
    }

    buildTypes {
        release {
            // 只有配置了签名密钥才挂签名：ci.yml 无密钥时应能构建未签名 release 包
            // （R8 仍照常验证）；真正发布由 release-apk.yml 注入密钥后签名。
            if (signingConfigs.getByName("release").storeFile != null) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "_debug"
        }
    }

    // app / dev 双风味共存安装
    flavorDimensions += "version"
    productFlavors {
        create("app") { dimension = "version" }
        create("dev") {
            dimension = "version"
            applicationIdSuffix = ".dev"
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    packaging {
        resources.excludes += setOf("META-INF/*")
    }

    androidResources {
        // 模型文件运行期由 AssetManager 直接读，避免解压翻倍
        noCompress += listOf("onnx", "fst", "bin")
    }

    androidComponents {
        // 截图/Compose UI 测试只跑 debug 变体；release 单测没有 Activity 清单
        beforeVariants(selector().withBuildType("release")) { it.enableUnitTest = false }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

roborazzi {
    outputDir.set(layout.projectDirectory.dir("screenshot"))
}

tasks.withType<Test>().configureEach {
    // Robolectric SQLite 固定 LEGACY，与 core 模块保持一致
    systemProperty("robolectric.sqliteMode", "LEGACY")
    // 截图基线在 Windows 录制，CI(Linux) 渲染不同会误报，截图验证已弃用，不参与测试。
    exclude("**/ScreensScreenshotTest*")
}

dependencies {
    coreLibraryDesugaring(libs.desugar)

    implementation(project(":core:model"))
    implementation(project(":core:text"))
    implementation(project(":core:common"))
    implementation(project(":core:ui"))
    implementation(project(":core:diagnostics"))
    implementation(project(":core:data-api"))
    implementation(project(":core:data"))
    implementation(project(":core:audio-api"))
    implementation(project(":core:audio"))
    implementation(project(":core:tts-api"))
    implementation(project(":core:tts"))
    // sherpa-onnx 由 core:tts 以 compileOnly 引（编译可见），AAR 在此真正打进 APK。
    // 本地 AAR 只能由 application 模块打包，library 模块打会触发 bundleAar 报错。
    implementation(files("../core/tts/libs/sherpa-onnx.aar"))
    implementation(project(":core:usecase"))
    implementation(project(":core:session"))
    implementation(project(":core:update-api"))
    implementation(project(":core:update"))

    implementation(project(":feature:shelf"))
    implementation(project(":feature:reader"))
    implementation(project(":feature:listen"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:update"))

    implementation(libs.bundles.andorid.base)
    implementation(libs.activityKtx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.timber)
    implementation(libs.bundles.media3)
    implementation(libs.media3.session)

    val composeBom = platform(libs.compose.bom)
    implementation(composeBom)
    implementation(libs.bundles.compose)
    implementation(libs.bundles.compose.material3)
    implementation(libs.bundles.lifecycle)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.test.core)
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(composeBom)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    debugImplementation(libs.compose.ui.test.manifest)
    androidTestImplementation(libs.ext.junit)
    androidTestImplementation(libs.espresso.core)
}
