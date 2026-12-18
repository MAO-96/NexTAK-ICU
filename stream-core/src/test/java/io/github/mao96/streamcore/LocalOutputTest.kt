package io.github.mao96.streamcore

import io.github.mao96.streamcore.service.LocalOutput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalOutputTest {
    @Test fun parsesAddressAndPort() {
        assertEquals(LocalOutput("239.255.0.10", 5600), LocalOutput.parse("239.255.0.10:5600"))
        assertEquals(LocalOutput("239.1.2.3", 1234), LocalOutput.parse(" udp://@239.1.2.3:1234 "))
        assertEquals(LocalOutput("192.168.1.20", LocalOutput.DEFAULT_PORT), LocalOutput.parse("192.168.1.20"))
        assertEquals("udp://239.255.0.10:5600", LocalOutput("239.255.0.10", 5600).url)
    }

    @Test fun rejectsBadInput() {
        assertNull(LocalOutput.parse("example.com:5600"))
        assertNull(LocalOutput.parse("239.255.0.300:5600"))
        assertNull(LocalOutput.parse("239.255.0.10:0"))
        assertNull(LocalOutput.parse("239.255.0.10:abc"))
        assertNull(LocalOutput.parse(""))
    }
}
