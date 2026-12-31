package io.github.mao96.pushstreamer

import io.github.mao96.streamcore.select.HostKind
import io.github.mao96.streamcore.select.Unreachable
import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.media.projection.MediaProjectionManager
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.WindowManager
import android.view.ScaleGestureDetector
import android.view.SurfaceHolder
import android.view.View
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import io.github.mao96.pushstreamer.databinding.ActivityMainBinding
import io.github.mao96.pushstreamer.databinding.ItemSheetRowBinding
import io.github.mao96.pushstreamer.update.UpdateFlow
import io.github.mao96.streamcore.config.ProfileRepository
import io.github.mao96.streamcore.config.Protocol
import io.github.mao96.streamcore.service.StreamService
import io.github.mao96.streamcore.service.SecondaryStatus
import io.github.mao96.streamcore.service.StreamStatus
import io.github.mao96.streamcore.service.StreamStatus.State
import io.github.mao96.streamcore.service.VideoInput
import io.github.mao96.streamcore.cot.TakServerSender
import io.github.mao96.streamcore.service.VideoFilter
import com.google.android.material.bottomsheet.BottomSheetDialog
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.mao96.streamcore.config.RtspTransport
import androidx.annotation.ColorRes
import androidx.appcompat.content.res.AppCompatResources
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private lateinit var prefs: AppPrefs
    private var service: StreamService? = null
    private var statusJob: Job? = null
    private var tickJob: Job? = null
    private var surfaceReady = false
    private var torchOn = false
    private var zoom = 1f
    private var autoStartPending = false
    private var askedPermissions = false
    private var fallbackShownFor: String? = null

    private val permissions = buildList {
        add(Manifest.permission.CAMERA)
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        onPermissionResult()
    }

    private val screenLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data ?: return@registerForActivityResult
        if (r.resultCode != RESULT_OK) return@registerForActivityResult
        ContextCompat.startForegroundService(this, Intent(this, StreamService::class.java))
        // The consent screen can stop this activity, which unbinds the service: the answer then
        // arrives before the service is back. Keep it and apply it once bound.
        pendingScreen = data
        applyPendingScreen()
    }
    private var pendingScreen: Intent? = null

    private fun applyPendingScreen() {
        val data = pendingScreen ?: return
        val s = service ?: return
        if (s.currentSession == null) prepareIfIdle()
        pendingScreen = null
        if (s.useScreen(RESULT_OK, data)) {
            attachPreview()
            Snackbar.make(b.root, R.string.source_switched_screen, Snackbar.LENGTH_LONG).show()
        } else {
            Snackbar.make(b.root, R.string.source_screen_failed, Snackbar.LENGTH_LONG).show()
        }
        renderSourceButton()
        render(s.status.value)
    }

    private val locationPerm = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        service?.currentSession?.position?.restart()
    }
    private val boundJobs = mutableListOf<Job>()
    private var usbPending = false
    private var usbFellBackShown = false

    private val importLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { prepareIfIdle(force = true) }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val s = (binder as StreamService.LocalBinder).service
            service = s
            statusJob = lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) { s.status.collect { render(it) } }
            }
            prepareIfIdle()
            applyPendingScreen()
            maybeAutoStart()
            maybeUseUsb()
            if (!prefs.helpShown && (prefs.localMode || ProfileRepository(this@MainActivity).load() != null)) showHelp()
            boundJobs += lifecycleScope.launch { s.relayStatus.collect { renderRelays(it) } }
            boundJobs += lifecycleScope.launch { s.recording.collect { renderRecording(it) } }
            boundJobs += lifecycleScope.launch { s.recordingEvents.collect { onRecordingEvent(it) } }
            // Recordings the service could not file (it was killed mid-save) go to the gallery now.
            lifecycleScope.launch(Dispatchers.IO) { MediaSaver.recoverLeftovers(applicationContext, s::ownsRecordingFile) }
        }
        override fun onServiceDisconnected(name: ComponentName) { service = null }
    }

    private var systemBars = androidx.core.graphics.Insets.NONE
    private var compactHud = false

    /** Bottom bar in portrait, side rail in landscape (phones sideways, tablets). */
    private fun relayout() {
        val c = resources.configuration
        compactHud = HudLayout.apply(b, c.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE, c.screenWidthDp, c.screenHeightDp, systemBars)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        relayout()
        // Idle: a new session in the new shape (portrait or landscape stream). Live: the stream keeps
        // its shape so it does not drop; the picture stays upright with bars at the sides or top.
        service?.currentSession?.onDisplayRotated()
        if (service?.let { isLive(it.status.value) } == false) prepareIfIdle(force = true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        prefs = AppPrefs(this)

        ViewCompat.setOnApplyWindowInsetsListener(b.root) { _, insets ->
            systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            relayout()
            insets
        }
        relayout()
        // Keep the viewfinder frame clear of the status chips and the control bar or rail.
        b.root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> HudLayout.fitReticle(b) }

        b.preview.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(h: SurfaceHolder) {}
            override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hgt: Int) { surfaceReady = true; attachPreview() }
            override fun surfaceDestroyed(h: SurfaceHolder) { surfaceReady = false; service?.currentSession?.detachPreview() }
        })

        val scale = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                val s = service?.currentSession ?: return false
                val range = s.zoomRange() ?: return false
                zoom = (zoom * d.scaleFactor).coerceIn(range.lower, range.upper)
                s.setZoom(zoom)
                return true
            }
        })
        val taps = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent): Boolean = service?.currentSession?.tapToFocus(b.preview, e) ?: false
            override fun onLongPress(e: MotionEvent) {
                val locked = service?.currentSession?.toggleExposureLock() ?: return
                b.preview.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                Snackbar.make(b.root, if (locked) R.string.exposure_locked else R.string.exposure_unlocked, Snackbar.LENGTH_SHORT).show()
            }
        })
        b.preview.setOnTouchListener { v, e ->
            scale.onTouchEvent(e)
            if (!scale.isInProgress && e.pointerCount == 1) taps.onTouchEvent(e)
            if (e.action == MotionEvent.ACTION_UP) v.performClick()
            true
        }

        b.btnLive.setOnClickListener { v -> v.performHapticFeedback(HapticFeedbackConstants.CONFIRM); toggleLive() }
        b.btnFlip.setOnClickListener { service?.currentSession?.switchCamera(); prefs.frontCamera = !prefs.frontCamera; zoom = 1f }
        b.btnTools.setOnClickListener { showTools() }
        b.btnHelp.setOnClickListener { showHelp() }
        applyScreenLock(announce = false)
        b.btnRotate.setOnClickListener {
            prefs.screenLock = AppPrefs.ScreenLock.entries[(prefs.screenLock.ordinal + 1) % AppPrefs.ScreenLock.entries.size]
            applyScreenLock(announce = true)
        }
        b.btnSource.setOnClickListener { showSourcePicker() }
        b.btnPhoto.setOnClickListener { v -> v.performHapticFeedback(HapticFeedbackConstants.CONFIRM); takePhoto() }
        b.btnRecord.setOnClickListener { toggleRecord() }
        b.btnMute.setOnClickListener { service?.toggleMute() }
        val wake = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onDoubleTap(e: MotionEvent): Boolean { setDimmed(false); return true }
        })
        b.dimCover.setOnTouchListener { v, e -> wake.onTouchEvent(e); if (e.action == MotionEvent.ACTION_UP) v.performClick(); true }
        applyNight()
        autoStartPending = intent?.getBooleanExtra(EXTRA_AUTO_START, false) == true && savedInstanceState == null
        usbPending = intent?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED && savedInstanceState == null
        b.relayPill.setOnClickListener { startActivity(Intent(this, RelayActivity::class.java)) }
        b.btnSettings.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        b.statusPill.setOnClickListener { showDetails() }
        b.onboardScan.setOnClickListener { openImport() }
        b.onboardLan.setOnClickListener {
            prefs.localMode = true
            Snackbar.make(b.root, R.string.onboard_lan_done, Snackbar.LENGTH_LONG).show()
            prepareIfIdle(force = true)
        }

        if (savedInstanceState == null && !updateCheckedThisRun && prefs.autoCheckUpdates) {
            updateCheckedThisRun = true
            UpdateFlow(this, b.root).check(silent = true)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_AUTO_START, false)) { autoStartPending = true; maybeAutoStart() }
        if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) { usbPending = true; maybeUseUsb() }
        // From Settings → System: help and diagnostics live here, next to the status they describe.
        when (intent.getStringExtra(EXTRA_SHOW)) { SHOW_HELP -> showHelp(); SHOW_DIAGNOSTICS -> shareDiagnostics() }
    }

    /**
     * Opened because a USB camera or capture card was plugged in (the user picked this app in the
     * system prompt, which also grants USB access): switch the picture to it right away.
     */
    private fun maybeUseUsb() {
        if (!usbPending) return
        val session = service?.currentSession ?: return
        usbPending = false
        if (session.input == VideoInput.USB) return
        session.useUsb()
        renderSourceButton()
        Snackbar.make(b.root, R.string.usb_switched, Snackbar.LENGTH_LONG).show()
    }

    /** Started from the Quick Settings tile: go live as soon as the session is ready. */
    private fun maybeAutoStart() {
        if (!autoStartPending) return
        val s = service ?: return
        autoStartPending = false
        if (!isLive(s.status.value)) toggleLive()
    }

    private fun applyNight() {
        val on = prefs.nightMode
        b.nightTint.visibility = if (on) View.VISIBLE else View.GONE
        if (b.dimCover.visibility != View.VISIBLE) setBrightness(if (on) 0.08f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
    }

    private fun setDimmed(dim: Boolean) {
        b.dimCover.visibility = if (dim) View.VISIBLE else View.GONE
        if (dim) setBrightness(0.01f) else applyNight()
    }

    private fun setBrightness(v: Float) {
        window.attributes = window.attributes.also { it.screenBrightness = v }
    }

    override fun onStart() {
        super.onStart()
        bindService(Intent(this, StreamService::class.java), conn, BIND_AUTO_CREATE)
        // Ask by itself once per screen; after that only when the user taps Go live, so a refusal
        // does not bring the dialog back every time the app comes to the front.
        if (!hasCorePermissions() && !askedPermissions) { askedPermissions = true; permLauncher.launch(permissions) }
        tickJob = lifecycleScope.launch { while (true) { delay(1000); service?.status?.value?.let { render(it) } } }
    }

    override fun onResume() {
        super.onResume()
        prepareIfIdle(force = true) // pick up changed settings
    }

    override fun onStop() {
        tickJob?.cancel()
        statusJob?.cancel()
        boundJobs.forEach { it.cancel() }; boundJobs.clear()
        service?.currentSession?.detachPreview()
        unbindService(conn)
        service = null
        super.onStop()
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    /** Camera always; the microphone only while sound is on (video-only streams need no mic). */
    private fun hasCorePermissions() = granted(Manifest.permission.CAMERA) && (!prefs.audio || granted(Manifest.permission.RECORD_AUDIO))

    /**
     * After the permission dialog: say what is missing and offer the way out. A refused microphone
     * can be skipped by streaming without sound; a permission refused for good ("don't ask again")
     * can only be turned on in the system's app settings, where the dialog no longer appears.
     */
    private fun onPermissionResult() {
        if (hasCorePermissions()) { prepareIfIdle(); return }
        val cam = Manifest.permission.CAMERA
        if (granted(cam)) {
            Snackbar.make(b.root, R.string.perm_mic_denied, Snackbar.LENGTH_INDEFINITE)
                .setAction(R.string.perm_video_only) { prefs.audio = false; prepareIfIdle(force = true) }.show()
        } else if (!ActivityCompat.shouldShowRequestPermissionRationale(this, cam)) {
            Snackbar.make(b.root, R.string.perm_camera_blocked, Snackbar.LENGTH_INDEFINITE)
                .setAction(R.string.perm_open_settings) {
                    startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null)))
                }.show()
        } else {
            Snackbar.make(b.root, R.string.perm_needed, Snackbar.LENGTH_LONG).show()
        }
    }

    private fun isLive(st: StreamStatus?) = st != null && st.state !in setOf(State.IDLE, State.NOT_CONFIGURED, State.AUTH_FAILED)

    private fun prepareIfIdle(force: Boolean = false) {
        val s = service ?: return
        val configured = ProfileRepository(this).load() != null || prefs.localMode
        b.onboardCard.visibility = if (configured) View.GONE else View.VISIBLE
        b.reticle.visibility = if (configured) View.VISIBLE else View.GONE
        b.sideBar.visibility = b.reticle.visibility
        if (!configured || !hasCorePermissions()) return
        if (isLive(s.status.value)) { attachPreview(); applyOverlay(); return }
        // Coming back to this screen (also from the screen-capture consent) re-reads the settings,
        // but only a real change makes a new session: that would drop the chosen source.
        val wanted = prefs.toSettings(isPortraitNow())
        if (s.isPreparedWith(wanted)) { attachPreview(); return }
        if (force || s.currentSession == null) {
            s.prepare(wanted)
            torchOn = false; zoom = 1f
            applyOverlay()
            attachPreview()
        }
    }

    private fun attachPreview() {
        if (surfaceReady) service?.currentSession?.attachPreview(b.preview)
    }

    private fun toggleLive() {
        val s = service ?: return
        if (ProfileRepository(this).load() == null && !prefs.localMode) { openImport(); return }
        if (prefs.cot || prefs.takCot || prefs.klv) ensureLocationPermission()
        if (!hasCorePermissions()) { permLauncher.launch(permissions); return }
        if (isLive(s.status.value)) {
            s.stopStreaming()
            prepareIfIdle(force = true)
        } else {
            if (s.currentSession == null) prepareIfIdle(force = true)
            ContextCompat.startForegroundService(this, Intent(this, StreamService::class.java))
            s.startStreaming()
        }
    }

    private fun openImport() = importLauncher.launch(Intent(this, ImportActivity::class.java).putExtra(ImportActivity.EXTRA_SCAN_NOW, true))

    private fun render(st: StreamStatus) {
        val live = isLive(st)
        b.btnLive.isActivated = live
        if (live) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        b.btnMute.visibility = if (prefs.audio) View.VISIBLE else View.GONE
        if (st.usbFellBack != usbFellBackShown) { usbFellBackShown = st.usbFellBack; renderSourceButton() }
        b.btnMute.setIconResource(if (st.muted) R.drawable.ic_mic_off else R.drawable.ic_mic)
        b.btnMute.isChecked = st.muted
        b.btnMute.contentDescription = getString(if (st.muted) R.string.unmute else R.string.mute)
        if (!live && b.dimCover.visibility == View.VISIBLE) setDimmed(false)
        showFallbackOnce(st.videoSize)
        b.btnLive.contentDescription = getString(if (live) R.string.stop else R.string.start)
        b.lblLive.setText(if (live) R.string.stop else R.string.start)
        b.lblMute.setText(if (st.muted) R.string.unmute else R.string.mute)
        b.lblMute.isVisible = b.lblPhoto.isVisible && b.btnMute.isVisible
        b.destPill.visibility = if (live || st.state == State.NOT_CONFIGURED) View.GONE else View.VISIBLE
        if (!live) b.destPill.text = destination(st)

        val proto = st.candidate?.protocol
        val route = proto?.let { if (RtspTransport.useUdp(it, prefs.rtspUdp)) "${it.name}/UDP" else it.name }
            ?: if (st.lanFallback) getString(R.string.route_lan_backup) else if (st.localUrl != null) getString(R.string.route_lan) else ""
        b.statusPill.text = when (st.state) {
            State.IDLE -> getString(R.string.status_ready)
            State.NOT_CONFIGURED -> getString(R.string.status_not_configured)
            State.CONNECTING -> getString(R.string.status_connecting, route)
            // Time on air right after "Live": when the chip runs out of room it cuts the end, not the clock.
            State.STREAMING -> getString(R.string.status_streaming, route, mbps(st.bitrateBps)).let { it.substringBefore(" · ") + uptime(st) + " · " + it.substringAfter(" · ") } +
                (if (prefs.klv && (proto == Protocol.SRT || st.localUrl != null)) " · KLV" else "") + sourceTag() +
                if (st.muted) " · " + getString(R.string.muted) else ""
            State.RECONNECTING -> getString(R.string.status_reconnecting, ((st.retryInMs ?: 0) / 1000).toInt())
            // Mobile data has internet, yet a receiver known only by a LAN or VPN address is out of reach: say which.
            State.WAITING_FOR_NETWORK -> if (st.unreachable == Unreachable.LOCKED_PROTOCOL) getString(R.string.status_locked, prefs.lockedProtocol?.name ?: "") else getString(when (st.unreachable) {
                Unreachable.NEEDS_LAN -> R.string.status_needs_lan
                Unreachable.NEEDS_VPN -> R.string.status_needs_vpn
                Unreachable.NEEDS_LAN_OR_VPN -> R.string.status_needs_lan_or_vpn
                Unreachable.CODEC -> R.string.status_codec
                Unreachable.LOCKED_PROTOCOL -> R.string.status_locked
                Unreachable.OTHER -> R.string.status_no_route
                Unreachable.OFFLINE, null -> R.string.status_no_network
            })
            State.AUTH_FAILED -> getString(R.string.status_auth_failed)
            State.ERROR -> getString(if (st.lastError?.contains("encoder") == true) R.string.status_encoder_failed else R.string.status_error)
        }
        val color = when (st.health) {
            StreamStatus.Health.GOOD -> R.color.health_good
            StreamStatus.Health.DEGRADED -> R.color.health_degraded
            StreamStatus.Health.BAD -> R.color.health_bad
            StreamStatus.Health.IDLE -> R.color.health_idle
        }
        dot(b.statusPill, color)

        // Plain RTSP / RTMP over the internet: warned the whole time it is the route, live or reconnecting (Mao 2026-12-30).
        val publicPlain = st.state != State.IDLE && st.candidate?.let { !it.protocol.encrypted && it.hostKind == HostKind.PUBLIC } == true
        val warnings = buildList {
            if (publicPlain) add(getString(R.string.unencrypted_public))
            else if (live && (st.candidate?.showUnencryptedWarning == true || st.localUrl != null)) add(getString(R.string.unencrypted))
            if (st.thermalThrottled) add(getString(R.string.hot))
            if (live && st.lowBatteryThrottled) add(getString(R.string.low_battery))
            if (live && st.usbFellBack) add(getString(R.string.usb_fell_back))
            if (st.cameraBusy) add(getString(R.string.camera_busy))
            if (service?.isGapRecording == true) add(getString(R.string.gap_recording))
            if (!live && st.state == State.RECONNECTING) plainError(this@MainActivity, st.lastError)?.let { add(it) }
        }
        b.warningPill.visibility = if (warnings.isEmpty()) View.GONE else View.VISIBLE
        b.warningPill.text = warnings.joinToString(" · ")
        dot(b.warningPill, if (publicPlain) R.color.health_bad else R.color.health_degraded)

        val second = st.secondary
        b.secondPill.visibility = if (second == null) View.GONE else View.VISIBLE
        if (second != null) {
            b.secondPill.text = when (second.state) {
                SecondaryStatus.State.LIVE -> getString(R.string.second_pill_live, second.label.substringBefore(" ·"))
                SecondaryStatus.State.CONNECTING -> getString(R.string.second_pill_connecting)
                SecondaryStatus.State.RETRYING -> getString(R.string.second_pill_retrying)
                SecondaryStatus.State.AUTH_FAILED -> getString(R.string.second_pill_auth)
                SecondaryStatus.State.UNSUPPORTED -> getString(R.string.second_pill_codec)
            }
            dot(b.secondPill, when (second.state) {
                SecondaryStatus.State.LIVE -> R.color.health_good
                SecondaryStatus.State.AUTH_FAILED, SecondaryStatus.State.UNSUPPORTED -> R.color.health_bad
                else -> R.color.health_degraded
            })
        }

        if (st.state == State.AUTH_FAILED) b.statusPill.setOnClickListener { openImport() }
        else b.statusPill.setOnClickListener { showDetails() }
    }

    /** "Press start to send to: server (auto) · 720p30 · stream cam" — what will happen, before it happens. */
    private fun destination(st: StreamStatus): String {
        val where = when {
            prefs.txMode == AppPrefs.TxMode.LAN -> getString(R.string.dest_lan, prefs.localAddr)
            else -> ProfileRepository(this).load()?.customUrl?.let { u ->
                val uri = runCatching { java.net.URI(u) }.getOrNull()
                getString(R.string.dest_custom, uri?.scheme?.uppercase().orEmpty(), uri?.host.orEmpty())
            } ?: getString(R.string.dest_server, prefs.lockedProtocol?.name ?: getString(R.string.dest_auto))
        }.let { if (prefs.txMode == AppPrefs.TxMode.WAN_LAN) it + getString(R.string.dest_lan_backup) else it }
        val size = st.videoSize ?: "${prefs.quality.height}p${prefs.fps}"
        return getString(R.string.dest_line, where, size, prefs.streamName) + sourceTag()
    }

    /** Tells the user once when 4K or 60 fps had to be lowered on this phone. */
    private fun showFallbackOnce(actual: String?) {
        val wanted = "${prefs.quality.height}p${prefs.fps}"
        if (actual == null || actual == wanted || fallbackShownFor == wanted) return
        fallbackShownFor = wanted
        Snackbar.make(b.root, getString(R.string.quality_fallback, wanted, actual), Snackbar.LENGTH_LONG).show()
    }

    private fun applyOverlay() {
        val ov = prefs.overlay
        if (ov.enabled) ensureLocationPermission()
        // The callsign shown is the typed one, else the stream name; the phone's data is labelled once.
        service?.currentSession?.setOverlay(ov.copy(callsign = prefs.callsign, phoneLabel = getString(R.string.overlay_phone)))
        service?.currentSession?.setFilter(prefs.videoFilter)
    }

    private fun filterName(f: VideoFilter) = getString(when (f) {
        VideoFilter.NONE -> R.string.filter_none; VideoFilter.MONO -> R.string.filter_mono; VideoFilter.CLEAR -> R.string.filter_clear
        VideoFilter.BRIGHT -> R.string.filter_bright; VideoFilter.NIGHT_GREEN -> R.string.filter_night_green; VideoFilter.INVERTED -> R.string.filter_inverted
    })

    private fun showFilters() {
        val cur = prefs.videoFilter
        val hints = mapOf(
            VideoFilter.NONE to R.string.filter_none_hint,
            VideoFilter.MONO to R.string.filter_mono_hint, VideoFilter.CLEAR to R.string.filter_clear_hint, VideoFilter.BRIGHT to R.string.filter_bright_hint,
            VideoFilter.NIGHT_GREEN to R.string.filter_night_green_hint, VideoFilter.INVERTED to R.string.filter_inverted_hint,
        )
        showSheet(R.string.filter_title, VideoFilter.entries.map { f ->
            SheetOption(filterName(f), hints[f]?.let { getString(it) }, selected = f == cur) {
                prefs.videoFilter = f; service?.currentSession?.setFilter(f)
            }
        })
    }

    private fun ensureLocationPermission() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            locationPerm.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }

    private fun takePhoto() {
        val s = service?.currentSession ?: return
        val loc = s.position.freshLocation()
        s.takePhoto { bmp ->
            lifecycleScope.launch {
                val ok = withContext(Dispatchers.IO) { MediaSaver.savePhoto(this@MainActivity, bmp, loc) }
                Snackbar.make(b.root, if (ok) R.string.photo_saved else R.string.photo_failed, Snackbar.LENGTH_SHORT).show()
            }
        }
    }

    private fun toggleRecord() {
        val s = service ?: return
        if (s.recording.value) s.stopRecording() else s.startRecording(MediaSaver.store(applicationContext))
    }

    private fun renderRecording(on: Boolean) {
        b.btnRecord.iconTint = if (on) ColorStateList.valueOf(getColor(R.color.live_red)) else null
        b.lblRecord.setText(if (on) R.string.record_stop else R.string.record_short)
    }

    private fun onRecordingEvent(e: StreamService.RecordingEvent) {
        val (msg, long) = when (e) {
            StreamService.RecordingEvent.STARTED -> R.string.record_started to false
            StreamService.RecordingEvent.SAVED -> R.string.record_saved to false
            StreamService.RecordingEvent.FAILED -> R.string.record_failed to true
            StreamService.RecordingEvent.STOPPED_FOR_SPACE -> R.string.record_stopped_space to true
            StreamService.RecordingEvent.NO_SPACE -> R.string.record_no_space to true
            StreamService.RecordingEvent.GAP_STARTED -> R.string.gap_record_started to true
            StreamService.RecordingEvent.GAP_SAVED -> R.string.gap_record_saved to true
        }
        Snackbar.make(b.root, msg, if (long) Snackbar.LENGTH_LONG else Snackbar.LENGTH_SHORT).show()
    }

    /**
     * One row of a bottom-sheet menu: icon, title, plain-language hint, and on the right either
     * on/off ([on]) or "in use" ([selected]). Rows with a new [group] start under a small label.
     */
    private class SheetOption(
        val title: String, val hint: String? = null, val icon: Int = 0, val group: Int = 0,
        val selected: Boolean = false, val on: Boolean? = null, val enabled: Boolean = true, val action: () -> Unit,
    )

    private fun showSheet(title: Int, options: List<SheetOption>) {
        val sheet = BottomSheetDialog(this)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 16.dp, 0, 24.dp) }
        box.addView(TextView(this).apply {
            setText(title); setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
            setPadding(24.dp, 0, 24.dp, 4.dp)
        })
        var group = 0
        for (o in options) {
            if (o.group != 0 && o.group != group) {
                group = o.group
                box.addView((layoutInflater.inflate(R.layout.item_sheet_header, box, false) as TextView).apply { setText(o.group) })
            }
            val row = ItemSheetRowBinding.inflate(layoutInflater, box, false)
            row.title.text = o.title
            row.hint.text = o.hint; row.hint.visibility = if (o.hint == null) View.GONE else View.VISIBLE
            if (o.icon != 0) row.icon.setImageResource(o.icon) else row.icon.visibility = View.GONE
            val state = when {
                o.on != null -> getString(if (o.on) R.string.sum_on else R.string.sum_off)
                o.selected -> getString(R.string.state_selected)
                else -> null
            }
            row.state.text = state; row.state.visibility = if (state == null) View.GONE else View.VISIBLE
            row.state.setTextColor(if (o.on == true || o.selected) getColor(R.color.accent) else row.hint.currentTextColor)
            row.root.isEnabled = o.enabled; row.root.alpha = if (o.enabled) 1f else 0.4f
            row.root.setOnClickListener { sheet.dismiss(); o.action() }
            box.addView(row.root)
        }
        sheet.setContentView(ScrollView(this).apply { addView(box) })
        // Open fully (a phone held sideways would otherwise show only the top half of the list) and
        // keep the last row above the navigation bar.
        sheet.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        sheet.behavior.skipCollapsed = true
        sheet.setOnShowListener {
            val container = sheet.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet) ?: return@setOnShowListener
            val nav = ViewCompat.getRootWindowInsets(container)?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
            val missing = nav - container.paddingBottom
            if (missing > 0) box.setPadding(box.paddingLeft, box.paddingTop, box.paddingRight, box.paddingBottom + missing)
        }
        sheet.show()
    }

    private fun showSourcePicker() {
        val cur = service?.currentSession?.input ?: VideoInput.CAMERA
        val phone = R.string.grp_this_phone
        showSheet(R.string.source_title, listOf(
            SheetOption(getString(R.string.source_camera), getString(R.string.source_camera_hint), R.drawable.ic_camera, phone, cur == VideoInput.CAMERA) {
                service?.currentSession?.useCamera(); renderSourceButton(); attachPreview(); service?.let { render(it.status.value) }
            },
            SheetOption(getString(R.string.source_usb), getString(R.string.source_usb_hint), R.drawable.ic_usb, phone, cur == VideoInput.USB) {
                service?.currentSession?.useUsb(); renderSourceButton(); attachPreview(); service?.let { render(it.status.value) }
            },
            SheetOption(getString(R.string.source_screen), getString(R.string.source_screen_hint), R.drawable.ic_smartphone, phone, cur == VideoInput.SCREEN) {
                screenLauncher.launch(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
            },
        ) + otherDevices())
    }

    /** The two ways to bring in other cameras; offered from both the source and the tools menus. */
    private fun otherDevices() = listOf(
        SheetOption(getString(R.string.source_relay), getString(R.string.source_relay_hint), R.drawable.ic_set_lan, R.string.grp_devices) {
            startActivity(Intent(this, RelayActivity::class.java))
        },
        SheetOption(getString(R.string.source_guide), getString(R.string.source_guide_hint), R.drawable.ic_link, R.string.grp_devices) {
            startActivity(Intent(this, GuideActivity::class.java))
        },
    )

    private fun showTools() {
        val cam = (service?.currentSession?.input ?: VideoInput.CAMERA) == VideoInput.CAMERA
        val pic = R.string.grp_picture
        val help = R.string.grp_support
        showSheet(R.string.tools, listOf(
            SheetOption(getString(R.string.torch), getString(R.string.torch_hint), R.drawable.ic_torch, pic, on = torchOn, enabled = cam) {
                torchOn = !torchOn; service?.currentSession?.setTorch(torchOn)
            },
            SheetOption(getString(R.string.night_mode), getString(R.string.night_hint), R.drawable.ic_night, pic, on = prefs.nightMode) {
                prefs.nightMode = !prefs.nightMode; applyNight()
            },
            SheetOption(getString(R.string.dim_screen), getString(R.string.dim_tool_hint), R.drawable.ic_dim, pic) { setDimmed(true) },
            SheetOption(getString(R.string.filter_title), filterName(prefs.videoFilter), R.drawable.ic_filter, pic) { showFilters() },
        ) + otherDevices() + listOf(
            SheetOption(getString(R.string.help), getString(R.string.help_hint), R.drawable.ic_help, help) { showHelp() },
            SheetOption(getString(R.string.share_diagnostics), getString(R.string.share_diagnostics_hint), R.drawable.ic_share, help) { shareDiagnostics() },
        ))
    }

    /** Plain-language map of every control; shown once on first use and from the ? button. */
    private fun showHelp() {
        prefs.helpShown = true
        val items = listOf(
            R.drawable.ic_source to R.string.help_source, R.drawable.ic_flip to R.string.help_flip,
            0 to R.string.help_live, R.drawable.ic_tools to R.string.help_tools, R.drawable.ic_settings to R.string.help_settings,
            R.drawable.ic_camera to R.string.help_photo, R.drawable.ic_record to R.string.help_record, R.drawable.ic_mic to R.string.help_mute,
            R.drawable.ic_rotate_auto to R.string.help_rotate,
            0 to R.string.help_status, 0 to R.string.help_gestures,
        )
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24.dp, 8.dp, 24.dp, 0) }
        for ((icon, text) in items) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL; setPadding(0, 8.dp, 0, 8.dp) }
            row.addView(android.widget.ImageView(this).apply {
                if (icon != 0) setImageResource(icon) else setImageResource(R.drawable.ic_dot)
                layoutParams = LinearLayout.LayoutParams(28.dp, 28.dp).apply { marginEnd = 16.dp }
            })
            row.addView(TextView(this).apply { setText(text); setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium) })
            box.addView(row)
        }
        MaterialAlertDialogBuilder(this).setTitle(R.string.help_title)
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.help_ok, null).show()
    }

    /** " · 螢幕" when the picture is not the phone camera, so it is plain what is being sent. */
    private fun sourceTag() = when (service?.currentSession?.input) {
        VideoInput.SCREEN -> " · " + getString(R.string.tag_screen)
        VideoInput.USB -> " · " + getString(R.string.tag_usb)
        else -> ""
    }

    private fun isPortraitNow() = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT

    /** Auto → upright → sideways → auto. Only the screen turns; the stream's shape follows when idle. */
    private fun applyScreenLock(announce: Boolean) {
        val lock = prefs.screenLock
        requestedOrientation = when (lock) {
            AppPrefs.ScreenLock.AUTO -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_USER
            AppPrefs.ScreenLock.PORTRAIT -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
            AppPrefs.ScreenLock.LANDSCAPE -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
        }
        val (icon, label) = when (lock) {
            AppPrefs.ScreenLock.AUTO -> R.drawable.ic_rotate_auto to R.string.orient_auto
            AppPrefs.ScreenLock.PORTRAIT -> R.drawable.ic_rotate_portrait to R.string.orient_portrait
            AppPrefs.ScreenLock.LANDSCAPE -> R.drawable.ic_rotate_landscape to R.string.orient_landscape
        }
        b.btnRotate.setIconResource(icon)
        b.btnRotate.contentDescription = getString(R.string.orient_button, getString(label))
        androidx.appcompat.widget.TooltipCompat.setTooltipText(b.btnRotate, b.btnRotate.contentDescription)
        if (announce) {
            val live = service?.let { isLive(it.status.value) } == true
            Snackbar.make(b.root, getString(if (live) R.string.orient_set_live else R.string.orient_set, getString(label)), Snackbar.LENGTH_SHORT).show()
        }
    }

    private fun renderSourceButton() {
        val cam = (service?.currentSession?.input ?: VideoInput.CAMERA) == VideoInput.CAMERA
        b.btnFlip.isEnabled = cam
        b.btnFlip.alpha = if (cam) 1f else 0.4f; b.lblFlip.alpha = b.btnFlip.alpha
        if (!cam) torchOn = false
    }

    private fun renderRelays(map: Map<String, StreamStatus>) {
        val total = service?.runningRelays()?.size ?: 0
        b.relayPill.visibility = if (total == 0) View.GONE else View.VISIBLE
        val live = map.values.count { it.state == State.STREAMING }
        b.relayPill.text = getString(R.string.relay_pill, live, total)
        dot(b.relayPill, if (live == total) R.color.health_good else R.color.health_degraded)
    }

    /** Status chips stay dark glass; only a small leading dot carries the colour. */
    private fun dot(pill: TextView, @ColorRes color: Int) {
        val d = pill.compoundDrawablesRelative[0]
            ?: AppCompatResources.getDrawable(this, R.drawable.status_dot)!!.mutate()
                .also { pill.setCompoundDrawablesRelativeWithIntrinsicBounds(it, null, null, null) }
        d.setTint(getColor(color))
    }

    private fun showDetails() {
        val st = service?.status?.value ?: return
        val c = st.candidate
        val msg = buildString {
            if (c != null) appendLine(getString(R.string.detail_route, c.protocol.name, c.host))
            st.localUrl?.let { appendLine(getString(R.string.detail_route, getString(R.string.route_lan), it.removePrefix("udp://"))) }
            appendLine(getString(R.string.detail_bitrate, mbps(st.bitrateBps), mbps(st.targetBitrateBps.toLong())))
            listOfNotNull(st.videoSize, st.codecs).joinToString(" · ").takeIf { it.isNotEmpty() }?.let { appendLine(getString(R.string.detail_format, it)) }
            appendLine(getString(R.string.detail_congestion, st.congestionPercent, st.droppedVideoFrames))
            st.connectedSinceMs?.let { appendLine(getString(R.string.detail_uptime, fmtDuration(System.currentTimeMillis() - it))) }
            powerLine(st)?.let { appendLine(it) }
            if (st.state != State.STREAMING) st.lastError?.let { appendLine(getString(R.string.detail_reason, plainError(this@MainActivity, it) ?: it)) }
            st.secondary?.let { s2 -> appendLine(getString(R.string.detail_second, s2.label, s2.lastError?.let { " · " + (plainError(this@MainActivity, it) ?: it) }.orEmpty())) }
            service?.takState?.value?.let { t ->
                appendLine(getString(R.string.detail_tak, when (t) {
                    is TakServerSender.State.Connecting -> getString(R.string.tak_state_connecting)
                    is TakServerSender.State.Connected -> getString(R.string.tak_state_connected)
                    is TakServerSender.State.Failed -> getString(R.string.tak_state_failed, t.reason, t.retryInS)
                }))
            }
            appendLine()
            appendLine(getString(R.string.detail_log))
            if (st.log.isEmpty()) appendLine(getString(R.string.detail_none)) else st.log.takeLast(8).forEach { appendLine("• $it") }
        }
        MaterialAlertDialogBuilder(this).setTitle(R.string.detail_title).setMessage(msg).setPositiveButton(R.string.ok, null)
            .setNeutralButton(R.string.share_diagnostics) { _, _ -> shareDiagnostics() }.show()
    }

    /** "Battery 62% · charging · 38 °C", or null when the phone reports nothing. */
    private fun powerLine(st: StreamStatus): String? {
        val parts = listOfNotNull(
            st.batteryPercent?.let { getString(R.string.detail_battery, it) },
            getString(R.string.charging).takeIf { st.charging },
            st.batteryTempC?.let { "%.0f °C".format(it) },
        )
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /**
     * Shares a plain-text report for troubleshooting: versions, settings and recent failures.
     * Never includes stream keys or passwords (failures are already redacted when recorded).
     */
    private fun shareDiagnostics() {
        val st = service?.status?.value ?: StreamStatus()
        val text = buildString {
            appendLine("NexTAK ICU ${BuildConfig.VERSION_NAME}")
            appendLine("Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("state=${st.state} health=${st.health}")
            st.candidate?.let { appendLine("route=${it.protocol.name} ${it.host}") }
            if (st.localUrl != null) appendLine(if (st.lanFallback) "route=LAN udp (backup)" else "route=LAN udp")
            appendLine("mode=${prefs.txMode.name.lowercase()} protocol=${prefs.lockedProtocol?.name ?: "auto"} srtLatency=${prefs.srtLatencyMs}ms")
            appendLine("video=${st.videoSize ?: "${prefs.quality.height}p${prefs.fps}"} codecs=${st.codecs ?: "-"} audio=${prefs.audio}")
            appendLine("bitrate=${st.bitrateBps} target=${st.targetBitrateBps} congestion=%.0f%% dropped=${st.droppedVideoFrames}".format(st.congestionPercent))
            appendLine("thermal=${st.thermalThrottled} lowBattery=${st.lowBatteryThrottled} battery=${st.batteryPercent ?: "-"} charging=${st.charging} temp=${st.batteryTempC ?: "-"}")
            appendLine("relays=${service?.runningRelays()?.size ?: 0}")
            // Kept on the phone across Stop and restarts (keys redacted); includes crashes.
            val events = io.github.mao96.streamcore.diag.EventLog.tail(150)
            appendLine("events (UTC):")
            if (events.isEmpty()) appendLine("  (none)") else events.forEach { appendLine("  $it") }
        }
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "NexTAK ICU diagnostics")
            .putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(send, getString(R.string.share_diagnostics)))
    }

    private fun uptime(st: StreamStatus) = st.connectedSinceMs?.let { " · " + fmtDuration(System.currentTimeMillis() - it) } ?: ""

    private fun mbps(bps: Long) = if (bps >= 1_000_000) "%.1f Mbps".format(bps / 1e6) else "${bps / 1000} kbps"

    private fun fmtDuration(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    companion object {
        /** Set by the Quick Settings tile: start streaming right away. */
        const val EXTRA_AUTO_START = "auto_start"
        /** Set by Settings: open [SHOW_HELP] or share [SHOW_DIAGNOSTICS] on return. */
        const val EXTRA_SHOW = "show"
        const val SHOW_HELP = "help"
        const val SHOW_DIAGNOSTICS = "diagnostics"
        private var updateCheckedThisRun = false
    }

    private val Int.dp get() = (this * resources.displayMetrics.density).toInt()
}
