package io.github.mao96.streamcore

import io.github.mao96.streamcore.service.OverlaySettings
import io.github.mao96.streamcore.service.OverlayText
import org.junit.Assert.assertEquals
import org.junit.Test

class OverlayTextTest {
    private val t = 1_766_000_000_000L // 2025-12-17T19:33:20Z

    @Test fun full() = assertEquals(
        "ALPHA-1  ·  2025-12-17 19:33:20Z  ·  18S UJ 23486 06483  ·  045°",
        OverlayText.build(OverlaySettings(enabled = true, callsign = "ALPHA-1", utc = true), t, 38.8895, -77.0352, 45.2f),
    )

    @Test fun noGps() = assertEquals(
        "NO GPS",
        OverlayText.build(OverlaySettings(enabled = true, showTime = false, showHeading = true), t, null, null, null),
    )

    @Test fun latLon() = assertEquals(
        "25.03300, 121.56540  ·  359°",
        OverlayText.build(OverlaySettings(enabled = true, showTime = false, mgrs = false), t, 25.033, 121.5654, 359.4f),
    )
}
