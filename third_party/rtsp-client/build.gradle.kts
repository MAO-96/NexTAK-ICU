// Vendored from rtsp-client-android 5.4.0 (https://github.com/alexeyvasilyev/rtsp-client-android, Apache-2.0):
// only the RTSP client and RTP parsers, with multi-frame AAC packets fixed. See ../README.md.
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.alexvas.rtsp"
    compileSdk = 36
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint { abortOnError = false; checkReleaseBuilds = false }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation("androidx.annotation:annotation:1.9.1")
    implementation("androidx.media3:media3-container:1.8.0")
    implementation("androidx.media3:media3-common:1.8.0")
}
