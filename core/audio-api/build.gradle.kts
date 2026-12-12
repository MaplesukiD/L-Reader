plugins {
    id("lreader.kotlin.library")
}

dependencies {
    api(project(":core:model"))
    api(project(":core:common"))
    api(libs.kotlinx.coroutines.core)
    testImplementation(libs.junit)
}