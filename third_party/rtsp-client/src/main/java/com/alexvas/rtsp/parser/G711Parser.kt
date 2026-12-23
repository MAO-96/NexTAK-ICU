package com.alexvas.rtsp.parser

class G711Parser() : AudioParser() {
    // NexTAK ICU: list API (see AudioParser).
    override fun processRtpPacketAndGetSamples(
        data: ByteArray,
        length: Int
    ): List<ByteArray> = listOf(data.copyOfRange(0, length))
}
