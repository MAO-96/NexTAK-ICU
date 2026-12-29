package io.github.mao96.streamcore.service

import io.github.mao96.streamcore.config.Protocol
import io.github.mao96.streamcore.config.QualityPreset

data class StreamSettings(
    val streamName: String,
    val quality: QualityPreset = QualityPreset.STANDARD,
    val audioEnabled: Boolean = true,
    val lockedProtocol: Protocol? = null,
    val srtLatencyMs: Int = 1000,
    val frontCamera: Boolean = false,
    /** Wanted frame rate; lowered to what the camera supports at the chosen size. */
    val fps: Int = 30,
    /** When set, send to the local network instead of the server (no server needed). */
    val localOutput: LocalOutput? = null,
    /** "WAN first, LAN backup": send here while the server cannot be reached (unencrypted, opt-in). */
    val lanFallback: LocalOutput? = null,
    /** Phone upright when the session is made: the stream is then portrait (e.g. 720×1280). */
    val portrait: Boolean = false,
    /** Callsign for CoT reports to ATAK on the LAN; null turns them off. */
    val cotCallsign: String? = null,
    /** Callsign for CoT reports to the imported TAK Server (optional feature); null turns them off. */
    val takCallsign: String? = null,
    /**
     * Attach a viewing address to this phone's CoT so ATAK can open its video from the map.
     * [atakVideoUrl] when set, else [io.github.mao96.streamcore.config.UrlBuilder.viewer].
     */
    val atakVideo: Boolean = false,
    val atakVideoUrl: String? = null,
    /** Platform name for MISB 0601 KLV in the video (SRT and LAN output); null turns KLV off. */
    val klvCallsign: String? = null,
    /** Record locally while a live stream is cut off, and file it when the link is back. */
    val gapRecording: Boolean = false,
    val videoFormat: VideoFormat = VideoFormat.H264,
    val audioFormat: AudioFormat = AudioFormat.AAC,
    /** Video bitrate ceiling typed by the user, kbps; null = from [quality]. */
    val videoBitrateKbps: Int? = null,
    /** Audio bitrate typed by the user, kbps; null = codec default. */
    val audioBitrateKbps: Int? = null,
    /** Send RTSP media over UDP instead of TCP (plain RTSP only; see RtspTransport). */
    val rtspUdp: Boolean = false,
)

enum class VideoFormat(val label: String, val bitrateNumerator: Int, val bitrateDenominator: Int) {
    /** Plays everywhere (ATAK, browsers, VLC). */
    H264("H.264", 1, 1),
    /** Same picture at about 2/3 of the bitrate; needs a hardware encoder and newer viewers. */
    H265("H.265", 2, 3),
    /** About half of H.264; only phones with an AV1 hardware encoder, RTSP/RTMP only, few viewers. */
    AV1("AV1", 1, 2),
}

enum class AudioFormat(val label: String) {
    /** Best compatibility (ATAK, VLC, HLS). */
    AAC("AAC"),
    /** Needed for sound in browsers over WebRTC; Android 10+. */
    OPUS("Opus"),
    /** Telephone-quality, for radio gateways and old systems. */
    G711("G.711"),
}

/** MPEG-TS over UDP to a multicast group (or one viewer's address) on the local network. */
data class LocalOutput(val host: String, val port: Int) {
    val url: String get() = "udp://$host:$port"

    companion object {
        const val DEFAULT_GROUP = "239.255.0.10"
        const val DEFAULT_PORT = 5600

        /** Parses "group:port" or "group"; null when it is not an IPv4 address. */
        fun parse(text: String): LocalOutput? {
            val t = text.trim().removePrefix("udp://").removePrefix("@")
            val host = t.substringBefore(':')
            val port = if (':' in t) t.substringAfter(':').toIntOrNull() ?: return null else DEFAULT_PORT
            if (port !in 1..65535) return null
            val parts = host.split('.')
            if (parts.size != 4 || parts.any { p -> p.toIntOrNull()?.let { it in 0..255 } != true }) return null
            return LocalOutput(host, port)
        }
    }
}
