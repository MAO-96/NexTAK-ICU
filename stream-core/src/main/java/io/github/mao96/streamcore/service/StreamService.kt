package io.github.mao96.streamcore.service

import io.github.mao96.streamcore.select.Unreachable
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import io.github.mao96.streamcore.R
import io.github.mao96.streamcore.config.ProfileRepository
import io.github.mao96.streamcore.config.UrlBuilder
import io.github.mao96.streamcore.secure.TrustRepository
import io.github.mao96.streamcore.config.ServerProfile
import io.github.mao96.streamcore.diag.EventLog
import io.github.mao96.streamcore.cot.CotBroadcaster
import io.github.mao96.streamcore.cot.CotEvent
import io.github.mao96.streamcore.cot.TakPackage
import io.github.mao96.streamcore.cot.TakServerRepository
import io.github.mao96.streamcore.cot.TakServerSender
import io.github.mao96.streamcore.secure.CertImport
import io.github.mao96.streamcore.config.StreamName
import io.github.mao96.streamcore.relay.RelayRepository
import io.github.mao96.streamcore.relay.RelaySession
import io.github.mao96.streamcore.select.NetworkMonitor
import io.github.mao96.streamcore.select.NetworkState
import com.pedro.library.base.recording.RecordController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import java.io.File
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
    private var settings: StreamSettings? = null
    private var cot: CotBroadcaster? = null
    private var tak: TakServerSender? = null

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
        EventLog.init(this)
        monitor = NetworkMonitor(this)
        ensureChannel()
    }

    override fun onBind(intent: Intent): IBinder { super.onBind(intent); return binder }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> stopAll()
            ACTION_SWITCH_CAMERA -> session?.switchCamera()
            ACTION_TOGGLE_MUTE -> toggleMute()
            null -> {
                // Started with startForegroundService: Android kills the app unless startForeground
                // follows within seconds, even when what was asked for then fails (relay limit
                // reached, screen sharing cancelled). Go foreground now; drop it again if nothing
                // ended up running.
                if (foregroundTypes == 0) {
                    runCatching { ensureForeground() }.onFailure { EventLog.log("foreground start failed: ${it.javaClass.simpleName}") }
                    lifecycleScope.launch {
                        delay(IDLE_FOREGROUND_MS)
                        if (relays.isEmpty() && !isLive(_status.value) && !_recording.value) shutdown()
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    // ---- main stream ----

    /** What the current session was made from: settings, receiver, additional receiver, SRT passphrase. */
    private var preparedFrom: List<Any?>? = null

    private fun inputsFor(settings: StreamSettings): List<Any?> {
        val repo = ProfileRepository(this)
        return listOf(settings, repo.load(), repo.secondaryUrl, repo.srtPassphrase)
    }

    /** True when [prepare] with [settings] would make the same session as the current one. */
    fun isPreparedWith(settings: StreamSettings): Boolean = session != null && preparedFrom == inputsFor(settings)

    /** Creates the main session (preview possible) without connecting. */
    fun prepare(settings: StreamSettings): Boolean {
        val repo = ProfileRepository(this)
        // LAN output needs no server; the placeholder profile is never used to connect.
        val profile = repo.load() ?: settings.localOutput?.let { ServerProfile(device = "local", key = "") }
            ?: run { _status.value = StreamStatus(state = StreamStatus.State.NOT_CONFIGURED); return false }
        // A local recording lives in the session: keep it rather than cut it for a settings change.
        if (session?.isRecording == true) return true
        // Keep the chosen source: a settings change must not silently fall back to the camera.
        val oldInput = session?.input
        val keptScreen = if (oldInput == VideoInput.SCREEN) session?.takeProjection() else null
        session?.release()
        stopCot()
        this.settings = settings
        preparedFrom = inputsFor(settings)
        val s = StreamSession(this, lifecycleScope, profile, settings, repo.srtPassphrase, repo.secondaryUrl)
        session = s
        statusJob?.cancel()
        gapPolicy = GapRecordPolicy()
        statusJob = lifecycleScope.launch { s.status.collectLatest { st -> _status.value = st; onGapState(gapState(st)); publishLive(); refreshNotification() } }
        when {
            keptScreen != null -> runCatching { s.useScreen(keptScreen) }.onFailure { keptScreen.stop() }
            oldInput == VideoInput.USB -> s.useUsb()
        }
        return true
    }

    fun startStreaming() {
        val s = session ?: return
        ensureForeground()
        s.start(monitor.current())
        watchNetwork()
        startCot()
    }

    // ---- CoT to ATAK on the LAN ----

    private fun startCot() {
        val lanCall = settings?.cotCallsign?.takeIf { it.isNotBlank() }
        val takCall = settings?.takCallsign?.takeIf { it.isNotBlank() }
        if (lanCall == null && takCall == null) return
        val s = session ?: return
        s.position.start(HOLDER_COT)
        val uid = cotUid()
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
        fun report(call: String, videoUrl: String?): CotBroadcaster.Report? {
            val cur = session ?: return null
            val loc = cur.position.freshLocation()
            val fov = cur.cameraFovDeg()
            val bearing = cur.cameraBearingDeg()
            return CotBroadcaster.Report(
                uid = uid, callsign = call,
                position = loc?.let {
                    CotEvent.Position(
                        lat = it.latitude, lon = it.longitude,
                        hae = if (it.hasAltitude()) it.altitude else null,
                        accuracyM = if (it.hasAccuracy()) it.accuracy.toDouble() else null,
                        courseDeg = if (it.hasBearing()) it.bearing.toDouble() else null,
                        speedMps = if (it.hasSpeed()) it.speed.toDouble() else null,
                    )
                },
                sensor = if (fov != null && bearing != null) CotEvent.Sensor(bearing, fov.first, fov.second) else null,
                videoUrl = videoUrl,
                appVersion = version,
            )
        }
        val viewer = viewerUrl()
        // In LAN mode the video is the multicast itself; ATAK on the same Wi-Fi plays it directly.
        if (lanCall != null) cot = CotBroadcaster(this, lifecycleScope) { report(lanCall, settings?.localOutput?.url ?: viewer) }.also { it.start() }
        if (takCall != null) startTak { report(takCall, viewer) }
    }

    /** The address ATAK users get to watch this phone, or null when that is off. */
    private fun viewerUrl(): String? {
        val st = settings ?: return null
        if (!st.atakVideo) return null
        st.atakVideoUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val profile = ProfileRepository(this).load() ?: return null
        return UrlBuilder.viewer(profile, st.streamName)
    }

    // ---- CoT to a TAK Server (optional; needs an imported client certificate) ----

    private val _takState = MutableStateFlow<TakServerSender.State?>(null)
    /** Null when the TAK Server connection is off or not set up. */
    val takState: StateFlow<TakServerSender.State?> = _takState.asStateFlow()
    private var takStateJob: Job? = null

    private fun startTak(report: () -> CotBroadcaster.Report?) {
        val cfg = TakServerRepository(this).load() ?: return
        val identity = runCatching { TakPackage.identity(cfg.p12, cfg.password) }.getOrElse {
            _takState.value = TakServerSender.State.Failed(it.message ?: "certificate", 0); return
        }
        // The server's own CA (from its package or file) plus any CA added for the video server.
        val trust = CertImport.trustManager(cfg.trust + TrustRepository(this).load())
        tak = TakServerSender(lifecycleScope, cfg.host, cfg.port, identity.keyManagers, trust) {
            val r = report() ?: return@TakServerSender null
            val pos = r.position ?: return@TakServerSender null
            CotEvent.sa(
                uid = r.uid, callsign = r.callsign, position = pos, nowMs = System.currentTimeMillis(),
                staleSeconds = 30, batteryPercent = batteryPercent(), sensor = r.sensor, videoUrl = r.videoUrl, appVersion = r.appVersion,
            )
        }.also { t -> t.start(); takStateJob = lifecycleScope.launch { t.state.collect { _takState.value = it } } }
    }

    private fun batteryPercent(): Int? = getSystemService(android.os.BatteryManager::class.java)
        ?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }

    private fun stopCot() {
        cot?.stop(); cot = null
        tak?.stop(); tak = null
        takStateJob?.cancel(); takStateJob = null
        _takState.value = null
        session?.position?.stop(HOLDER_COT)
    }

    /** Stable per-install id so ATAK keeps one marker for this phone. */
    private fun cotUid(): String {
        val p = getSharedPreferences("streamcore", MODE_PRIVATE)
        return p.getString("cot_uid", null) ?: ("NexTAK-ICU-" + java.util.UUID.randomUUID().toString().take(8)).also {
            p.edit().putString("cot_uid", it).apply()
        }
    }

    /** Mutes or unmutes the microphone of the main stream; returns the new state. */
    fun toggleMute(): Boolean {
        val s = session ?: return false
        s.setMuted(!s.isMuted)
        refreshNotification()
        return s.isMuted
    }

    fun stopStreaming() {
        stopCot()
        session?.stop()
        if (relays.isEmpty() && !_recording.value) shutdown() else { ensureForeground(); refreshNotification() }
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

    // ---- local recording ----

    /**
     * How the host app files a recording and judges free space. Called from the service, possibly
     * long after the screen that started the recording is gone, so it must not hold an Activity.
     */
    interface RecordingStore {
        fun newFile(): File
        fun freeBytes(): Long
        /** True while a recording of [fileBytes] may keep growing with [freeBytes] left. */
        fun roomToKeep(fileBytes: Long, freeBytes: Long): Boolean
        /** Moves a finished recording to its final place (e.g. the gallery). Runs off the main thread. */
        fun keep(file: File): Boolean
    }

    enum class RecordingEvent { STARTED, SAVED, FAILED, STOPPED_FOR_SPACE, NO_SPACE, GAP_STARTED, GAP_SAVED }

    private val _recording = MutableStateFlow(false)
    /** True while the main session records locally. */
    val recording: StateFlow<Boolean> = _recording.asStateFlow()
    private val _recordingEvents = MutableSharedFlow<RecordingEvent>(extraBufferCapacity = 8)
    val recordingEvents: SharedFlow<RecordingEvent> = _recordingEvents.asSharedFlow()
    @Volatile private var recordingFile: File? = null
    @Volatile private var filingFile: File? = null

    /** True for a file the service is still writing or filing, so a leftover sweep skips it. */
    fun ownsRecordingFile(f: File): Boolean = f == recordingFile || f == filingFile
    private var spaceJob: Job? = null
    private var stoppedForSpace = false

    // Automatic recording while a live stream is cut off (see GapRecordPolicy).
    private var gapPolicy = GapRecordPolicy()
    private var gapFile: File? = null
    private var gapStopJob: Job? = null
    private var lastGapState: StreamStatus.State? = null

    /** On the LAN backup the main receiver still misses the footage, so for gap recording it counts as a drop. */
    private fun gapState(st: StreamStatus) =
        if (st.lanFallback && st.state == StreamStatus.State.STREAMING) StreamStatus.State.RECONNECTING else st.state

    private fun onGapState(state: StreamStatus.State) {
        if (state == lastGapState) return
        lastGapState = state
        when (gapPolicy.onState(state)) {
            GapRecordPolicy.Action.START -> {
                gapStopJob?.cancel(); gapStopJob = null
                if (settings?.gapRecording != true || _recording.value || recordingFile != null) return
                val store = recordingStoreFactory?.invoke(applicationContext) ?: return
                if (startRecording(store)) {
                    gapFile = recordingFile
                    EventLog.log("link lost: recording the gap locally")
                }
            }
            GapRecordPolicy.Action.STOP_SOON -> if (gapFile != null && gapStopJob == null) {
                gapStopJob = lifecycleScope.launch {
                    delay(GapRecordPolicy.OVERLAP_MS)
                    gapStopJob = null
                    if (gapFile != null) stopRecording()
                }
            }
            GapRecordPolicy.Action.STOP_NOW -> { gapStopJob?.cancel(); gapStopJob = null; if (gapFile != null) stopRecording() }
            GapRecordPolicy.Action.NONE -> {}
        }
    }

    /**
     * Records the main session locally, streaming or not. The service owns the recording: it keeps
     * the camera alive in the background, watches free space and files the result even when the
     * app's screen is closed.
     */
    fun startRecording(store: RecordingStore): Boolean {
        val s = session ?: return false
        if (s.isRecording) return true
        if (!store.roomToKeep(0, store.freeBytes())) { _recordingEvents.tryEmit(RecordingEvent.NO_SPACE); return false }
        ContextCompat.startForegroundService(this, Intent(this, StreamService::class.java))
        ensureForeground()
        val f = store.newFile()
        recordingFile = f
        stoppedForSpace = false
        if (!s.startRecording(f.path) { st -> lifecycleScope.launch { onRecordStatus(st, f, store) } }) {
            recordingFile = null
            f.delete()
            return false
        }
        spaceJob?.cancel()
        spaceJob = lifecycleScope.launch {
            while (recordingFile == f) {
                delay(10_000)
                if (recordingFile != f || !s.isRecording) break
                val free = withContext(Dispatchers.IO) { store.freeBytes() }
                if (!store.roomToKeep(f.length(), free)) { stoppedForSpace = true; s.stopRecording(); break }
            }
        }
        return true
    }

    fun stopRecording() { session?.stopRecording() }

    /** True while the current recording was started automatically for a dropped link. */
    val isGapRecording: Boolean get() = gapFile != null

    private suspend fun onRecordStatus(st: RecordController.Status, f: File, store: RecordingStore) {
        when (st) {
            RecordController.Status.STARTED, RecordController.Status.RECORDING -> if (!_recording.value && recordingFile == f) {
                _recording.value = true
                // Runs after startRecording returned, so gapFile is already set for an automatic one.
                _recordingEvents.tryEmit(if (gapFile == f) RecordingEvent.GAP_STARTED else RecordingEvent.STARTED)
                refreshNotification()
            }
            RecordController.Status.STOPPED -> {
                if (recordingFile != f) return
                recordingFile = null
                spaceJob?.cancel(); spaceJob = null
                _recording.value = false
                filingFile = f
                val ok = try { withContext(Dispatchers.IO) { store.keep(f) } } finally { filingFile = null }
                val gap = gapFile == f
                if (gap) { gapFile = null; gapStopJob?.cancel(); gapStopJob = null }
                val ev = if (!ok) RecordingEvent.FAILED else if (stoppedForSpace) RecordingEvent.STOPPED_FOR_SPACE
                    else if (gap) RecordingEvent.GAP_SAVED else RecordingEvent.SAVED
                EventLog.log("recording ${ev.name.lowercase()} (${f.length() / 1_048_576} MB)")
                _recordingEvents.tryEmit(ev)
                if (relays.isEmpty() && !isLive(_status.value)) shutdown() else refreshNotification()
            }
            else -> {}
        }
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
        val r = RelaySession(lifecycleScope, profile, name, entry.source, srtPassphrase = repo.srtPassphrase,
            srtLatencyMs = settings?.srtLatencyMs ?: 1000, trust = TrustRepository(this).trustManager(), rtspUdp = settings?.rtspUdp == true)
        relays[name] = r
        relayJobs[name] = lifecycleScope.launch {
            r.status.collectLatest { st -> _relayStatus.update { it + (name to st) }; publishLive(); refreshNotification() }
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
        if (relays.isEmpty() && !isLive(_status.value) && !_recording.value) shutdown() else refreshNotification()
    }

    // ---- lifecycle ----

    fun stopAll() {
        stopCot()
        relays.keys.toList().forEach { stopRelay(it) }
        session?.stop()
        session?.stopRecording()
        shutdown()
    }

    private val keepAwake by lazy { io.github.mao96.streamcore.power.KeepAwake(this) }

    private fun publishLive() {
        val live = isLive(_status.value) || relays.isNotEmpty()
        if (live != isAnyLive) { isAnyLive = live; liveListener?.invoke(applicationContext, live) }
        keepAwake.set(live)
    }

    private fun shutdown() {
        netJob?.cancel(); netJob = null
        isAnyLive = false; liveListener?.invoke(applicationContext, false)
        keepAwake.set(false)
        foregroundTypes = 0
        notifThrottle.reset()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        netJob?.cancel(); statusJob?.cancel()
        stopCot()
        relays.values.forEach { it.stop() }; relays.clear()
        session?.release(); session = null
        keepAwake.set(false)
        super.onDestroy()
    }

    private fun watchNetwork() {
        if (netJob?.isActive == true) return
        netJob = lifecycleScope.launch {
            monitor.changes().collectLatest { n ->
                // The TAK link rode the old network; start it over at once instead of waiting
                // for the dead-link check to notice.
                if (n.connected && network != null && network?.defaultNetworkId != n.defaultNetworkId) tak?.restart()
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
            // Android 14 refuses (crashes on) a camera or microphone type without that permission:
            // claim only what is granted, so a video-only stream or relays alone still start.
            if (granted(android.Manifest.permission.CAMERA)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            if (granted(android.Manifest.permission.RECORD_AUDIO)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            // Relays and LAN-only use still need some type; connectedDevice covers them.
            if (types == 0) types = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            if (relays.isNotEmpty() || foregroundTypes and ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE != 0) {
                types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            }
            if (withProjection || foregroundTypes and ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION != 0) {
                types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
            // Keeps GPS fixes coming with the screen off or the app in the background (overlay, CoT).
            // Only with the permission granted: Android refuses a location-type service without it.
            if (hasLocationPermission()) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        }
        // Android refuses some types from the background (e.g. location); keep streaming without them.
        val ok = runCatching { ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), types) }
        if (ok.isFailure && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && types and ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION != 0) {
            EventLog.log("foreground service without location: ${ok.exceptionOrNull()?.javaClass?.simpleName}")
            types = types and ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION.inv()
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), types)
        } else ok.getOrThrow()
        foregroundTypes = types
        notifThrottle.reset() // the content may differ from what was last posted
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun hasLocationPermission() =
        ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private val notifThrottle = NotificationThrottle()

    private fun refreshNotification() {
        if (foregroundTypes == 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return
        val st = _status.value
        val s = session
        // Everything the notification shows except the bitrate figure.
        val key = listOf(st.state, st.candidate?.protocol, st.muted, s?.input, s?.hasAudio, relays.size,
            _relayStatus.value.count { it.value.state == StreamStatus.State.STREAMING }, _recording.value).joinToString()
        if (!notifThrottle.shouldPost(key, "$key ${st.bitrateBps / 1000}", SystemClock.elapsedRealtime())) return
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        fun action(code: Int, action: String) = PendingIntent.getService(
            this, code, Intent(this, StreamService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = action(1, ACTION_STOP)
        val st = _status.value
        val main = when (st.state) {
            StreamStatus.State.STREAMING -> getString(R.string.sc_notif_streaming, st.candidate?.protocol?.name ?: "", st.bitrateBps / 1000)
            StreamStatus.State.RECONNECTING -> getString(R.string.sc_notif_reconnecting)
            StreamStatus.State.WAITING_FOR_NETWORK -> getString(when (st.unreachable) {
                Unreachable.NEEDS_LAN -> R.string.sc_notif_needs_lan
                Unreachable.NEEDS_VPN -> R.string.sc_notif_needs_vpn
                Unreachable.NEEDS_LAN_OR_VPN -> R.string.sc_notif_needs_lan_or_vpn
                Unreachable.CODEC -> R.string.sc_notif_codec
                Unreachable.LOCKED_PROTOCOL -> R.string.sc_notif_locked
                Unreachable.OTHER -> R.string.sc_notif_no_route
                Unreachable.OFFLINE, null -> R.string.sc_notif_no_network
            })
            StreamStatus.State.AUTH_FAILED -> getString(R.string.sc_notif_auth_failed)
            StreamStatus.State.CONNECTING -> getString(R.string.sc_notif_connecting)
            else -> null
        }
        val relayLive = _relayStatus.value.count { it.value.state == StreamStatus.State.STREAMING }
        val publicPlain = st.state != StreamStatus.State.IDLE && st.candidate?.let { !it.protocol.encrypted && it.hostKind == io.github.mao96.streamcore.select.HostKind.PUBLIC } == true
        val text = listOfNotNull(main, if (publicPlain) getString(R.string.sc_notif_unencrypted_public) else null, if (relays.isNotEmpty()) getString(R.string.sc_notif_relays, relayLive, relays.size) else null,
            if (_recording.value) getString(R.string.sc_notif_recording) else null)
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
            .apply {
                val s = session
                if (s != null && isLive(st)) {
                    if (s.input == VideoInput.CAMERA) addAction(0, getString(R.string.sc_notif_switch_camera), action(2, ACTION_SWITCH_CAMERA))
                    if (s.hasAudio) addAction(0, getString(if (st.muted) R.string.sc_notif_unmute else R.string.sc_notif_mute), action(3, ACTION_TOGGLE_MUTE))
                }
            }
            .build()
    }

    private fun ensureChannel() {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL_ID, getString(R.string.sc_channel_name), NotificationManager.IMPORTANCE_LOW))
    }

    companion object {
        const val ACTION_STOP = "io.github.mao96.streamcore.STOP"
        /** How long a foreground start may wait for streaming, a relay or a recording to begin. */
        const val IDLE_FOREGROUND_MS = 5_000L
        const val ACTION_SWITCH_CAMERA = "io.github.mao96.streamcore.SWITCH_CAMERA"
        const val ACTION_TOGGLE_MUTE = "io.github.mao96.streamcore.TOGGLE_MUTE"

        /** True while the main stream or any relay is live. */
        @Volatile var isAnyLive: Boolean = false
            private set

        /** Set by the host app to hear about live changes, e.g. to refresh a Quick Settings tile. */
        var liveListener: ((Context, Boolean) -> Unit)? = null
        private const val CHANNEL_ID = "stream"
        private const val NOTIFICATION_ID = 7001
        private const val HOLDER_COT = "cot"

        /** Set by the host app: opens its UI when the notification is tapped. */
        var contentIntentFactory: ((Context) -> PendingIntent)? = null

        /** Where automatic (dropped-link) recordings go; set by the host app. Null turns them off. */
        var recordingStoreFactory: ((Context) -> RecordingStore)? = null
    }
}
