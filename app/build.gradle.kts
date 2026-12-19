plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "io.github.mao96.pushstreamer"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.mao96.nextakicu"
        minSdk = 26
        targetSdk = 36
        val ver = providers.gradleProperty("appVersion").get()
        val (maj, min, pat) = ver.split(".").map { it.toInt() }
        versionCode = maj * 1_000_000 + min * 1_000 + pat
        versionName = ver
        // Where in-app update looks for new versions (GitHub "owner/repo").
        buildConfigField("String", "UPDATE_REPO", "\"${providers.gradleProperty("updateRepo").getOrElse("MAO-96/NexTAK-ICU")}\"")
    }
    signingConfigs {
        // Release key comes from CI secrets (see docs/RELEASE.md). Never commit it.
        val ks = System.getenv("RELEASE_KEYSTORE")
        if (ks != null) create("release") {
            storeFile = file(ks)
            storePassword = System.getenv("RELEASE_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("RELEASE_KEY_ALIAS")
            keyPassword = System.getenv("RELEASE_KEY_PASSWORD")
            storeType = "pkcs12"
        }
    }
    buildTypes {
        release {
            signingConfigs.findByName("release")?.let { signingConfig = it }
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    buildFeatures { viewBinding = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

// UI screenshots for design review, local only (kept out of CI to save Actions minutes):
//   ./gradlew :app:testDebugUnitTest -Psnapshots --tests '*SnapshotTest'   → app/build/snapshots/*.png
val snapshots = providers.gradleProperty("snapshots").isPresent
if (snapshots) android.sourceSets["test"].java.srcDir("src/snapshotTest/java")
android.testOptions.unitTests.isIncludeAndroidResources = snapshots

dependencies {
    implementation(project(":stream-core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.zxing.embedded)
    implementation(libs.androidx.exifinterface)
    testImplementation(libs.junit)
    testImplementation(libs.orgjson)
    if (snapshots) testImplementation("org.robolectric:robolectric:4.18.1")
}
