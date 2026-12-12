plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "com.github.maplesukid.lreader.feature.reader"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    val composeBom = platform(libs.compose.bom)
    implementation(composeBom)
    implementation(libs.bundles.compose)
    implementation(libs.bundles.compose.material3)
    implementation(project(":core:model"))
    implementation(project(":core:text"))
    implementation(project(":core:ui"))
    implementation(project(":core:usecase"))
    implementation(project(":core:session"))
    implementation(libs.bundles.lifecycle)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
}