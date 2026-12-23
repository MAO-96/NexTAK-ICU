package io.github.mao96.streamcore

import io.github.mao96.streamcore.config.Protocol
import io.github.mao96.streamcore.config.ServerProfile
import io.github.mao96.streamcore.config.UrlBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class UrlBuilderTest {
    private val p = ServerProfile(device = "s24", key = "k3y", hosts = listOf("192.168.0.10"), tlsHost = "tak.example.com")

    @Test fun rtsp() = assertEquals("rtsp://s24:k3y@192.168.0.10:8554/dev/s24/cam", UrlBuilder.build(Protocol.RTSP, "192.168.0.10", p, "cam"))
    @Test fun rtsps() = assertEquals("rtsps://s24:k3y@tak.example.com:8322/dev/s24/cam", UrlBuilder.build(Protocol.RTSPS, "tak.example.com", p, "cam"))
    @Test fun rtmp() = assertEquals("rtmp://192.168.0.10:1935/dev/s24/cam?user=s24&pass=k3y", UrlBuilder.build(Protocol.RTMP, "192.168.0.10", p, "cam"))
    @Test fun rtmps() = assertEquals("rtmps://tak.example.com:1936/dev/s24/cam?user=s24&pass=k3y", UrlBuilder.build(Protocol.RTMPS, "tak.example.com", p, "cam"))
    @Test fun srt() = assertEquals("srt://192.168.0.10:8890?streamid=publish:dev/s24/cam:s24:k3y", UrlBuilder.build(Protocol.SRT, "192.168.0.10", p, "cam"))

    @Test fun specialCharsInKeyAreEncoded() {
        val url = UrlBuilder.build(Protocol.RTSP, "192.168.0.10", p.copy(key = "a@b:c"), "cam")
        assertEquals("rtsp://s24:a%40b%3Ac@192.168.0.10:8554/dev/s24/cam", url)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBadName() { UrlBuilder.build(Protocol.RTSP, "h", p, "Bad Name") }

    @Test fun redactHidesSecrets() {
        for (proto in Protocol.entries) {
            val host = if (proto.encrypted && proto != Protocol.SRT) "tak.example.com" else "192.168.0.10"
            val r = UrlBuilder.redact(UrlBuilder.build(proto, host, p, "cam", srtPassphrase = "pp-secret"))
            assertFalse("$proto leaked: $r", r.contains("k3y") || r.contains("pp-secret"))
        }
    }

    @Test fun viewerPrefersTlsHostAndHasNoCredentials() {
        val p = ServerProfile(device = "phone1", key = "k3y", hosts = listOf("203.0.113.5"), tlsHost = "stream.example.com")
        assertEquals("rtsps://stream.example.com:8322/dev/phone1/cam", UrlBuilder.viewer(p, "cam"))
        assertEquals("rtsp://203.0.113.5:8554/dev/phone1/cam", UrlBuilder.viewer(p.copy(tlsHost = null), "cam"))
        assertEquals("rtsp://[2001:db8::1]:8554/dev/phone1/cam", UrlBuilder.viewer(p.copy(tlsHost = null, hosts = listOf("2001:db8::1")), "cam"))
        assertEquals(null, UrlBuilder.viewer(ServerProfile.custom("rtsp://203.0.113.5/x"), "cam"))
        assertEquals(null, UrlBuilder.viewer(p.copy(tlsHost = null, hosts = emptyList()), "cam"))
    }
}
