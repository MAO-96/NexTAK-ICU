package io.github.mao96.streamcore

import io.github.mao96.streamcore.service.SrtLinkMonitor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SrtLinkMonitorTest {
    @Test fun steadyDelayIsNotCongestion() {
        // a 4G link with ~100 ms round trip and some jitter (from the local e2e run)
        val m = SrtLinkMonitor()
        var p = 0f
        for (rtt in listOf(106_374, 103_000, 104_902, 107_331, 104_403, 101_644, 105_694, 107_858)) p = m.sample(rtt)
        assertTrue("got $p", p < 10f)
    }

    @Test fun fillingBottleneckIsCongestion() {
        // same link squeezed to 900 kbps: the round trip climbs to ~335 ms
        val m = SrtLinkMonitor()
        var p = 0f
        for (rtt in listOf(106_203, 106_971, 108_390, 316_279, 337_062, 334_225)) p = m.sample(rtt)
        assertTrue("got $p", p >= 20f)
    }

    @Test fun recoversWhenTheQueueDrains() {
        val m = SrtLinkMonitor()
        for (rtt in listOf(106_000, 330_000, 335_000, 334_000)) m.sample(rtt)
        var p = 100f
        repeat(6) { p = m.sample(106_000) }
        assertTrue("got $p", p < 5f)
    }

    @Test fun noRttYetChangesNothing() {
        assertEquals(0f, SrtLinkMonitor().sample(0), 0f)
    }
}
