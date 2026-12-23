plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
}

// Use the vendored MPEG-TS modules (KLV data track) everywhere RootEncoder asks for srt / udp,
// and the vendored RTSP client (multi-frame AAC fix) for relays.
subprojects {
    configurations.configureEach {
        resolutionStrategy.dependencySubstitution {
            substitute(module("com.github.pedroSG94.RootEncoder:srt")).using(project(":third_party:rootencoder-srt"))
            substitute(module("com.github.pedroSG94.RootEncoder:udp")).using(project(":third_party:rootencoder-udp"))
            substitute(module("com.github.alexeyvasilyev:rtsp-client-android")).using(project(":third_party:rtsp-client"))
        }
    }
}
