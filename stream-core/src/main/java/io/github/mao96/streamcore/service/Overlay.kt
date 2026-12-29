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
    val showCallsign: Boolean = true,
    val showTime: Boolean = true,
    val showPosition: Boolean = true,
    val showHeading: Boolean = true,
    /** MGRS when true, otherwise decimal lat/lon. */
    val mgrs: Boolean = true,
    val utc: Boolean = false,
    /**
     * Put once in front of the position / heading ("本機", "PHONE"): they come from this phone, not
     * from a drone or camera whose picture may be on screen. Empty: no label.
     */
    val phoneLabel: String = "",
)

object OverlayText {
    fun build(s: OverlaySettings, nowMs: Long, lat: Double?, lon: Double?, heading: Float?): String {
        val parts = mutableListOf<String>()
        if (s.showCallsign && s.callsign.isNotBlank()) parts += s.callsign.trim()
        if (s.showTime) {
            val f = SimpleDateFormat(if (s.utc) "yyyy-MM-dd HH:mm:ss'Z'" else "yyyy-MM-dd HH:mm:ss", Locale.US)
            if (s.utc) f.timeZone = TimeZone.getTimeZone("UTC")
            parts += f.format(Date(nowMs))
        }
        val phone = mutableListOf<String>()
        if (s.showPosition) {
            phone += if (lat == null || lon == null) "NO GPS"
            else if (s.mgrs && lat in -80.0..84.0) Mgrs.format(lat, lon)
            else "%.5f, %.5f".format(Locale.US, lat, lon)
        }
        if (s.showHeading && heading != null) phone += "%03d°".format(Locale.US, Math.round(heading) % 360)
        if (phone.isNotEmpty() && s.phoneLabel.isNotBlank()) phone[0] = s.phoneLabel.trim() + " " + phone[0]
        return (parts + phone).joinToString("  ·  ")
    }
}
