package io.github.mao96.streamcore.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationThrottleTest {
    @Test fun numbersOnlyAtMostEveryTenSeconds() {
        val t = NotificationThrottle()
        assertTrue(t.shouldPost("live", "live 2000", 0))
        assertFalse(t.shouldPost("live", "live 2000", 1_000))
        assertFalse(t.shouldPost("live", "live 1900", 2_000))
        assertFalse(t.shouldPost("live", "live 1800", 9_999))
        assertTrue(t.shouldPost("live", "live 1800", 10_000))
        assertFalse(t.shouldPost("live", "live 1800", 30_000)) // nothing new
    }

    @Test fun stateChangesGoOutAtOnce() {
        val t = NotificationThrottle()
        assertTrue(t.shouldPost("live", "live 2000", 0))
        assertTrue(t.shouldPost("reconnecting", "reconnecting", 500))
        assertTrue(t.shouldPost("live", "live 2000", 900))
    }

    @Test fun resetPostsTheNextOne() {
        val t = NotificationThrottle()
        assertTrue(t.shouldPost("live", "live", 0))
        t.reset()
        assertTrue(t.shouldPost("live", "live", 1))
    }
}
