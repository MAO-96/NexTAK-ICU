package io.github.mao96.streamcore.config

/** Push protocols supported by the media server. */
enum class Protocol(val scheme: String, val encrypted: Boolean) {
    SRT("srt", true),
    RTSPS("rtsps", true),
    RTMPS("rtmps", true),
    RTSP("rtsp", false),
    RTMP("rtmp", false);

    companion object {
        fun fromScheme(scheme: String): Protocol? = entries.firstOrNull { it.scheme.equals(scheme, ignoreCase = true) }
    }
}
