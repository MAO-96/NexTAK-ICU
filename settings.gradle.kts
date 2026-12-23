pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }
}
rootProject.name = "push-streamer"
include(":stream-core", ":app")
// RootEncoder's MPEG-TS modules, vendored to add a KLV data track (see third_party/README.md).
include(":third_party:rootencoder-srt", ":third_party:rootencoder-udp", ":third_party:rtsp-client")
