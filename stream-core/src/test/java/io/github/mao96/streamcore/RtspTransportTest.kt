package io.github.mao96.streamcore

import io.github.mao96.streamcore.config.Protocol
import io.github.mao96.streamcore.config.RtspTransport
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RtspTransportTest {
    @Test fun tcpByDefault() {
        Protocol.entries.forEach { assertFalse(RtspTransport.useUdp(it, preferUdp = false)) }
        assertFalse(RtspTransport.useUdp(null, preferUdp = false))
    }

    @Test fun udpOnlyForPlainRtsp() {
        assertTrue(RtspTransport.useUdp(Protocol.RTSP, preferUdp = true))
        assertFalse(RtspTransport.useUdp(Protocol.RTSPS, preferUdp = true))
        assertFalse(RtspTransport.useUdp(Protocol.SRT, preferUdp = true))
        assertFalse(RtspTransport.useUdp(null, preferUdp = true))
    }
}
