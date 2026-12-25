plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "io.github.mao96.streamcore"
    compileSdk = 36
    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests.isReturnDefaultValues = true }
}

// Local end-to-end runs against MediaMTX through a bad-network simulator (never in CI):
//   see tools/e2e/README.md, then ./gradlew :stream-core:testDebugUnitTest -Pe2e --tests '*E2eTest*'
val e2e = providers.gradleProperty("e2e").isPresent
if (e2e) {
    android.sourceSets["test"].java.srcDir("src/e2eTest/java")
    tasks.withType<Test>().configureEach {
        outputs.upToDateWhen { false }
        testLogging { showStandardStreams = true }
        providers.gradleProperty("e2eScenario").orNull?.let { systemProperty("e2e.scenario", it) }
        providers.gradleProperty("e2eSeconds").orNull?.let { systemProperty("e2e.seconds", it) }
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    api(libs.rootencoder.library)
    implementation(libs.rootencoder.extra)
    implementation(libs.rtsp.client)
    implementation(libs.androidx.core.ktx)
    api(libs.kotlinx.coroutines.android)
    api(libs.androidx.lifecycle.service)
    testImplementation(libs.junit)
    testImplementation(libs.orgjson)
    testImplementation(libs.kotlinx.coroutines.test)
    if (e2e) testImplementation("org.robolectric:robolectric:4.18.1")
}
