package io.github.mao96.streamcore

import io.github.mao96.streamcore.config.UrlBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UrlSplitTest {
    @Test fun splitsRtmpIntoServerAndKey() {
        val (server, key) = UrlBuilder.splitRtmp("rtmps://example.com:1936/dev/ph1/drone?user=ph1&pass=s3cret")!!
        assertEquals("rtmps://example.com:1936/dev/ph1", server)
        assertEquals("drone?user=ph1&pass=s3cret", key)
    }

    @Test fun otherSchemesAreNotSplit() {
        assertNull(UrlBuilder.splitRtmp("rtsp://a:b@203.0.113.5:8554/dev/ph1/cam"))
        assertNull(UrlBuilder.splitRtmp("rtmp://203.0.113.5"))
    }
}
