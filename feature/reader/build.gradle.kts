plugins {
    id("lreader.android.compose")
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:text"))
    implementation(project(":core:ui"))
    implementation(project(":core:usecase"))
    implementation(project(":core:session"))
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
}