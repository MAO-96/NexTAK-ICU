package io.github.mao96.streamcore

import io.github.mao96.streamcore.geo.PositionTracker
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FreshFixTest {
    private val s = 1_000_000_000L

    @Test fun recentFixIsFresh() = assertTrue(PositionTracker.isFresh(100 * s, 110 * s, 30_000))
    @Test fun oldFixIsNotSent() = assertFalse(PositionTracker.isFresh(100 * s, 131 * s, 30_000))
    @Test fun fixWithoutClockIsNotTrusted() = assertFalse(PositionTracker.isFresh(0, 10 * s, 30_000))
    @Test fun fixFromTheFutureIsRejected() = assertFalse(PositionTracker.isFresh(200 * s, 100 * s, 30_000))
}
