plugins {
    `kotlin-dsl`
}

group = "com.github.maplesukid.lreader.buildlogic"

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    // 预编译脚本按 id 应用插件，AGP/KGP/Compose 编译器插件必须在运行期类路径上。
    implementation("com.android.tools.build:gradle:8.8.1")
    implementation("org.jetbrains.kotlin:kotlin-gradle-plugin:2.1.10")
    implementation("org.jetbrains.kotlin:compose-compiler-gradle-plugin:2.1.10")
}
