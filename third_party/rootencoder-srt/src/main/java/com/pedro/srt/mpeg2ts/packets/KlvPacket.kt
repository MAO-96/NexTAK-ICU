/*
 * NexTAK ICU addition to RootEncoder's MPEG-TS module (Apache License 2.0).
 */
package com.pedro.srt.mpeg2ts.packets

import com.pedro.srt.mpeg2ts.MpegTsPacket
import com.pedro.srt.mpeg2ts.MpegTsPacketizer
import com.pedro.srt.mpeg2ts.MpegType
import com.pedro.srt.mpeg2ts.Pes
import com.pedro.srt.mpeg2ts.PesType
import com.pedro.srt.mpeg2ts.psi.PsiManager
import com.pedro.srt.srt.packets.data.PacketPosition
import com.pedro.srt.utils.chunkPackets
import java.nio.ByteBuffer

/**
 * One KLV packet as a private_stream_1 PES on the KLV PID, timed with the video it describes
 * (MISB ST 1402 asynchronous carriage; the PTS lets players line it up anyway).
 */
class KlvPacket(private val psiManager: PsiManager, private var limitSize: Int) {
  private val packetizer = MpegTsPacketizer(psiManager)
  /** Last time a packet was built, in the video's timeline (µs). */
  var lastPtsUs = Long.MIN_VALUE
    private set

  fun setLimitSize(limitSize: Int) { this.limitSize = limitSize }

  /** True when [ptsUs] is at least [intervalUs] after the last packet (or the timeline jumped back). */
  fun due(ptsUs: Long, intervalUs: Long): Boolean =
    lastPtsUs == Long.MIN_VALUE || ptsUs - lastPtsUs >= intervalUs || ptsUs < lastPtsUs

  fun create(klv: ByteArray, ptsUs: Long): List<MpegTsPacket> {
    val pid = psiManager.getKlvPid().toInt()
    if (pid == 0 || klv.isEmpty()) return emptyList()
    lastPtsUs = ptsUs
    val pes = Pes(pid, false, PesType.PRIVATE_STREAM_1, ptsUs, ByteBuffer.wrap(klv))
    val chunk = limitSize / MpegTsPacketizer.packetSize
    return packetizer.write(listOf(pes)).chunkPackets(chunk).map { b ->
      MpegTsPacket(b, MpegType.PSI, PacketPosition.SINGLE, isKey = false)
    }
  }

  fun reset() {
    packetizer.reset()
    lastPtsUs = Long.MIN_VALUE
  }
}
