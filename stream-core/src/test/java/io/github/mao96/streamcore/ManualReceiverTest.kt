package io.github.mao96.streamcore

import io.github.mao96.streamcore.config.ManualReceiver
import org.junit.Assert.assertEquals
import org.junit.Test

class ManualReceiverTest {
    @Test fun rtmpServerPlusKey() {
        assertEquals("rtmp://live.example.com/app/abcd-1234", ManualReceiver.build("rtmp://live.example.com/app/", "abcd-1234"))
        assertEquals("rtmps://live.example.com:443/app/k", ManualReceiver.build(" rtmps://live.example.com:443/app ", " k "))
        assertEquals("rtmp://live.example.com/app", ManualReceiver.build("rtmp://live.example.com/app"))
    }

    @Test fun userAndPasswordGoInTheUrl() {
        assertEquals("rtsp://cam:p%40ss%20w@203.0.113.5:8554/cam1", ManualReceiver.build("rtsp://203.0.113.5:8554", "cam1", "cam", "p@ss w"))
        assertEquals("rtmp://u@live.example.com/app/k", ManualReceiver.build("rtmp://old:x@live.example.com/app", "k", "u", ""))
    }

    @Test fun srtKeyBecomesStreamId() {
        assertEquals("srt://203.0.113.5:8890?streamid=publish:cam1", ManualReceiver.build("srt://203.0.113.5:8890", "publish:cam1"))
        assertEquals("srt://203.0.113.5:8890?streamid=k&latency=2000", ManualReceiver.build("srt://203.0.113.5:8890?streamid=old&latency=2000", "k"))
        assertEquals("srt://203.0.113.5:8890?streamid=publish:cam1:user:pw", ManualReceiver.build("srt://203.0.113.5:8890", "cam1", "user", "pw"))
        assertEquals("srt://203.0.113.5:8890?streamid=publish:{name}:user:pw", ManualReceiver.build("srt://203.0.113.5:8890", null, "user", "pw"))
    }

    @Test(expected = ManualReceiver.Error.NoAddress::class) fun emptyAddress() { ManualReceiver.build("  ") }
    @Test(expected = ManualReceiver.Error.BadScheme::class) fun httpIsNotAPublishUrl() { ManualReceiver.build("https://live.example.com/app") }
    @Test(expected = ManualReceiver.Error.BadScheme::class) fun noScheme() { ManualReceiver.build("live.example.com/app") }
    @Test(expected = ManualReceiver.Error.BadHost::class) fun noHost() { ManualReceiver.build("rtmp:///app") }
}
