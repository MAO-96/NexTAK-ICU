package io.github.mao96.streamcore.relay

/** Small helpers for Annex-B H.264 / H.265 data. Pure Kotlin for unit tests. */
object Nal {
    enum class Codec { H264, H265 }

    private val START4 = byteArrayOf(0, 0, 0, 1)

    /** Offsets of NAL payloads (after each start code) in [data]. */
    fun nalOffsets(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): List<Int> {
        val end = offset + length
        val out = mutableListOf<Int>()
        var i = offset
        while (i + 2 < end) {
            if (data[i].toInt() == 0 && data[i + 1].toInt() == 0) {
                if (data[i + 2].toInt() == 1) { out += i + 3; i += 3; continue }
                if (i + 3 < end && data[i + 2].toInt() == 0 && data[i + 3].toInt() == 1) { out += i + 4; i += 4; continue }
            }
            i++
        }
        return out
    }

    fun type(codec: Codec, header: Byte): Int = when (codec) {
        Codec.H264 -> header.toInt() and 0x1F
        Codec.H265 -> (header.toInt() shr 1) and 0x3F
    }

    fun isKeyframeNal(codec: Codec, type: Int): Boolean = when (codec) {
        Codec.H264 -> type == 5
        Codec.H265 -> type in 16..21 // BLA, IDR, CRA
    }

    /** True if any NAL in the access unit is an IDR/IRAP picture. */
    fun isKeyframe(codec: Codec, data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Boolean {
        val offs = nalOffsets(data, offset, length)
        if (offs.isEmpty()) return length > 0 && isKeyframeNal(codec, type(codec, data[offset])) // no start code: single NAL
        return offs.any { it < offset + length && isKeyframeNal(codec, type(codec, data[it])) }
    }

    /** Returns the bytes with a 4-byte start code in front, adding one if missing. */
    fun withStartCode(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): ByteArray {
        val hasStart = length >= 3 && data[offset].toInt() == 0 && data[offset + 1].toInt() == 0 &&
            (data[offset + 2].toInt() == 1 || (length >= 4 && data[offset + 2].toInt() == 0 && data[offset + 3].toInt() == 1))
        return if (hasStart) data.copyOfRange(offset, offset + length) else START4 + data.copyOfRange(offset, offset + length)
    }
}
