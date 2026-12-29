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

    @Test fun phoneLabelOnceBeforeThePhoneData() {
        assertEquals("ALPHA-1  ·  本機 25.03300, 121.56540  ·  359°",
            OverlayText.build(OverlaySettings(enabled = true, callsign = "ALPHA-1", showTime = false, mgrs = false, phoneLabel = "本機"), t, 25.033, 121.5654, 359.4f))
        assertEquals("PHONE 045°",
            OverlayText.build(OverlaySettings(enabled = true, showTime = false, showPosition = false, phoneLabel = "PHONE"), t, 25.0, 121.0, 45f))
    }

    @Test fun eachItemOnItsOwn() {
        val all = OverlaySettings(enabled = true, callsign = "ALPHA-1", utc = true)
        assertEquals("2025-12-17 19:33:20Z", OverlayText.build(all.copy(showCallsign = false, showPosition = false, showHeading = false), t, 25.0, 121.0, 45f))
        assertEquals("ALPHA-1", OverlayText.build(all.copy(showTime = false, showPosition = false, showHeading = false), t, 25.0, 121.0, 45f))
        assertEquals("", OverlayText.build(all.copy(showCallsign = false, showTime = false, showPosition = false, showHeading = false), t, 25.0, 121.0, 45f))
    }
}
