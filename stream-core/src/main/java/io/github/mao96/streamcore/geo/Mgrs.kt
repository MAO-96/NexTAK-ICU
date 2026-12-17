package io.github.mao96.streamcore.geo

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** WGS84 lat/lon → UTM and MGRS (1 m precision). Valid for latitudes −80…84. */
object Mgrs {
    private const val A = 6378137.0
    private const val F = 1 / 298.257223563
    private const val K0 = 0.9996
    private val E2 = F * (2 - F)
    private val EP2 = E2 / (1 - E2)

    data class Utm(val zone: Int, val band: Char, val easting: Double, val northing: Double)

    private const val BANDS = "CDEFGHJKLMNPQRSTUVWXX"

    fun toUtm(lat: Double, lon: Double): Utm {
        require(lat in -80.0..84.0) { "MGRS covers −80…84°" }
        var zone = floor((lon + 180) / 6).toInt() + 1
        if (zone > 60) zone = 60
        // Norway / Svalbard exceptions
        if (lat >= 56 && lat < 64 && lon >= 3 && lon < 12) zone = 32
        if (lat >= 72) when {
            lon >= 0 && lon < 9 -> zone = 31
            lon >= 9 && lon < 21 -> zone = 33
            lon >= 21 && lon < 33 -> zone = 35
            lon >= 33 && lon < 42 -> zone = 37
        }
        val lon0 = Math.toRadians((zone - 1) * 6 - 180 + 3.0)
        val phi = Math.toRadians(lat); val lam = Math.toRadians(lon)
        val n = A / sqrt(1 - E2 * sin(phi) * sin(phi))
        val t = tan(phi) * tan(phi)
        val c = EP2 * cos(phi) * cos(phi)
        val a = cos(phi) * (lam - lon0)
        val m = A * ((1 - E2 / 4 - 3 * E2 * E2 / 64 - 5 * E2 * E2 * E2 / 256) * phi
            - (3 * E2 / 8 + 3 * E2 * E2 / 32 + 45 * E2 * E2 * E2 / 1024) * sin(2 * phi)
            + (15 * E2 * E2 / 256 + 45 * E2 * E2 * E2 / 1024) * sin(4 * phi)
            - (35 * E2 * E2 * E2 / 3072) * sin(6 * phi))
        val easting = K0 * n * (a + (1 - t + c) * a * a * a / 6 + (5 - 18 * t + t * t + 72 * c - 58 * EP2) * a * a * a * a * a / 120) + 500000.0
        var northing = K0 * (m + n * tan(phi) * (a * a / 2 + (5 - t + 9 * c + 4 * c * c) * a * a * a * a / 24 +
            (61 - 58 * t + t * t + 600 * c - 330 * EP2) * a * a * a * a * a * a / 720))
        if (lat < 0) northing += 10000000.0
        val band = BANDS[((lat + 80) / 8).toInt().coerceIn(0, BANDS.length - 1)]
        return Utm(zone, band, easting, northing)
    }

    private val SET_COLS = arrayOf("ABCDEFGH", "JKLMNPQR", "STUVWXYZ")
    private const val ROWS = "ABCDEFGHJKLMNPQRSTUV"

    /** e.g. "18S UJ 23487 06483". */
    fun format(lat: Double, lon: Double): String {
        val u = toUtm(lat, lon)
        val e = floor(u.easting).toLong()
        val nn = floor(u.northing).toLong()
        val col = SET_COLS[(u.zone - 1) % 3][((e / 100000) - 1).toInt()]
        val rowOffset = if (u.zone % 2 == 0) 5 else 0
        val row = ROWS[(((nn / 100000) % 20).toInt() + rowOffset) % 20]
        return "%d%c %c%c %05d %05d".format(u.zone, u.band, col, row, e % 100000, nn % 100000)
    }

    @Suppress("unused") private const val DEG = PI / 180
}
