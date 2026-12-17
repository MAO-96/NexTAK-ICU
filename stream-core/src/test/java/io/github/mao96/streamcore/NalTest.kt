package io.github.mao96.streamcore

import io.github.mao96.streamcore.relay.Nal
import io.github.mao96.streamcore.relay.Nal.Codec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NalTest {
    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test fun offsets() {
        val d = b(0, 0, 0, 1, 0x67, 9, 0, 0, 1, 0x68, 9, 0, 0, 0, 1, 0x65, 9)
        assertEquals(listOf(4, 9, 15), Nal.nalOffsets(d))
    }

    @Test fun h264Keyframe() {
        assertTrue(Nal.isKeyframe(Codec.H264, b(0, 0, 0, 1, 0x67, 1, 0, 0, 0, 1, 0x68, 1, 0, 0, 0, 1, 0x65, 1)))
        assertFalse(Nal.isKeyframe(Codec.H264, b(0, 0, 0, 1, 0x41, 1, 2)))
        assertTrue(Nal.isKeyframe(Codec.H264, b(0x65, 1, 2))) // bare NAL
    }

    @Test fun h265Keyframe() {
        // IDR_W_RADL type 19 → header byte (19 << 1) = 0x26
        assertTrue(Nal.isKeyframe(Codec.H265, b(0, 0, 0, 1, 0x26, 1, 1)))
        // TRAIL_R type 1 → 0x02
        assertFalse(Nal.isKeyframe(Codec.H265, b(0, 0, 0, 1, 0x02, 1, 1)))
    }

    @Test fun startCode() {
        assertArrayEquals(b(0, 0, 0, 1, 0x65), Nal.withStartCode(b(0x65)))
        assertArrayEquals(b(0, 0, 1, 0x65), Nal.withStartCode(b(0, 0, 1, 0x65)))
    }
}
