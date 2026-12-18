package io.github.mao96.pushstreamer

import android.content.Context
import io.github.mao96.streamcore.config.Protocol
import io.github.mao96.streamcore.config.QualityPreset
import io.github.mao96.streamcore.service.AudioFormat
import io.github.mao96.streamcore.service.LocalOutput
import io.github.mao96.streamcore.service.VideoFormat
import io.github.mao96.streamcore.service.OverlaySettings
import io.github.mao96.streamcore.service.StreamSettings

/** Non-secret user settings. */
class AppPrefs(context: Context) {
    private val p = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)

    var streamName: String
        get() = p.getString("name", "cam") ?: "cam"
        set(v) = p.edit().putString("name", v).apply()
    var quality: QualityPreset
        get() = runCatching { QualityPreset.valueOf(p.getString("quality", null)!!) }.getOrDefault(QualityPreset.STANDARD)
        set(v) = p.edit().putString("quality", v.name).apply()
    var audio: Boolean
        get() = p.getBoolean("audio", true)
        set(v) = p.edit().putBoolean("audio", v).apply()
    var lockedProtocol: Protocol?
        get() = p.getString("protocol", null)?.let { runCatching { Protocol.valueOf(it) }.getOrNull() }
        set(v) = p.edit().putString("protocol", v?.name).apply()
    var srtLatencyMs: Int
        get() = p.getInt("srt_latency", 1000)
        set(v) = p.edit().putInt("srt_latency", v).apply()
    var frontCamera: Boolean
        get() = p.getBoolean("front", false)
        set(v) = p.edit().putBoolean("front", v).apply()

    var fps: Int
        get() = p.getInt("fps", 30)
        set(v) = p.edit().putInt("fps", v).apply()
    var nightMode: Boolean
        get() = p.getBoolean("night", false)
        set(v) = p.edit().putBoolean("night", v).apply()

    var cot: Boolean
        get() = p.getBoolean("cot", false)
        set(v) = p.edit().putBoolean("cot", v).apply()
    var localMode: Boolean
        get() = p.getBoolean("local_mode", false)
        set(v) = p.edit().putBoolean("local_mode", v).apply()
    var localAddr: String
        get() = p.getString("local_addr", null) ?: "${LocalOutput.DEFAULT_GROUP}:${LocalOutput.DEFAULT_PORT}"
        set(v) = p.edit().putString("local_addr", v).apply()

    /** Callsign for overlay and CoT: the one typed in, else the stream name. */
    val callsign: String get() = overlay.callsign.ifBlank { streamName }

    var videoFormat: VideoFormat
        get() = runCatching { VideoFormat.valueOf(p.getString("vcodec", null)!!) }.getOrDefault(VideoFormat.H264)
        set(v) = p.edit().putString("vcodec", v.name).apply()
    var audioFormat: AudioFormat
        get() = runCatching { AudioFormat.valueOf(p.getString("acodec", null)!!) }.getOrDefault(AudioFormat.AAC)
        set(v) = p.edit().putString("acodec", v.name).apply()

    var helpShown: Boolean
        get() = p.getBoolean("help_shown", false)
        set(v) = p.edit().putBoolean("help_shown", v).apply()

    var autoCheckUpdates: Boolean
        get() = p.getBoolean("auto_update_check", true)
        set(v) = p.edit().putBoolean("auto_update_check", v).apply()

    var overlay: OverlaySettings
        get() = OverlaySettings(
            enabled = p.getBoolean("ov_on", false), callsign = p.getString("ov_call", "") ?: "",
            mgrs = p.getBoolean("ov_mgrs", true), utc = p.getBoolean("ov_utc", false),
        )
        set(v) = p.edit().putBoolean("ov_on", v.enabled).putString("ov_call", v.callsign)
            .putBoolean("ov_mgrs", v.mgrs).putBoolean("ov_utc", v.utc).apply()

    fun toSettings() = StreamSettings(
        streamName = streamName, quality = quality, audioEnabled = audio,
        lockedProtocol = lockedProtocol, srtLatencyMs = srtLatencyMs, frontCamera = frontCamera, fps = fps,
        localOutput = if (localMode) LocalOutput.parse(localAddr) else null,
        cotCallsign = if (cot) callsign else null,
        videoFormat = videoFormat, audioFormat = audioFormat,
    )
}
