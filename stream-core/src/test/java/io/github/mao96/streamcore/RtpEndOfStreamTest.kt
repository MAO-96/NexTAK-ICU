package io.github.mao96.streamcore.relay

import com.alexvas.rtsp.parser.RtpHeaderParser
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.EOFException

/**
 * A camera closing its connection must end the read, not look like "no packet yet": rtsp-client
 * 5.4.0 then spun at full CPU forever and the relay never reconnected (fixed in third_party).
 */
class RtpEndOfStreamTest {
    @Test(expected = EOFException::class) fun closedConnectionThrows() {
        RtpHeaderParser.readHeader(ByteArrayInputStream(ByteArray(0)))
    }

    @Test(expected = EOFException::class) fun cutOffInterleaveHeaderThrows() {
        RtpHeaderParser.readHeader(ByteArrayInputStream(byteArrayOf(0x24, 0x00)))
    }

    @Test fun wholePacketStillParses() {
        // $ ch0 len=16 | RTP v2 pt=96 seq=1 ts=90000 ssrc=1 | 4 bytes payload
        val pkt = byteArrayOf(0x24, 0x00, 0x00, 0x10, 0x80.toByte(), 0x60, 0x00, 0x01, 0x00, 0x01, 0x5F, 0x90.toByte(), 0x00, 0x00, 0x00, 0x01, 1, 2, 3, 4)
        val h = RtpHeaderParser.readHeader(ByteArrayInputStream(pkt))!!
        assertEquals(96, h.payloadType)
        assertEquals(90_000L, h.timeStamp)
        assertEquals(4, h.payloadSize)
    }
}
