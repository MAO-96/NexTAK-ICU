package io.github.mao96.streamcore.cot

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Builds Cursor-on-Target situational-awareness events, so ATAK shows the camera operator on the
 * map with the direction and field of view of the camera, and (for LAN video) a link to the video.
 * Pure Kotlin: no Android types, so it is unit-tested.
 */
object CotEvent {

    data class Position(
        val lat: Double,
        val lon: Double,
        /** Height above the WGS-84 ellipsoid in metres, or null if unknown. */
        val hae: Double? = null,
        /** Horizontal accuracy in metres, or null if unknown. */
        val accuracyM: Double? = null,
        /** Course over ground in degrees true, or null. */
        val courseDeg: Double? = null,
        val speedMps: Double? = null,
    )

    /** Where the camera points; drawn by ATAK as a cone. */
    data class Sensor(val azimuthDeg: Double, val hfovDeg: Double, val vfovDeg: Double, val rangeM: Int = 100)

    const val UNKNOWN = 9_999_999.0

    /**
     * ATAK's own "sensor" point: drawn as a camera icon with the field-of-view cone, instead of the
     * blue friendly-unit square that "a-f-G-U-C" gives.
     */
    const val CAMERA_TYPE = "b-m-p-s-p-loc"

    /** TAK's keep-alive: servers answer it with a "t-x-c-t-r" pong. */
    fun ping(nowMs: Long): String {
        val t = iso(nowMs)
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<event version=\"2.0\" uid=\"takPing\" type=\"t-x-c-t\" how=\"h-g-i-g-o\" time=\"$t\" start=\"$t\" stale=\"${iso(nowMs + 20_000)}\">" +
            "<point lat=\"0\" lon=\"0\" hae=\"0\" ce=\"9999999\" le=\"9999999\"/><detail/></event>"
    }

    fun sa(
        uid: String,
        callsign: String,
        position: Position,
        nowMs: Long,
        staleSeconds: Int = 30,
        type: String = CAMERA_TYPE,
        batteryPercent: Int? = null,
        sensor: Sensor? = null,
        videoUrl: String? = null,
        appVersion: String = "",
    ): String {
        val time = iso(nowMs)
        val stale = iso(nowMs + staleSeconds * 1000L)
        val p = position
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
            append("<event version=\"2.0\" uid=\"").append(esc(uid)).append("\" type=\"").append(esc(type))
            append("\" how=\"m-g\" time=\"").append(time).append("\" start=\"").append(time).append("\" stale=\"").append(stale).append("\">")
            append("<point lat=\"").append(fmt(p.lat, 7)).append("\" lon=\"").append(fmt(p.lon, 7))
            append("\" hae=\"").append(fmt(p.hae ?: UNKNOWN, 1))
            append("\" ce=\"").append(fmt(p.accuracyM ?: UNKNOWN, 1)).append("\" le=\"").append(fmt(UNKNOWN, 1)).append("\"/>")
            append("<detail>")
            append("<contact callsign=\"").append(esc(callsign)).append("\"/>")
            append("<uid Droid=\"").append(esc(callsign)).append("\"/>")
            append("<precisionlocation geopointsrc=\"GPS\" altsrc=\"").append(if (p.hae != null) "GPS" else "???").append("\"/>")
            append("<takv device=\"Android\" platform=\"NexTAK ICU\" os=\"Android\" version=\"").append(esc(appVersion)).append("\"/>")
            if (p.courseDeg != null || p.speedMps != null) {
                append("<track course=\"").append(fmt(p.courseDeg ?: 0.0, 1)).append("\" speed=\"").append(fmt(p.speedMps ?: 0.0, 2)).append("\"/>")
            }
            batteryPercent?.let { append("<status battery=\"").append(it.coerceIn(0, 100)).append("\"/>") }
            sensor?.let { s ->
                append("<sensor azimuth=\"").append(fmt(norm360(s.azimuthDeg), 1))
                append("\" fov=\"").append(fmt(s.hfovDeg, 1)).append("\" vfov=\"").append(fmt(s.vfovDeg, 1))
                append("\" range=\"").append(s.rangeM).append("\" elevation=\"0\" roll=\"0\" type=\"r-e\" version=\"0.6\"/>")
            }
            videoUrl?.let { append("<__video url=\"").append(esc(it)).append("\"/>") }
            append("</detail></event>")
        }
    }

    /** Horizontal field of view in degrees for a sensor [widthMm] wide behind a [focalMm] lens at [zoom]×. */
    fun fovDeg(widthMm: Double, focalMm: Double, zoom: Double = 1.0): Double {
        val half = Math.atan(widthMm / (2 * focalMm)) // radians
        return Math.toDegrees(2 * Math.atan(Math.tan(half) / zoom.coerceAtLeast(1.0)))
    }

    private fun norm360(d: Double) = ((d % 360) + 360) % 360

    private fun fmt(v: Double, decimals: Int) = String.format(Locale.US, "%.${decimals}f", v)

    private fun iso(ms: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

    private fun esc(s: String) = buildString(s.length) {
        for (c in s) when (c) {
            '&' -> append("&amp;"); '<' -> append("&lt;"); '>' -> append("&gt;")
            '"' -> append("&quot;"); '\'' -> append("&apos;")
            else -> if (c.code >= 0x20 || c == '\t') append(c)
        }
    }
}
