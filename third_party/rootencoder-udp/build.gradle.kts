// Vendored from RootEncoder 2.8.2 (https://github.com/pedroSG94/RootEncoder, Apache-2.0),
// modified to carry a KLV (MISB ST 0601) data track in MPEG-TS. See ../README.md.
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.pedro.udp"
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
    api("com.github.pedroSG94.RootEncoder:common:${libs.versions.rootencoder.get()}")
    api(project(":third_party:rootencoder-srt"))
    api(libs.kotlinx.coroutines.android)
}
