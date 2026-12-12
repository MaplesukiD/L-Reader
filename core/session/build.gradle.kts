plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api(project(":core:model"))
    api(project(":core:usecase"))
    api(project(":core:audio-api"))
    implementation(project(":core:diagnostics"))
    api(libs.kotlinx.coroutines.core)
    testImplementation(libs.junit)
}