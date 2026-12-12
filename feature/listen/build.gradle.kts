plugins {
    id("lreader.android.compose")
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:ui"))
    implementation(project(":core:usecase"))
    implementation(project(":core:session"))
    implementation(project(":core:tts-api"))
    implementation(project(":core:audio-api"))
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
}