package io.github.mao96.streamcore.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class SecondaryServerTest {
    @Test fun acceptsPushSchemes() {
        assertNull(SecondaryServer.check("srt://203.0.113.5:8890?streamid=publish:cam"))
        assertNull(SecondaryServer.check("rtmp://example.com/live/abc"))
        assertNull(SecondaryServer.check("rtmps://example.com:443/live/abc"))
        assertNull(SecondaryServer.check("rtsp://user:pw@203.0.113.5:8554/{name}"))
        assertNull(SecondaryServer.check("  RTSPS://example.com:8322/cam  "))
    }

    @Test fun rejectsOthers() {
        assertEquals(SecondaryServer.Problem.EMPTY, SecondaryServer.check(null))
        assertEquals(SecondaryServer.Problem.EMPTY, SecondaryServer.check("  "))
        assertEquals(SecondaryServer.Problem.SCHEME, SecondaryServer.check("udp://239.255.0.10:5600"))
        assertEquals(SecondaryServer.Problem.SCHEME, SecondaryServer.check("https://example.com/whip"))
        assertEquals(SecondaryServer.Problem.SCHEME, SecondaryServer.check("example.com/live"))
        assertEquals(SecondaryServer.Problem.HOST, SecondaryServer.check("rtmp:///live/abc"))
    }

    @Test fun labelHidesSecrets() {
        val l = SecondaryServer.label("rtmp://user:secret@example.com/live/KEY123")
        assertEquals("RTMP · example.com", l)
        assertFalse(l.contains("KEY123") || l.contains("secret"))
        assertEquals("SRT · 203.0.113.5", SecondaryServer.label("srt://203.0.113.5:8890?streamid=publish:cam:user:pass"))
    }
}
