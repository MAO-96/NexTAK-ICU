package io.github.mao96.streamcore

import io.github.mao96.streamcore.config.ProfileImporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileImporterTest {
    @Test fun rtmpsQr() {
        val r = ProfileImporter.import("rtmps://tak.example.com:1936/dev/s24/cam?user=s24&pass=k3y")
        assertEquals("s24", r.profile.device)
        assertEquals("k3y", r.profile.key)
        assertEquals("tak.example.com", r.profile.tlsHost)
        assertEquals(emptyList<String>(), r.profile.hosts)
        assertEquals("cam", r.streamName)
    }

    @Test fun rtmpQr() {
        val r = ProfileImporter.import("rtmp://192.168.0.10:1935/dev/s24/cam?user=s24&pass=k3y")
        assertEquals(listOf("192.168.0.10"), r.profile.hosts)
        assertEquals(null, r.profile.tlsHost)
    }

    @Test fun copiedTextWithSeveralUrls() {
        val text = """
            RTSP: rtsp://s24:k3y@192.168.0.10:8554/dev/s24/cam
            RTSP: rtsp://s24:k3y@100.100.1.2:8554/dev/s24/cam
            RTSPS: rtsps://s24:k3y@tak.example.com:8322/dev/s24/cam
            RTMP: rtmp://192.168.0.10:1935/dev/s24/cam?user=s24&pass=k3y
        """.trimIndent()
        val r = ProfileImporter.import(text)
        assertEquals(listOf("192.168.0.10", "100.100.1.2"), r.profile.hosts)
        assertEquals("tak.example.com", r.profile.tlsHost)
        assertFalse(r.profile.srtEnabled)
    }

    @Test fun srtUrl() {
        val r = ProfileImporter.import("srt://192.168.0.10:8890?streamid=publish:dev/s24/cam:s24:k3y")
        assertEquals("s24", r.profile.device)
        assertEquals("k3y", r.profile.key)
        assertTrue(r.profile.srtEnabled)
        assertEquals("cam", r.streamName)
    }

    @Test fun appJson() {
        val r = ProfileImporter.import("""{"v":1,"dev":"s24","key":"k3y","hosts":["192.168.0.10","100.100.1.2"],"tls_host":"tak.example.com","srt":true}""")
        assertEquals(2, r.profile.hosts.size)
        assertTrue(r.profile.srtEnabled)
    }

    @Test(expected = ProfileImporter.Error.Unrecognized::class)
    fun garbage() { ProfileImporter.import("hello world") }

    @Test(expected = ProfileImporter.Error.MissingCredentials::class)
    fun noKey() { ProfileImporter.import("rtmp://192.168.0.10:1935/live/cam") }

    @Test fun toStringHidesKey() {
        val r = ProfileImporter.import("rtmp://192.168.0.10:1935/dev/s24/cam?user=s24&pass=k3y")
        assertFalse(r.profile.toString().contains("k3y"))
    }
}
