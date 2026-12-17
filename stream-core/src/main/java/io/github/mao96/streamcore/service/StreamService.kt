package io.github.mao96.streamcore.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import io.github.mao96.streamcore.R
import io.github.mao96.streamcore.config.ProfileRepository
import io.github.mao96.streamcore.select.NetworkMonitor
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Foreground service that owns the camera stream, so it keeps running with the screen off
 * or another app in front. Bind to get [LocalBinder] for preview and controls.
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

    private val _status = MutableStateFlow(StreamStatus())
    val status: StateFlow<StreamStatus> = _status.asStateFlow()

    val currentSession: StreamSession? get() = session

    override fun onCreate() {
        super.onCreate()
        monitor = NetworkMonitor(this)
        ensureChannel()
    }

    override fun onBind(intent: Intent): IBinder { super.onBind(intent); return binder }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> stopStreaming()
        }
        return START_NOT_STICKY
    }

    /** Creates the camera session (preview possible) without connecting. */
    fun prepare(settings: StreamSettings): Boolean {
        val repo = ProfileRepository(this)
        val profile = repo.load() ?: run {
            _status.value = StreamStatus(state = StreamStatus.State.NOT_CONFIGURED); return false
        }
        session?.release()
        val s = StreamSession(this, lifecycleScope, profile, settings, repo.srtPassphrase)
        session = s
        statusJob?.cancel()
        statusJob = lifecycleScope.launch { s.status.collectLatest { st -> _status.value = st; updateNotification(st) } }
        return true
    }

    fun startStreaming() {
        val s = session ?: return
        goForeground(_status.value)
        s.start(monitor.current())
        netJob?.cancel()
        netJob = lifecycleScope.launch { monitor.changes().collectLatest { s.onNetworkChanged(it) } }
    }

    fun stopStreaming() {
        netJob?.cancel()
        session?.stop()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        netJob?.cancel(); statusJob?.cancel()
        session?.release(); session = null
        super.onDestroy()
    }

    // ---- notification ----

    private fun goForeground(st: StreamStatus) {
        val types = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(st), types)
    }

    private fun updateNotification(st: StreamStatus) {
        if (st.state == StreamStatus.State.IDLE) return
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(st))
    }

    private fun buildNotification(st: StreamStatus): Notification {
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, StreamService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = when (st.state) {
            StreamStatus.State.STREAMING -> getString(R.string.sc_notif_streaming, st.candidate?.protocol?.name ?: "", st.bitrateBps / 1000)
            StreamStatus.State.CONNECTING -> getString(R.string.sc_notif_connecting)
            StreamStatus.State.RECONNECTING -> getString(R.string.sc_notif_reconnecting)
            StreamStatus.State.WAITING_FOR_NETWORK -> getString(R.string.sc_notif_no_network)
            StreamStatus.State.AUTH_FAILED -> getString(R.string.sc_notif_auth_failed)
            else -> getString(R.string.sc_notif_connecting)
        }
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
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, getString(R.string.sc_channel_name), NotificationManager.IMPORTANCE_LOW))
    }

    companion object {
        const val ACTION_STOP = "io.github.mao96.streamcore.STOP"
        private const val CHANNEL_ID = "stream"
        private const val NOTIFICATION_ID = 7001

        /** Set by the host app: opens its UI when the notification is tapped. */
        var contentIntentFactory: ((Context) -> PendingIntent)? = null
    }
}
