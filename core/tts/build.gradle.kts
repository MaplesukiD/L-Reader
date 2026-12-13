plugins {
    id("lreader.android.library")
}

dependencies {
    api(project(":core:tts-api"))
    implementation(libs.kotlinx.coroutines.android)
    // library 模块不能把本地 AAR 打进自己产出的 AAR（AGP: bundleDebugAar 会报错）。
    // 这里仅在编译期需要 sherpa 的类；真正打包由 app 模块的 implementation 负责。
    compileOnly(files("libs/sherpa-onnx.aar"))
    testImplementation(libs.junit)
}