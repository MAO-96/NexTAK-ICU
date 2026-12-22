package io.github.mao96.streamcore

import com.pedro.srt.mpeg2ts.Codec
import com.pedro.srt.mpeg2ts.MpegTsPacketizer
import com.pedro.srt.mpeg2ts.packets.KlvPacket
import com.pedro.srt.mpeg2ts.psi.PsiManager
import com.pedro.srt.mpeg2ts.service.Mpeg2TsService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The vendored MPEG-TS muxer declares and carries the KLV track (third_party/rootencoder-srt). */
class KlvTrackTest {
    private fun service() = Mpeg2TsService().apply {
        addTrack(Codec.AAC); addTrack(Codec.AVC); addTrack(Codec.KLV); generatePmt()
    }

    private fun pidOf(p: ByteArray) = ((p[1].toInt() and 0x1F) shl 8) or (p[2].toInt() and 0xFF)

    @Test fun klvNeverTakesTheClock() {
        val s = service()
        val psi = PsiManager(s)
        assertNotEquals(0, psi.getKlvPid().toInt())
        assertEquals(psi.getVideoPid(), s.pcrPid)
        assertNotEquals(psi.getKlvPid(), psi.getVideoPid())
    }

    @Test fun pmtDeclaresKlva() {
        val s = service()
        val psi = PsiManager(s)
        val pmt = MpegTsPacketizer(psi).write(listOf(s.pmt!!)).first()
        val klvPid = psi.getKlvPid().toInt()
        // elementary stream entry: type 0x06, PID, then the 6-byte "KLVA" registration descriptor
        val entry = byteArrayOf(0x06, (0xE0 or (klvPid shr 8)).toByte(), klvPid.toByte(), 0xF0.toByte(), 0x06,
            0x05, 0x04, 'K'.code.toByte(), 'L'.code.toByte(), 'V'.code.toByte(), 'A'.code.toByte())
        assertTrue(indexOf(pmt, entry) > 0)
    }

    @Test fun klvPacketIsPrivateStreamWithoutPcr() {
        val s = service()
        val psi = PsiManager(s)
        val klv = ByteArray(120) { it.toByte() }
        val k = KlvPacket(psi, 1316)
        assertTrue(k.due(5_000_000, 1_000_000))
        val ts = k.create(klv, 5_000_000).flatMap { it.buffer.toList() }.toByteArray()
        assertEquals(0, ts.size % 188)
        val first = ts.copyOfRange(0, 188)
        assertEquals(0x47, first[0].toInt() and 0xFF)
        assertEquals(psi.getKlvPid().toInt(), pidOf(first))
        assertTrue(first[1].toInt() and 0x40 != 0) // payload unit start
        if (first[3].toInt() and 0x20 != 0 && first[4].toInt() != 0) assertFalse(first[5].toInt() and 0x10 != 0) // no PCR
        assertTrue(indexOf(first, byteArrayOf(0, 0, 1, 0xBD.toByte())) > 0)
        assertTrue(indexOf(ts, klv.copyOfRange(0, 16)) > 0)
        assertFalse(k.due(5_500_000, 1_000_000))
        assertTrue(k.due(6_000_000, 1_000_000))
    }

    private fun indexOf(hay: ByteArray, needle: ByteArray): Int {
        outer@ for (i in 0..hay.size - needle.size) {
            for (j in needle.indices) if (hay[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }
}
