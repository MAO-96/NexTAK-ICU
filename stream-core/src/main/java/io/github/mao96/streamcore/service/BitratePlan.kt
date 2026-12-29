package io.github.mao96.streamcore.service

import io.github.mao96.streamcore.config.QualityPreset

/** Picks encoder bitrates. Pure Kotlin, unit-tested. */
object BitratePlan {

    /**
     * Video bitrate ceiling in bit/s for [q]. A user-set [customKbps] replaces the preset's value;
     * newer codecs need less for the same picture. When [throttled] (hot or low battery) the
     * ceiling drops by the same ratio as one quality step down.
     */
    fun video(q: QualityPreset, format: VideoFormat, customKbps: Int?, throttled: Boolean, fps: Int = 30): Int {
        // Half the frames need about 60 % of the bits for the same picture (each frame differs more).
        val auto = (q.videoBitrate.toLong() * format.bitrateNumerator / format.bitrateDenominator).let { if (fps <= 15) it * 3 / 5 else it }
        val base = customKbps?.let { it * 1000 } ?: auto.toInt()
        if (!throttled) return base
        val lower = q.lower()
        return if (lower == q) base * 3 / 4 else (base.toLong() * lower.videoBitrate / q.videoBitrate).toInt()
    }

    /** Audio bitrate in bit/s: G.711 is fixed at 64 kbps; others use [customKbps] or the codec default. */
    fun audio(format: AudioFormat, customKbps: Int?): Int = when (format) {
        AudioFormat.G711 -> 64_000
        AudioFormat.AAC -> customKbps?.let { it * 1000 } ?: 96_000
        AudioFormat.OPUS -> customKbps?.let { it * 1000 } ?: 64_000
    }

    /** Accepted range for a typed video bitrate, kbps. */
    val VIDEO_KBPS = 200..50_000
    val AUDIO_KBPS = 16..320
}
