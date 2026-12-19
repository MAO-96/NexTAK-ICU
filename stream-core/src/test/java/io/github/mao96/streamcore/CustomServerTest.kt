package io.github.mao96.streamcore

import io.github.mao96.streamcore.config.ProfileImporter
import io.github.mao96.streamcore.config.Protocol
import io.github.mao96.streamcore.config.ServerProfile
import io.github.mao96.streamcore.config.UrlBuilder
import io.github.mao96.streamcore.select.HostKind
import io.github.mao96.streamcore.select.NetworkState
import io.github.mao96.streamcore.select.ProtocolSelector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomServerTest {
    private val anyNet = NetworkState(onLocalNetwork = false, vpnActive = false)

    @Test fun foreignUrlIsKeptAsTyped() {
        val url = "rtsp://alice:s3cret@203.0.113.7:8554/live/cam1"
        val r = ProfileImporter.importManual(url)
        assertEquals(url, r.profile.customUrl)
        assertTrue(r.profile.isCustom)
    }

    @Test fun urlWithoutCredentialsIsAccepted() {
        val r = ProfileImporter.importManual("rtmp://stream.example.com/live/abcd-key")
        assertEquals("rtmp://stream.example.com/live/abcd-key", r.profile.customUrl)
    }

    @Test fun ourOwnFormatStillParsesAsOurServer() {
        val r = ProfileImporter.importManual("rtsps://s24:k3y@tak.example.com:8322/dev/s24/cam")
        assertNull(r.profile.customUrl)
        assertEquals("s24", r.profile.device)
        assertEquals("tak.example.com", r.profile.tlsHost)
    }

    @Test(expected = ProfileImporter.Error.Unrecognized::class)
    fun nonStreamingUrlIsRejected() { ProfileImporter.importManual("https://example.com/page") }

    @Test fun selectorUsesCustomUrlOnlyEvenUnencryptedPublic() {
        val c = ProtocolSelector.candidates(ServerProfile.custom("rtmp://203.0.113.7/live/x"), anyNet, Protocol.SRT)
        assertEquals(1, c.size)
        assertEquals(Protocol.RTMP, c[0].protocol)
        assertEquals(HostKind.PUBLIC, c[0].hostKind)
        assertTrue(c[0].showUnencryptedWarning)
    }

    @Test fun nameSubstitution() {
        assertEquals("srt://h:9000?streamid=publish:cam2", UrlBuilder.custom("srt://h:9000?streamid=publish:{name}", "cam2"))
        assertEquals("rtmp://h/live/key", UrlBuilder.custom("rtmp://h/live/key", "cam2"))
    }

    @Test fun toStringHidesPassword() {
        val s = ServerProfile.custom("rtsp://alice:s3cret@203.0.113.7/live").toString()
        assertFalse(s.contains("s3cret"))
    }
}
