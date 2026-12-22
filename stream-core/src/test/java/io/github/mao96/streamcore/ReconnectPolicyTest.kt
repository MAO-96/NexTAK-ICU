package io.github.mao96.streamcore

import io.github.mao96.streamcore.select.ReconnectPolicy
import io.github.mao96.streamcore.select.ReconnectPolicy.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconnectPolicyTest {
    @Test fun walksCandidatesThenBacksOff() {
        val r = ReconnectPolicy()
        assertEquals(Action.TryCandidate(0, 0), r.first(2))
        assertEquals(Action.TryCandidate(1, 0), r.onFailure(2, false))
        val delays = (1..8).map { (r.onFailure(2, false) as Action.TryCandidate).also { r.onFailure(2, false) } }
            .map { it.delayMs }
        // every other call is the wrap-around with a delay
        assertEquals(listOf(1000L, 2000L, 4000L, 8000L, 16000L, 30000L, 30000L, 30000L), delays)
    }

    @Test fun authStopsOnlyAfterRepeatedRejections() {
        val r = ReconnectPolicy()
        r.first(1)
        assertTrue(r.onFailure(1, authFailed = true) is Action.TryCandidate)
        assertTrue(r.onFailure(1, authFailed = true) is Action.TryCandidate)
        assertEquals(Action.StopAuthFailed, r.onFailure(1, authFailed = true))
    }

    @Test fun otherFailureClearsAuthStrikes() {
        val r = ReconnectPolicy()
        r.first(1)
        r.onFailure(1, authFailed = true); r.onFailure(1, authFailed = true)
        r.onFailure(1, authFailed = false)
        assertTrue(r.onFailure(1, authFailed = true) is Action.TryCandidate)
    }

    @Test fun networkChangeResets() {
        val r = ReconnectPolicy()
        r.first(1); r.onFailure(1, false); r.onFailure(1, false)
        assertEquals(Action.TryCandidate(0, 0), r.onNetworkChanged(1))
        assertEquals(Action.TryCandidate(0, 1000), r.onFailure(1, false))
    }

    @Test fun noCandidates() = assertEquals(Action.WaitForNetwork, ReconnectPolicy().first(0))

    @Test fun authHints() {
        assertTrue(ReconnectPolicy.looksLikeAuthFailure("Error configure stream, 401 Unauthorized"))
        assertTrue(!ReconnectPolicy.looksLikeAuthFailure("Connection reset"))
        assertTrue(!ReconnectPolicy.looksLikeAuthFailure("connect failed: EACCES (Permission denied)"))
    }
}
