plugins {
    id("lreader.android.compose")
}

dependencies {
    implementation(project(":core:ui"))
    implementation(project(":core:update-api"))
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
}