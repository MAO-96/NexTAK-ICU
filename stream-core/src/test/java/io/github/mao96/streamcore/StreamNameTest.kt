package io.github.mao96.streamcore

import io.github.mao96.streamcore.config.StreamName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamNameTest {
    @Test fun valid() { assertTrue(StreamName.isValid("cam-1")); assertTrue(StreamName.isValid("a")) }
    @Test fun invalid() {
        listOf("", "Cam", "cam_1", "-cam", "cam-", "中文", "a b").forEach { assertFalse(it, StreamName.isValid(it)) }
    }
    @Test fun sanitize() {
        assertEquals("front-cam", StreamName.sanitize(" Front Cam! "))
        assertEquals(null, StreamName.sanitize("中文"))
    }
}
