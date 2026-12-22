package io.github.mao96.streamcore.power

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager

/**
 * Holds the CPU and Wi‑Fi awake while anything is live, so a long stream with the screen off is
 * not throttled by Doze or Wi‑Fi power saving. Released as soon as nothing is live.
 */
class KeepAwake(context: Context) {
    private val app = context.applicationContext
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    val isHeld: Boolean get() = wake?.isHeld == true

    @SuppressLint("WakelockTimeout") // held exactly while streaming; released in set(false)
    @Synchronized
    fun set(on: Boolean) {
        if (on == isHeld) return
        if (on) {
            wake = app.getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NexTAKICU:stream")
                ?.apply { setReferenceCounted(false); acquire() }
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifi = runCatching {
                app.getSystemService(WifiManager::class.java)?.createWifiLock(mode, "NexTAKICU:stream")
                    ?.apply { setReferenceCounted(false); acquire() }
            }.getOrNull()
        } else {
            runCatching { wake?.release() }; wake = null
            runCatching { wifi?.release() }; wifi = null
        }
    }
}
