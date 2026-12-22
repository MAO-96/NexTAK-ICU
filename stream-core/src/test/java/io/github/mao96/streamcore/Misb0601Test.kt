package io.github.mao96.streamcore

import io.github.mao96.streamcore.klv.Misb0601
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class Misb0601Test {
    private fun hex(b: ByteArray) = b.joinToString("") { "%02X".format(it) }

    /** Values from the MISB ST 0601 item examples. */
    @Test fun mappingsMatchTheStandardExamples() {
        assertEquals(0x5595B66DL, Misb0601.mapSigned(60.176822966978335, 90.0))
        assertEquals(0x5B5360C4L, Misb0601.mapSigned(128.42675904204452, 180.0))
        assertEquals(0x71C2L, Misb0601.map(159.9744, 0.0, 360.0, 0xFFFF))
        assertEquals(0xC221L, Misb0601.map(14190.7195, -900.0, 19000.0, 0xFFFF))
        assertEquals(0xCD9CL, Misb0601.map(144.5713, 0.0, 180.0, 0xFFFF))
        assertEquals(0xD917L, Misb0601.map(152.6436, 0.0, 180.0, 0xFFFF))
        assertEquals(0x87F84B86L, Misb0601.mapSigned(-168.79232483394085, 180.0) and 0xFFFFFFFFL)
    }

    @Test fun packetLayout() {
        val p = Misb0601.encode(
            Misb0601.Frame(timeUs = 1_231_798_102_000_000L, latDeg = 60.176822966978335, lonDeg = 128.42675904204452,
                headingDeg = 159.9744, hfovDeg = 144.5713, vfovDeg = 152.6436, platform = "ICU-1"),
        )
        assertArrayEquals(Misb0601.KEY, p.copyOfRange(0, 16))
        val len = p[16].toInt() and 0xFF
        assertEquals(p.size - 17, len)
        // first item is the time stamp, last is the checksum over everything before its value
        assertEquals("0208" + "00046050584E0180", hex(p.copyOfRange(17, 27)))
        assertEquals("0102", hex(p.copyOfRange(p.size - 4, p.size - 2)))
        val sum = ((p[p.size - 2].toInt() and 0xFF) shl 8) or (p[p.size - 1].toInt() and 0xFF)
        assertEquals(Misb0601.checksum(p, p.size - 2), sum)
        // latitude item
        val i = hex(p).indexOf("0D04")
        assertEquals("0D045595B66D", hex(p).substring(i, i + 12))
    }

    @Test fun checksumMatchesReferenceAlgorithm() {
        // bcc_16 on 01 02 03: 0x0100 + 0x02 + 0x0300
        assertEquals(0x0402, Misb0601.checksum(byteArrayOf(1, 2, 3)))
    }

    @Test fun longValuesUseLongFormBer() {
        val p = Misb0601.encode(Misb0601.Frame(0, 0.0, 0.0, missionId = "m".repeat(120), platform = "p".repeat(20)))
        assertEquals(0x81, p[16].toInt() and 0xFF)
        assertEquals(p.size - 18, p[17].toInt() and 0xFF)
    }
}
