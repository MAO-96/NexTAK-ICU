package io.github.mao96.streamcore.klv

import java.io.ByteArrayOutputStream
import kotlin.math.roundToLong

/**
 * Encodes a MISB ST 0601 (UAS Datalink) local set: where the phone is and where its camera looks.
 * Viewers such as ATAK read it from the video's KLV track to place the sensor and its view on
 * the map. Only the items a phone can really measure are written; unknown ones are left out.
 */
object Misb0601 {
    /** Universal key of the UAS Datalink local set. */
    val KEY = byteArrayOf(
        0x06, 0x0E, 0x2B, 0x34, 0x02, 0x0B, 0x01, 0x01,
        0x0E, 0x01, 0x03, 0x01, 0x01, 0x00, 0x00, 0x00,
    )
    const val VERSION = 17

    data class Frame(
        /** UTC, microseconds since 1970 (Precision Time Stamp). */
        val timeUs: Long,
        val latDeg: Double,
        val lonDeg: Double,
        /** Height above the WGS84 ellipsoid (GPS), metres. */
        val haeM: Double? = null,
        /** Height above mean sea level, metres, when the phone reports it. */
        val mslM: Double? = null,
        /** Direction the camera looks, degrees true. Sent as platform heading with azimuth 0. */
        val headingDeg: Double? = null,
        /** Camera tilt: 0 level, negative looking down, degrees. */
        val elevationDeg: Double? = null,
        val hfovDeg: Double? = null,
        val vfovDeg: Double? = null,
        val missionId: String? = null,
        val platform: String? = null,
        val sensor: String? = null,
    )

    fun encode(f: Frame): ByteArray {
        val items = ByteArrayOutputStream()
        fun item(tag: Int, value: ByteArray) { items.write(tag); writeBerLength(items, value.size); items.write(value) }

        item(2, u64(f.timeUs))
        item(65, byteArrayOf(VERSION.toByte()))
        f.missionId?.let { item(3, text(it)) }
        f.platform?.let { item(10, text(it)) }
        f.sensor?.let { item(11, text(it)) }
        f.headingDeg?.let { item(5, u16(map(norm360(it), 0.0, 360.0, 0xFFFF))) }
        item(13, s32(mapSigned(f.latDeg.coerceIn(-90.0, 90.0), 90.0)))
        item(14, s32(mapSigned(f.lonDeg.coerceIn(-180.0, 180.0), 180.0)))
        f.mslM?.let { item(15, u16(map(it.coerceIn(-900.0, 19000.0), -900.0, 19000.0, 0xFFFF))) }
        f.hfovDeg?.let { item(16, u16(map(it.coerceIn(0.0, 180.0), 0.0, 180.0, 0xFFFF))) }
        f.vfovDeg?.let { item(17, u16(map(it.coerceIn(0.0, 180.0), 0.0, 180.0, 0xFFFF))) }
        if (f.headingDeg != null) item(18, u32(0))
        f.elevationDeg?.let { item(19, s32(mapSigned(it.coerceIn(-180.0, 180.0), 180.0))) }
        f.haeM?.let { item(75, u16(map(it.coerceIn(-900.0, 19000.0), -900.0, 19000.0, 0xFFFF))) }

        // Checksum covers everything from the key to the checksum's own tag and length.
        val body = items.toByteArray()
        val out = ByteArrayOutputStream()
        out.write(KEY)
        writeBerLength(out, body.size + 4)
        out.write(body)
        out.write(1); out.write(2)
        val sum = checksum(out.toByteArray())
        out.write(sum shr 8 and 0xFF); out.write(sum and 0xFF)
        return out.toByteArray()
    }

    /** MISB ST 0601 16-bit running sum (bcc_16). */
    fun checksum(bytes: ByteArray, length: Int = bytes.size): Int {
        var bcc = 0
        for (i in 0 until length) bcc += (bytes[i].toInt() and 0xFF) shl (8 * ((i + 1) % 2))
        return bcc and 0xFFFF
    }

    fun writeBerLength(out: ByteArrayOutputStream, n: Int) {
        when {
            n < 0x80 -> out.write(n)
            n <= 0xFF -> { out.write(0x81); out.write(n) }
            else -> { out.write(0x82); out.write(n shr 8 and 0xFF); out.write(n and 0xFF) }
        }
    }

    /** value in [min, max] → 0..maxInt, rounded. */
    fun map(value: Double, min: Double, max: Double, maxInt: Long): Long = ((value - min) / (max - min) * maxInt).roundToLong()

    /** value in [-range, range] → ±0x7FFFFFFF (0x80000000 is reserved for "error"). */
    fun mapSigned(value: Double, range: Double): Long = (value / range * 0x7FFFFFFF).roundToLong()

    private fun norm360(d: Double) = ((d % 360) + 360) % 360

    private fun text(s: String): ByteArray = s.toByteArray(Charsets.UTF_8).let { if (it.size > 127) it.copyOf(127) else it }
    private fun u16(v: Long) = byteArrayOf((v shr 8).toByte(), v.toByte())
    private fun u32(v: Long) = byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())
    private fun s32(v: Long) = u32(v and 0xFFFFFFFFL)
    private fun u64(v: Long) = ByteArray(8) { i -> (v shr (56 - 8 * i)).toByte() }
}
