package io.github.mao96.streamcore.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import io.github.mao96.streamcore.R
import io.github.mao96.streamcore.config.ProfileRepository
import io.github.mao96.streamcore.config.StreamName
import io.github.mao96.streamcore.relay.RelayRepository
import io.github.mao96.streamcore.relay.RelaySession
import io.github.mao96.streamcore.select.NetworkMonitor
import io.github.mao96.streamcore.select.NetworkState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Foreground service that owns every outgoing stream, so streaming continues with the screen
 * off or another app in front:
 *  - one encoded stream (camera, USB device or screen), and
 *  - up to [StreamName.MAX_STREAMS_PER_DEVICE] − 1 relays of network sources.
 *
 * The host app sets [contentIntentFactory] so tapping the notification opens its own UI.
 */
class StreamService : LifecycleService() {

    inner class LocalBinder : Binder() { val service: StreamService get() = this@StreamService }

    private val binder = LocalBinder()
    private lateinit var monitor: NetworkMonitor
    private var session: StreamSession? = null
    private var statusJob: Job? = null
    private var netJob: Job? = null
    private var network: NetworkState? = null
    private var foregroundTypes = 0

    private val _status = MutableStateFlow(StreamStatus())
    /** Status of the main (camera / USB / screen) stream. */
    val status: StateFlow<StreamStatus> = _status.asStateFlow()

    private val relays = linkedMapOf<String, RelaySession>()
    private val relayJobs = mutableMapOf<String, Job>()
    private val _relayStatus = MutableStateFlow<Map<String, StreamStatus>>(emptyMap())
    /** Status of each running relay, by stream name. */
    val relayStatus: StateFlow<Map<String, StreamStatus>> = _relayStatus.asStateFlow()

    val currentSession: StreamSession? get() = session

    override fun onCreate() {
        super.onCreate()
        monitor = NetworkMonitor(this)
        ensureChannel()
    }

    override fun onBind(intent: Intent): IBinder { super.onBind(intent); return binder }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) stopAll()
        return START_NOT_STICKY
    }

    // ---- main stream ----

    /** Creates the main session (preview possible) without connecting. */
    fun prepare(settings: StreamSettings): Boolean {
        val repo = ProfileRepository(this)
        val profile = repo.load() ?: run { _status.value = StreamStatus(state = StreamStatus.State.NOT_CONFIGURED); return false }
        session?.release()
        val s = StreamSession(this, lifecycleScope, profile, settings, repo.srtPassphrase)
        session = s
        statusJob?.cancel()
        statusJob = lifecycleScope.launch { s.status.collectLatest { st -> _status.value = st; refreshNotification() } }
        return true
    }

    fun startStreaming() {
        val s = session ?: return
        ensureForeground()
        s.start(monitor.current())
        watchNetwork()
    }

    fun stopStreaming() {
        session?.stop()
        if (relays.isEmpty()) shutdown() else { ensureForeground(); refreshNotification() }
    }

    /**
     * Switches the main stream to screen capture. Call with the result of
     * MediaProjectionManager.createScreenCaptureIntent(); the service must be started first.
     */
    fun useScreen(resultCode: Int, data: Intent): Boolean {
        val s = session ?: return false
        if (resultCode != Activity.RESULT_OK) return false
        ensureForeground(withProjection = true) // Android 14+: FGS type must be set before getMediaProjection
        val mp = getSystemService(MediaProjectionManager::class.java).getMediaProjection(resultCode, data) ?: return false
        s.useScreen(mp)
        return true
    }

    // ---- relays ----

    fun runningRelays(): Set<String> = relays.keys

    /** Starts relaying a saved source. Returns false when the per-device stream limit is reached. */
    fun startRelay(name: String): Boolean {
        if (relays.containsKey(name)) return true
        val used = relays.size + if (session?.let { isLive(_status.value) } == true) 1 else 0
        if (used >= StreamName.MAX_STREAMS_PER_DEVICE) return false
        val repo = ProfileRepository(this)
        val profile = repo.load() ?: return false
        val entry = RelayRepository(this).list().firstOrNull { it.name == name } ?: return false
        val r = RelaySession(lifecycleScope, profile, name, entry.source, srtPassphrase = repo.srtPassphrase)
        relays[name] = r
        relayJobs[name] = lifecycleScope.launch {
            r.status.collectLatest { st -> _relayStatus.update { it + (name to st) }; refreshNotification() }
        }
        ensureForeground()
        r.start(monitor.current())
        watchNetwork()
        return true
    }

    fun stopRelay(name: String) {
        relays.remove(name)?.stop()
        relayJobs.remove(name)?.cancel()
        _relayStatus.update { it - name }
        if (relays.isEmpty() && !isLive(_status.value)) shutdown() else refreshNotification()
    }

    // ---- lifecycle ----

    fun stopAll() {
        relays.keys.toList().forEach { stopRelay(it) }
        session?.stop()
        shutdown()
    }

    private fun shutdown() {
        netJob?.cancel(); netJob = null
        foregroundTypes = 0
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        netJob?.cancel(); statusJob?.cancel()
        relays.values.forEach { it.stop() }; relays.clear()
        session?.release(); session = null
        super.onDestroy()
    }

    private fun watchNetwork() {
        if (netJob?.isActive == true) return
        netJob = lifecycleScope.launch {
            monitor.changes().collectLatest { n ->
                network = n
                session?.onNetworkChanged(n)
                relays.values.forEach { it.onNetworkChanged(n) }
            }
        }
    }

    private fun isLive(st: StreamStatus) = st.state !in setOf(StreamStatus.State.IDLE, StreamStatus.State.NOT_CONFIGURED, StreamStatus.State.AUTH_FAILED)

    // ---- notification ----

    private fun ensureForeground(withProjection: Boolean = false) {
        var types = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            types = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            if (relays.isNotEmpty() || foregroundTypes and ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE != 0) {
                types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            }
            if (withProjection || foregroundTypes and ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION != 0) {
                types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
        }
        foregroundTypes = types
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), types)
    }

    private fun refreshNotification() {
        if (foregroundTypes == 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, StreamService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val st = _status.value
        val main = when (st.state) {
            StreamStatus.State.STREAMING -> getString(R.string.sc_notif_streaming, st.candidate?.protocol?.name ?: "", st.bitrateBps / 1000)
            StreamStatus.State.RECONNECTING -> getString(R.string.sc_notif_reconnecting)
            StreamStatus.State.WAITING_FOR_NETWORK -> getString(R.string.sc_notif_no_network)
            StreamStatus.State.AUTH_FAILED -> getString(R.string.sc_notif_auth_failed)
            StreamStatus.State.CONNECTING -> getString(R.string.sc_notif_connecting)
            else -> null
        }
        val relayLive = _relayStatus.value.count { it.value.state == StreamStatus.State.STREAMING }
        val text = listOfNotNull(main, if (relays.isNotEmpty()) getString(R.string.sc_notif_relays, relayLive, relays.size) else null)
            .joinToString(" · ").ifEmpty { getString(R.string.sc_notif_connecting) }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.sc_ic_stream)
            .setContentTitle(getString(R.string.sc_notif_title))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(contentIntentFactory?.invoke(this))
            .addAction(0, getString(R.string.sc_notif_stop), stopIntent)
            .build()
    }

    private fun ensureChannel() {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL_ID, getString(R.string.sc_channel_name), NotificationManager.IMPORTANCE_LOW))
    }

    companion object {
        const val ACTION_STOP = "io.github.mao96.streamcore.STOP"
        private const val CHANNEL_ID = "stream"
        private const val NOTIFICATION_ID = 7001

        /** Set by the host app: opens its UI when the notification is tapped. */
        var contentIntentFactory: ((Context) -> PendingIntent)? = null
    }
}
