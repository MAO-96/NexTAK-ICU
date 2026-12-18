package io.github.mao96.streamcore.cot

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.MulticastSocket

/**
 * Sends a CoT position report to the ATAK situational-awareness multicast group on the local
 * network every few seconds, so ATAK users nearby see the camera operator, the camera's field of
 * view and (for LAN video) the video link. No server needed. Unencrypted: LAN only, TTL 1.
 */
class CotBroadcaster(
    context: Context,
    private val scope: CoroutineScope,
    private val snapshot: () -> Report?,
) {
    /** One report; null position means no fix yet, so nothing is sent. */
    data class Report(
        val uid: String,
        val callsign: String,
        val position: CotEvent.Position?,
        val sensor: CotEvent.Sensor?,
        val videoUrl: String?,
        val appVersion: String,
    )

    private val ctx = context.applicationContext
    private var job: Job? = null

    val isRunning: Boolean get() = job?.isActive == true

    fun start() {
        if (isRunning) return
        job = scope.launch(Dispatchers.IO) {
            val socket = MulticastSocket().apply { timeToLive = 1 }
            bindToLocalNetwork(socket)
            val group = InetAddress.getByName(GROUP)
            try {
                while (isActive) {
                    snapshot()?.let { r ->
                        val pos = r.position ?: return@let
                        val xml = CotEvent.sa(
                            uid = r.uid, callsign = r.callsign, position = pos, nowMs = System.currentTimeMillis(),
                            staleSeconds = STALE_S, batteryPercent = battery(), sensor = r.sensor, videoUrl = r.videoUrl,
                            appVersion = r.appVersion,
                        ).toByteArray()
                        runCatching { socket.send(DatagramPacket(xml, xml.size, group, PORT)) }
                    }
                    delay(INTERVAL_MS)
                }
            } finally {
                socket.close()
            }
        }
    }

    fun stop() { job?.cancel(); job = null }

    /** Prefer Wi-Fi or Ethernet so reports reach the LAN even when mobile data is the default. */
    private fun bindToLocalNetwork(socket: MulticastSocket) {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return
        @Suppress("DEPRECATION")
        val lan = cm.allNetworks.firstOrNull { n ->
            cm.getNetworkCapabilities(n)?.let {
                it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            } == true
        } ?: return
        runCatching { lan.bindSocket(socket) }
    }

    private fun battery(): Int? = ctx.getSystemService(BatteryManager::class.java)
        ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }

    companion object {
        /** ATAK's default situational-awareness multicast group and port. */
        const val GROUP = "239.2.3.1"
        const val PORT = 6969
        private const val INTERVAL_MS = 5_000L
        private const val STALE_S = 30
    }
}
