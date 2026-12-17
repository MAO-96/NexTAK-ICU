package io.github.mao96.streamcore.service

import io.github.mao96.streamcore.geo.Mgrs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** What to burn into the video. Pure formatting so it can be unit tested. */
data class OverlaySettings(
    val enabled: Boolean = false,
    val callsign: String = "",
    val showTime: Boolean = true,
    val showPosition: Boolean = true,
    val showHeading: Boolean = true,
    /** MGRS when true, otherwise decimal lat/lon. */
    val mgrs: Boolean = true,
    val utc: Boolean = false,
)

object OverlayText {
    fun build(s: OverlaySettings, nowMs: Long, lat: Double?, lon: Double?, heading: Float?): String {
        val parts = mutableListOf<String>()
        if (s.callsign.isNotBlank()) parts += s.callsign.trim()
        if (s.showTime) {
            val f = SimpleDateFormat(if (s.utc) "yyyy-MM-dd HH:mm:ss'Z'" else "yyyy-MM-dd HH:mm:ss", Locale.US)
            if (s.utc) f.timeZone = TimeZone.getTimeZone("UTC")
            parts += f.format(Date(nowMs))
        }
        if (s.showPosition) {
            parts += if (lat == null || lon == null) "NO GPS"
            else if (s.mgrs && lat in -80.0..84.0) Mgrs.format(lat, lon)
            else "%.5f, %.5f".format(Locale.US, lat, lon)
        }
        if (s.showHeading && heading != null) parts += "%03d°".format(Locale.US, Math.round(heading) % 360)
        return parts.joinToString("  ·  ")
    }
}
