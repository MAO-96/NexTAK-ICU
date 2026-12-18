package io.github.mao96.streamcore.config

enum class QualityPreset(val width: Int, val height: Int, val videoBitrate: Int, val fps: Int) {
    LOW(854, 480, 800_000, 30),
    STANDARD(1280, 720, 2_000_000, 30),
    HIGH(1920, 1080, 4_000_000, 30),
    /** 4K; only offered when the encoder supports it, falls back to [HIGH] otherwise. */
    UHD(3840, 2160, 12_000_000, 30);

    /** Keyframe interval in seconds; short so viewers start quickly. */
    val keyframeIntervalSec: Int get() = 1

    fun lower(): QualityPreset = entries.getOrElse(ordinal - 1) { this }
}
