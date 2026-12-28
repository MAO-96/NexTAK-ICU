package io.github.mao96.streamcore

import io.github.mao96.streamcore.cot.CotEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CotEventTest {
    private val now = 1_766_000_000_000L // 2025-12-17T19:33:20Z

    @Test fun buildsSaEventWithTimesAndPoint() {
        val xml = CotEvent.sa("uid-1", "ALPHA", CotEvent.Position(25.0330, 121.5654, hae = 12.0, accuracyM = 5.0), now, staleSeconds = 30)
        assertTrue(xml.contains("uid=\"uid-1\""))
        assertTrue(xml.contains("type=\"b-m-p-s-p-loc\""))
        assertTrue(xml.contains("time=\"2025-12-17T19:33:20.000Z\""))
        assertTrue(xml.contains("stale=\"2025-12-17T19:33:50.000Z\""))
        assertTrue(xml.contains("lat=\"25.0330000\" lon=\"121.5654000\" hae=\"12.0\" ce=\"5.0\""))
        assertTrue(xml.contains("<contact callsign=\"ALPHA\"/>"))
        assertFalse(xml.contains("<sensor"))
        assertFalse(xml.contains("<__video"))
    }

    @Test fun unknownHeightAndAccuracyUseCotUnknown() {
        val xml = CotEvent.sa("u", "c", CotEvent.Position(1.0, 2.0), now)
        assertTrue(xml.contains("hae=\"9999999.0\" ce=\"9999999.0\" le=\"9999999.0\""))
    }

    @Test fun includesSensorVideoBatteryAndTrack() {
        val xml = CotEvent.sa(
            "u", "c", CotEvent.Position(1.0, 2.0, courseDeg = 90.0, speedMps = 1.5), now,
            batteryPercent = 140, sensor = CotEvent.Sensor(-10.0, 65.0, 50.0), videoUrl = "udp://239.255.0.10:5600",
        )
        assertTrue(xml.contains("<sensor azimuth=\"350.0\" fov=\"65.0\" vfov=\"50.0\" range=\"100\""))
        assertTrue(xml.contains("<__video url=\"udp://239.255.0.10:5600\"/>"))
        assertTrue(xml.contains("<status battery=\"100\"/>"))
        assertTrue(xml.contains("<track course=\"90.0\" speed=\"1.50\"/>"))
    }

    @Test fun escapesCallsign() {
        val xml = CotEvent.sa("u", "A&B <\"x\">", CotEvent.Position(0.0, 0.0), now)
        assertTrue(xml.contains("callsign=\"A&amp;B &lt;&quot;x&quot;&gt;\""))
    }

    @Test fun fieldOfView() {
        // 36 mm wide sensor behind an 18 mm lens: 2·atan(1) = 90°.
        assertEquals(90.0, CotEvent.fovDeg(36.0, 18.0), 1e-9)
        // 2× zoom halves tan(half angle): 2·atan(0.5) ≈ 53.13°.
        assertEquals(53.130, CotEvent.fovDeg(36.0, 18.0, 2.0), 1e-3)
    }
}
