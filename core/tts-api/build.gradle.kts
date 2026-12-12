plugins {
    id("lreader.kotlin.library")
}

dependencies {
    api(project(":core:model"))
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlin.result)
    testImplementation(libs.junit)
}