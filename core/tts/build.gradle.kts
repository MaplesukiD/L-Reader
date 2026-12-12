plugins {
    id("lreader.android.library")
}

dependencies {
    api(project(":core:tts-api"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(files("libs/sherpa-onnx.aar"))
    testImplementation(libs.junit)
}