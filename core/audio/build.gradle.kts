plugins {
    id("lreader.android.library")
}

dependencies {
    api(project(":core:audio-api"))
    api(project(":core:data-api"))
    api(project(":core:model"))
    api(project(":core:tts-api"))
    api(project(":core:diagnostics"))
    implementation(project(":core:text"))
    implementation(libs.bundles.media3)
    implementation(libs.media3.session)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}