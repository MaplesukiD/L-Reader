plugins {
    id("lreader.android.library")
}

dependencies {
    implementation(project(":core:update-api"))
    implementation(project(":core:diagnostics"))
    implementation(libs.coreKtx)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
}