package io.github.mao96.streamcore.service

import io.github.mao96.streamcore.select.ReconnectPolicy
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** The second server under refusals, outages, drops and network changes (virtual time). */
@OptIn(ExperimentalCoroutinesApi::class)
class SecondaryRouteTest {
    private class Harness(scope: TestScope) {
        var connects = 0
        var disconnects = 0
        var status: SecondaryStatus? = null
        val route = SecondaryRoute(scope.backgroundScope, "rtmp://203.0.113.9/live/x", { connects++ }, { disconnects++ }, { status = it })
    }

    @Test fun wrongCredentialsStopAfterTheStrikes() = runTest {
        val h = Harness(this)
        h.route.start(); runCurrent()
        repeat(ReconnectPolicy.AUTH_STRIKES) {
            h.route.onAuthError(); runCurrent()
            advanceTimeBy(30_000); runCurrent()
        }
        assertEquals(SecondaryStatus.State.AUTH_FAILED, h.status?.state)
        val n = h.connects
        advanceTimeBy(120_000); runCurrent()
        assertEquals("no more tries after the key was refused", n, h.connects)
        h.route.onNetworkChanged(); runCurrent()
        assertEquals("a network change does not retry a refused key", n, h.connects)
    }

    @Test fun downServerIsRetriedWithBackOff() = runTest {
        val h = Harness(this)
        h.route.start(); runCurrent()
        assertEquals(1, h.connects)
        h.route.onConnectionFailed("Connection refused"); runCurrent()
        assertEquals(SecondaryStatus.State.RETRYING, h.status?.state)
        advanceTimeBy(1_900); runCurrent()
        assertEquals("waits at least 2 s", 1, h.connects)
        advanceTimeBy(200); runCurrent()
        assertEquals(2, h.connects)
        // A long outage keeps trying, never faster than the floor and never slower than the cap.
        repeat(20) { h.route.onConnectionFailed("Connection refused"); runCurrent(); advanceTimeBy(9_000); runCurrent() }
        assertEquals(22, h.connects)
        h.route.onConnectionSuccess(); runCurrent()
        assertEquals(SecondaryStatus.State.LIVE, h.status?.state)
    }

    @Test fun dropWhileLiveReconnects() = runTest {
        val h = Harness(this)
        h.route.start(); runCurrent()
        h.route.onConnectionSuccess(); runCurrent()
        h.route.onDisconnect(); runCurrent()
        assertEquals(SecondaryStatus.State.RETRYING, h.status?.state)
        advanceTimeBy(5_000); runCurrent()
        assertEquals(2, h.connects)
    }

    @Test fun networkChangeRetriesAtOnce() = runTest {
        val h = Harness(this)
        h.route.start(); runCurrent()
        h.route.onConnectionFailed("Network is unreachable"); runCurrent()
        h.route.onNetworkChanged(); runCurrent()
        assertEquals("no waiting out the back-off", 2, h.connects)
    }

    @Test fun stopEndsEverything() = runTest {
        val h = Harness(this)
        h.route.start(); runCurrent()
        h.route.onConnectionFailed("Connection refused"); runCurrent()
        h.route.stop(); runCurrent()
        advanceTimeBy(60_000); runCurrent()
        assertEquals(1, h.connects)
        assertEquals(null, h.status)
        // Late callbacks from the library after stop change nothing.
        h.route.onConnectionFailed("late"); h.route.onDisconnect(); runCurrent()
        advanceTimeBy(60_000); runCurrent()
        assertEquals(1, h.connects)
    }
}
