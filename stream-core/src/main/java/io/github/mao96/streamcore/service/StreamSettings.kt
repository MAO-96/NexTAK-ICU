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
)
