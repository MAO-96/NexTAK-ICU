package io.github.mao96.streamcore.geo

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Latest GPS fix and compass bearings, without Google Play services.
 * Several features (overlay, CoT) share one tracker: each calls [start] and [stop] with its own
 * holder key, and the sensors run while any holder needs them.
 */
class PositionTracker(context: Context) : LocationListener, SensorEventListener {
    private val ctx = context.applicationContext
    private val lm = ctx.getSystemService(LocationManager::class.java)
    private val sm = ctx.getSystemService(SensorManager::class.java)

    @Volatile var location: Location? = null; private set
    /** Degrees true (0–360) the top of the phone points to, or null without a rotation sensor. */
    @Volatile var headingDeg: Float? = null; private set
    /**
     * Degrees true (0–360) the back camera looks to, in any phone orientation, or null when the
     * camera points almost straight up or down.
     */
    @Volatile var cameraBearingDeg: Float? = null; private set
    /** Degrees the back camera looks above (+) or below (−) the horizon. */
    @Volatile var cameraElevationDeg: Float? = null; private set

    private val rot = FloatArray(9)
    private val orient = FloatArray(3)
    private val holders = mutableSetOf<String>()
    private var running = false

    /**
     * The last fix if it is at most [maxAgeMs] old, else null. A fix that old must not be sent as the
     * current position: ATAK would show a place the phone left long ago as live.
     */
    fun freshLocation(maxAgeMs: Long = MAX_FIX_AGE_MS): Location? =
        location?.takeIf { isFresh(it.elapsedRealtimeNanos, SystemClock.elapsedRealtimeNanos(), maxAgeMs) }

    fun hasPermission() = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @Synchronized
    fun start(holder: String) {
        holders += holder
        if (!running) begin()
    }

    @Synchronized
    fun stop(holder: String) {
        holders -= holder
        if (holders.isEmpty() && running) end()
    }

    /** Re-registers listeners, e.g. after the location permission was granted. */
    @Synchronized
    fun restart() {
        if (!running) return
        end(); begin()
    }

    @SuppressLint("MissingPermission")
    private fun begin() {
        running = true
        if (hasPermission()) {
            for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                if (lm.isProviderEnabled(p)) {
                    lm.getLastKnownLocation(p)?.let { if (location == null) location = it }
                    // minDistance 0: a phone standing still must keep getting fixes, or they would age out.
                    lm.requestLocationUpdates(p, 1000L, 0f, this, Looper.getMainLooper())
                }
            }
        }
        // 5 readings a second is plenty: the overlay, CoT and KLV read the bearing at most once a
        // second. The UI rate (~16/s) kept the CPU busy for hours of streaming for nothing.
        sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
    }

    private fun end() {
        running = false
        lm.removeUpdates(this)
        sm.unregisterListener(this)
    }

    override fun onLocationChanged(l: Location) {
        val cur = location
        // Prefer GPS; accept a network fix only if no recent GPS fix.
        if (cur == null || l.provider == LocationManager.GPS_PROVIDER || l.time - cur.time > 10_000) location = l
    }

    override fun onSensorChanged(e: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(rot, e.values)
        SensorManager.getOrientation(rot, orient)
        val decl = declination()
        headingDeg = norm(Math.toDegrees(orient[0].toDouble()) + decl)
        // Back camera looks along the device's −Z axis; its world direction is −(third column).
        val east = -rot[2].toDouble()
        val north = -rot[5].toDouble()
        cameraBearingDeg = if (hypot(east, north) < 0.2) null else norm(Math.toDegrees(atan2(east, north)) + decl)
        cameraElevationDeg = Math.toDegrees(asin((-rot[8].toDouble()).coerceIn(-1.0, 1.0))).toFloat()
    }

    private var declFor: Location? = null
    private var decl = 0f

    /** Magnetic declination at the last fix: computed once per fix, not on every sensor reading. */
    private fun declination(): Float {
        val l = location ?: return 0f
        if (l !== declFor) {
            declFor = l
            decl = GeomagneticField(l.latitude.toFloat(), l.longitude.toFloat(), l.altitude.toFloat(), System.currentTimeMillis()).declination
        }
        return decl
    }

    private fun norm(d: Double) = (((d % 360) + 360) % 360).toFloat()

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    companion object {
        /** Older fixes are not reported as the current position. */
        const val MAX_FIX_AGE_MS = 30_000L

        fun isFresh(fixElapsedNs: Long, nowElapsedNs: Long, maxAgeMs: Long): Boolean =
            fixElapsedNs > 0 && nowElapsedNs - fixElapsedNs in 0..maxAgeMs * 1_000_000
    }
}
