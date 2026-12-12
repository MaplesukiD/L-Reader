plugins {
    id("lreader.kotlin.library")
}

dependencies {
    api(project(":core:model"))
    api(project(":core:usecase"))
    api(project(":core:audio-api"))
    implementation(project(":core:diagnostics"))
    api(libs.kotlinx.coroutines.core)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}