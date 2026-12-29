package io.github.mao96.pushstreamer

import android.content.Context
import androidx.core.content.edit
import io.github.mao96.streamcore.config.Protocol
import io.github.mao96.streamcore.config.QualityPreset
import io.github.mao96.streamcore.service.AudioFormat
import io.github.mao96.streamcore.service.LocalOutput
import io.github.mao96.streamcore.service.VideoFormat
import io.github.mao96.streamcore.service.VideoFilter
import io.github.mao96.streamcore.service.OverlaySettings
import io.github.mao96.streamcore.service.StreamSettings

/** Non-secret user settings. */
class AppPrefs(context: Context) {
    private val p = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)

    var streamName: String
        get() = p.getString("name", "cam") ?: "cam"
        set(v) = p.edit { putString("name", v) }
    var quality: QualityPreset
        get() = runCatching { QualityPreset.valueOf(p.getString("quality", null)!!) }.getOrDefault(QualityPreset.STANDARD)
        set(v) = p.edit { putString("quality", v.name) }
    var audio: Boolean
        get() = p.getBoolean("audio", true)
        set(v) = p.edit { putBoolean("audio", v) }
    var lockedProtocol: Protocol?
        get() = p.getString("protocol", null)?.let { runCatching { Protocol.valueOf(it) }.getOrNull() }
        set(v) = p.edit { putString("protocol", v?.name) }
    var srtLatencyMs: Int
        get() = p.getInt("srt_latency", 1000)
        set(v) = p.edit { putInt("srt_latency", v) }
    /** RTSP media over UDP (LAN, lower latency) instead of the default TCP. */
    var rtspUdp: Boolean
        get() = p.getBoolean("rtsp_udp", false)
        set(v) = p.edit { putBoolean("rtsp_udp", v) }
    var frontCamera: Boolean
        get() = p.getBoolean("front", false)
        set(v) = p.edit { putBoolean("front", v) }

    var fps: Int
        get() = p.getInt("fps", 30)
        set(v) = p.edit { putInt("fps", v) }
    var nightMode: Boolean
        get() = p.getBoolean("night", false)
        set(v) = p.edit { putBoolean("night", v) }

    var cot: Boolean
        get() = p.getBoolean("cot", false)
        set(v) = p.edit { putBoolean("cot", v) }
    /** Record locally while a live stream is cut off (off by default, Mao 2026-12-23). */
    var gapRecording: Boolean
        get() = p.getBoolean("gap_recording", false)
        set(v) = p.edit { putBoolean("gap_recording", v) }
    /** Embed MISB 0601 KLV (position, camera direction) in SRT / LAN video. */
    var klv: Boolean
        get() = p.getBoolean("klv", false)
        set(v) = p.edit { putBoolean("klv", v) }
    /** Optional: also send CoT to the TAK Server whose client certificate was imported. */
    var atakVideo: Boolean
        get() = p.getBoolean("atak_video", false)
        set(v) = p.edit { putBoolean("atak_video", v) }

    /** Typed viewing address for ATAK; blank = worked out from the server. */
    var atakVideoUrl: String
        get() = p.getString("atak_video_url", "") ?: ""
        set(v) = p.edit { putString("atak_video_url", v) }

    var takCot: Boolean
        get() = p.getBoolean("tak_cot", false)
        set(v) = p.edit { putBoolean("tak_cot", v) }
    /** How video leaves the phone: over the internet, on the LAN only, or internet with the LAN as backup. */
    enum class TxMode { WAN, LAN, WAN_LAN }

    /**
     * Older versions kept only "local_mode" (true = LAN). It is still written alongside, so going back
     * to an older version keeps the choice (the backup mode reads there as plain WAN).
     */
    var txMode: TxMode
        get() = p.getString("tx_mode", null)?.let { runCatching { TxMode.valueOf(it) }.getOrNull() }
            ?: if (p.getBoolean("local_mode", false)) TxMode.LAN else TxMode.WAN
        set(v) = p.edit { putString("tx_mode", v.name).putBoolean("local_mode", v == TxMode.LAN) }

    /** LAN only (no receiver needed). */
    var localMode: Boolean
        get() = txMode == TxMode.LAN
        set(v) { txMode = if (v) TxMode.LAN else if (txMode == TxMode.LAN) TxMode.WAN else txMode }
    var localAddr: String
        get() = p.getString("local_addr", null) ?: "${LocalOutput.DEFAULT_GROUP}:${LocalOutput.DEFAULT_PORT}"
        set(v) = p.edit { putString("local_addr", v) }

    /** Callsign for overlay and CoT: the one typed in, else the stream name. */
    val callsign: String get() = overlay.callsign.ifBlank { streamName }

    var videoFormat: VideoFormat
        get() = runCatching { VideoFormat.valueOf(p.getString("vcodec", null)!!) }.getOrDefault(VideoFormat.H264)
        set(v) = p.edit { putString("vcodec", v.name) }
    var audioFormat: AudioFormat
        get() = runCatching { AudioFormat.valueOf(p.getString("acodec", null)!!) }.getOrDefault(AudioFormat.AAC)
        set(v) = p.edit { putString("acodec", v.name) }

    /** Typed bitrates in kbps; null means automatic (from quality / codec). */
    var videoBitrateKbps: Int?
        get() = p.getInt("vbitrate", 0).takeIf { it > 0 }
        set(v) = p.edit { putInt("vbitrate", v ?: 0) }
    var audioBitrateKbps: Int?
        get() = p.getInt("abitrate", 0).takeIf { it > 0 }
        set(v) = p.edit { putInt("abitrate", v ?: 0) }

    var videoFilter: VideoFilter
        get() = runCatching { VideoFilter.valueOf(p.getString("vfilter", null)!!) }.getOrDefault(VideoFilter.NONE)
        set(v) = p.edit { putString("vfilter", v.name) }

    var helpShown: Boolean
        get() = p.getBoolean("help_shown", false)
        set(v) = p.edit { putBoolean("help_shown", v) }

    var autoCheckUpdates: Boolean
        get() = p.getBoolean("auto_update_check", true)
        set(v) = p.edit { putBoolean("auto_update_check", v) }

    var overlay: OverlaySettings
        get() = OverlaySettings(
            enabled = p.getBoolean("ov_on", false), callsign = p.getString("ov_call", "") ?: "",
            mgrs = p.getBoolean("ov_mgrs", true), utc = p.getBoolean("ov_utc", false),
            // Before each item had its own switch the callsign showed only when one was typed:
            // keep that as the starting point so an update shows the same items.
            showCallsign = p.getBoolean("ov_show_call", !p.getString("ov_call", "").isNullOrBlank()),
            showTime = p.getBoolean("ov_show_time", true),
            showPosition = p.getBoolean("ov_show_pos", true),
            showHeading = p.getBoolean("ov_show_head", true),
        )
        set(v) = p.edit().putBoolean("ov_on", v.enabled).putString("ov_call", v.callsign)
            .putBoolean("ov_mgrs", v.mgrs).putBoolean("ov_utc", v.utc)
            .putBoolean("ov_show_call", v.showCallsign).putBoolean("ov_show_time", v.showTime)
            .putBoolean("ov_show_pos", v.showPosition).putBoolean("ov_show_head", v.showHeading).apply()

    /** How the main screen may turn: with the phone, or held upright / sideways. */
    enum class ScreenLock { AUTO, PORTRAIT, LANDSCAPE }

    var screenLock: ScreenLock
        get() = runCatching { ScreenLock.valueOf(p.getString("screen_lock", null)!!) }.getOrDefault(ScreenLock.AUTO)
        set(v) = p.edit { putString("screen_lock", v.name) }

    /** [portrait]: how the screen is held now; the stream takes that shape. */
    fun toSettings(portrait: Boolean = false) = StreamSettings(
        portrait = portrait,
        streamName = streamName, quality = quality, audioEnabled = audio,
        lockedProtocol = lockedProtocol, srtLatencyMs = srtLatencyMs, rtspUdp = rtspUdp, frontCamera = frontCamera, fps = fps,
        localOutput = if (txMode == TxMode.LAN) LocalOutput.parse(localAddr) else null,
        lanFallback = if (txMode == TxMode.WAN_LAN) LocalOutput.parse(localAddr) else null,
        cotCallsign = if (cot) callsign else null,
        takCallsign = if (takCot) callsign else null,
        klvCallsign = if (klv) callsign else null,
        atakVideo = atakVideo, atakVideoUrl = atakVideoUrl.trim().ifEmpty { null },
        gapRecording = gapRecording,
        videoFormat = videoFormat, audioFormat = audioFormat,
        videoBitrateKbps = videoBitrateKbps, audioBitrateKbps = audioBitrateKbps,
    )
}
