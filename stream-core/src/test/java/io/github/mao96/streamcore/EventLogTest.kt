package io.github.mao96.streamcore

import io.github.mao96.streamcore.diag.EventLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class EventLogTest {
    @Test fun keysNeverReachTheLog() {
        val t = EventLog.clean("failed rtsp://phone1:s3cret@203.0.113.5:8554/dev/phone1/cam")
        assertFalse(t.contains("s3cret"))
        val s = EventLog.clean("srt://203.0.113.5:8890?streamid=publish:dev/phone1/cam:phone1:s3cret")
        assertFalse(s.contains("s3cret"))
    }

    @Test fun trimKeepsNewest() {
        assertEquals(listOf("c", "d"), EventLog.trim(listOf("a", "", "b", "c", "d"), 2))
    }
}
