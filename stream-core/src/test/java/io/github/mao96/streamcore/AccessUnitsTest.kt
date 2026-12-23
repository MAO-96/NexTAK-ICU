package io.github.mao96.streamcore.relay

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessUnitsTest {
    private fun nal(vararg b: Int) = byteArrayOf(0, 0, 0, 1) + b.map { it.toByte() }.toByteArray()

    @Test fun slicesOfOnePictureBecomeOneFrame() {
        val a = AccessUnits()
        assertNull(a.add(nal(0x65, 1), 1000, true))
        assertNull(a.add(nal(0x65, 2), 1000, true))
        assertNull(a.add(nal(0x65, 3), 1000, false))
        val u = a.add(nal(0x41, 4), 34_333, false)!!
        assertEquals(1000L, u.timestampUs)
        assertTrue(u.keyframe)
        assertArrayEquals(nal(0x65, 1) + nal(0x65, 2) + nal(0x65, 3), u.data)
        val v = a.flush()!!
        assertEquals(34_333L, v.timestampUs)
        assertEquals(false, v.keyframe)
        assertNull(a.flush())
    }
}
