package io.github.mao96.streamcore.service

import io.github.mao96.streamcore.config.ServerProfile
import io.github.mao96.streamcore.select.Candidate
import io.github.mao96.streamcore.select.NetworkState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "WAN first, LAN backup": when the stream moves to the LAN, when it comes back, and when it must not (virtual time). */
@OptIn(ExperimentalCoroutinesApi::class)
class LanFallbackTest {
    private val wifi = NetworkState(onLocalNetwork = true, vpnActive = false)
    private val mobile = NetworkState(onLocalNetwork = false, vpnActive = false)
    private val lan = "udp://239.255.0.10:5600?pkt_size=1316"

    private class Fake(scope: CoroutineScope, val ts: TestScope, val backup: String?) :
        RoutedSession(scope, ServerProfile.custom("rtmp://203.0.113.9/live/{name}"), "cam1", null, null) {
        val opened = mutableListOf<String>()
        var open = false
        var serverUp = false
        override fun openRoute(url: String, candidate: Candidate?) { opened += url; open = true }
        override fun closeRoute() { open = false }
        override val isRouteOpen get() = open
        override val fallbackLocalUrl get() = backup
        override suspend fun probe(url: String): Boolean? = serverUp
        override fun nowMs() = ts.testScheduler.currentTime
        fun last() = opened.last()
    }

    /** Fails every server attempt as it is made, for [ms] of virtual time. */
    private fun TestScope.failServer(f: Fake, ms: Long) {
        val end = testScheduler.currentTime + ms
        while (testScheduler.currentTime < end) {
            if (f.open && f.last().startsWith("rtmp")) f.onConnectionFailed("timeout")
            runCurrent(); advanceTimeBy(500); runCurrent()
        }
    }

    @Test fun movesToLanAfterTheServerKeepsFailingAndBackWhenItAnswers() = runTest {
        val f = Fake(backgroundScope, this, lan)
        f.start(wifi); runCurrent()
        assertTrue(f.last().startsWith("rtmp"))
        failServer(f, RoutedSession.FALLBACK_AFTER_MS + 8_000)
        assertEquals(lan, f.last())
        f.onConnectionSuccess(); runCurrent()
        assertTrue(f.status.value.lanFallback)
        assertEquals(StreamStatus.State.STREAMING, f.status.value.state)

        // Server still down: stays on the LAN.
        advanceTimeBy(RoutedSession.MIN_DWELL_MS + 60_000); runCurrent()
        assertEquals(lan, f.last())

        // Server answers twice in a row: back to it.
        f.serverUp = true
        advanceTimeBy(3 * RoutedSession.PROBE_EVERY_MS); runCurrent()
        assertTrue(f.last().startsWith("rtmp"))
        assertFalse(f.status.value.lanFallback)
    }

    @Test fun shortDropsDoNotSwitch() = runTest {
        val f = Fake(backgroundScope, this, lan)
        f.start(wifi); runCurrent()
        f.onConnectionSuccess(); runCurrent()
        f.onDisconnect(); runCurrent()
        failServer(f, 4_000)
        // Reconnected before the threshold.
        if (f.open) f.onConnectionSuccess(); runCurrent()
        advanceTimeBy(5_000); runCurrent()
        assertTrue(f.opened.none { it == lan })
    }

    @Test fun mobileDataOnlyNeverSwitches() = runTest {
        val f = Fake(backgroundScope, this, lan)
        f.start(mobile); runCurrent()
        failServer(f, 60_000)
        assertTrue(f.opened.none { it == lan })
    }

    @Test fun withoutBackupNothingChanges() = runTest {
        val f = Fake(backgroundScope, this, null)
        f.start(wifi); runCurrent()
        failServer(f, 60_000)
        assertTrue(f.opened.all { it.startsWith("rtmp") })
    }

    @Test fun leavingTheWifiReturnsToTheServer() = runTest {
        val f = Fake(backgroundScope, this, lan)
        f.start(wifi); runCurrent()
        failServer(f, RoutedSession.FALLBACK_AFTER_MS + 8_000)
        assertEquals(lan, f.last())
        f.onNetworkChanged(mobile); runCurrent(); advanceTimeBy(5_000); runCurrent()
        assertTrue(f.last().startsWith("rtmp"))
        assertFalse(f.status.value.lanFallback)
    }

    @Test fun stopClearsTheBackup() = runTest {
        val f = Fake(backgroundScope, this, lan)
        f.start(wifi); runCurrent()
        failServer(f, RoutedSession.FALLBACK_AFTER_MS + 8_000)
        f.stop(); runCurrent()
        val n = f.opened.size
        advanceTimeBy(600_000); runCurrent()
        assertEquals(n, f.opened.size)
        f.start(wifi); runCurrent()
        assertTrue("a new start goes to the server first", f.last().startsWith("rtmp"))
    }
}
