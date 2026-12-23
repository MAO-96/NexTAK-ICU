package com.alexvas.rtsp.parser

abstract class AudioParser {
    // NexTAK ICU: one RTP packet can carry several audio frames (RFC 3640), so return all of them.
    abstract fun processRtpPacketAndGetSamples(
        data: ByteArray,
        length: Int
    ): List<ByteArray>
}
