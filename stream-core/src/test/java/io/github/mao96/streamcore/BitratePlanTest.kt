package io.github.mao96.streamcore

import io.github.mao96.streamcore.config.QualityPreset
import io.github.mao96.streamcore.service.AudioFormat
import io.github.mao96.streamcore.service.BitratePlan
import io.github.mao96.streamcore.service.VideoFormat
import org.junit.Assert.assertEquals
import org.junit.Test

class BitratePlanTest {
    @Test fun presetsPerCodec() {
        assertEquals(2_000_000, BitratePlan.video(QualityPreset.STANDARD, VideoFormat.H264, null, false))
        assertEquals(1_333_333, BitratePlan.video(QualityPreset.STANDARD, VideoFormat.H265, null, false))
        assertEquals(1_000_000, BitratePlan.video(QualityPreset.STANDARD, VideoFormat.AV1, null, false))
    }

    @Test fun customReplacesPresetAndIsThrottledProportionally() {
        assertEquals(3_000_000, BitratePlan.video(QualityPreset.STANDARD, VideoFormat.H265, 3000, false))
        // 720p → 480p is 2000 → 800 kbps, so a 3000 kbps ceiling becomes 1200 when hot.
        assertEquals(1_200_000, BitratePlan.video(QualityPreset.STANDARD, VideoFormat.H264, 3000, true))
        // Lowest preset has nothing below it: three quarters.
        assertEquals(600_000, BitratePlan.video(QualityPreset.LOW, VideoFormat.H264, null, true))
    }

    @Test fun audio() {
        assertEquals(96_000, BitratePlan.audio(AudioFormat.AAC, null))
        assertEquals(128_000, BitratePlan.audio(AudioFormat.AAC, 128))
        assertEquals(64_000, BitratePlan.audio(AudioFormat.G711, 128))
        assertEquals(32_000, BitratePlan.audio(AudioFormat.OPUS, 32))
    }

    @Test fun fifteenFpsNeedsFewerBits() {
        assertEquals(1_200_000, BitratePlan.video(QualityPreset.STANDARD, VideoFormat.H264, null, false, fps = 15))
        assertEquals(2_000_000, BitratePlan.video(QualityPreset.STANDARD, VideoFormat.H264, null, false, fps = 24))
        // A typed bitrate is what the user asked for, at any frame rate.
        assertEquals(3_000_000, BitratePlan.video(QualityPreset.STANDARD, VideoFormat.H264, 3000, false, fps = 15))
    }
}
