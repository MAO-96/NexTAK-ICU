package io.github.mao96.streamcore.geo

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import androidx.core.content.ContextCompat

/** Latest GPS fix and compass heading, without Google Play services. */
class PositionTracker(context: Context) : LocationListener, SensorEventListener {
    private val ctx = context.applicationContext
    private val lm = ctx.getSystemService(LocationManager::class.java)
    private val sm = ctx.getSystemService(SensorManager::class.java)

    @Volatile var location: Location? = null; private set
    /** Degrees 0–360 from magnetic north, or null without a rotation sensor. */
    @Volatile var headingDeg: Float? = null; private set

    private val rot = FloatArray(9)
    private val orient = FloatArray(3)
    private var running = false

    fun hasPermission() = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun start() {
        if (running) return
        running = true
        if (hasPermission()) {
            for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                if (lm.isProviderEnabled(p)) {
                    lm.getLastKnownLocation(p)?.let { if (location == null) location = it }
                    lm.requestLocationUpdates(p, 1000L, 1f, this, Looper.getMainLooper())
                }
            }
        }
        sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    fun stop() {
        if (!running) return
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
        headingDeg = ((Math.toDegrees(orient[0].toDouble()) + 360) % 360).toFloat()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
