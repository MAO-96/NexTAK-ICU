package io.github.mao96.streamcore

import io.github.mao96.streamcore.relay.RelayTimestamps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RelayTimestampsTest {
    /** As rtsp-client reports it: ticks of a 48 kHz clock, converted as if 90 kHz, in µs. */
    private fun reported(ticks48k: Long) = ticks48k * 1_000_000 / RelayTimestamps.ASSUMED_CLOCK_HZ

    @Test fun rescalesTheAudioClock() {
        val a = RelayTimestamps.Audio().apply { reset(48_000) }
        assertEquals(0L, a.ptsUs(reported(960_000)))
        // one second later on the 48 kHz clock
        assertEquals(1_000_000.0, a.ptsUs(reported(960_000 + 48_000))!!.toDouble(), 50.0)
    }

    @Test fun spreadsSeveralFramesFromOnePacket() {
        // Seen from MediaMTX/ffmpeg: 7 AAC frames per RTP packet, all with the packet's timestamp.
        val a = RelayTimestamps.Audio().apply { reset(48_000) }
        val pts = (0 until 7).map { a.ptsUs(reported(0))!! } + (0 until 7).map { a.ptsUs(reported(7 * 1024))!! }
        val frameUs = 1024 * 1_000_000.0 / 48_000
        pts.forEachIndexed { i, p -> assertEquals(i * frameUs, p.toDouble(), 30.0) }
    }

    @Test fun unknownRateGivesNothing() {
        assertNull(RelayTimestamps.Audio().apply { reset(0) }.ptsUs(1234))
    }
}
