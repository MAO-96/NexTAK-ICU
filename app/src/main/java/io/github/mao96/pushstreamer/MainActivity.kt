package io.github.mao96.pushstreamer

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.media.projection.MediaProjectionManager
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
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import io.github.mao96.pushstreamer.databinding.ActivityMainBinding
import io.github.mao96.pushstreamer.update.UpdateFlow
import io.github.mao96.streamcore.config.ProfileRepository
import io.github.mao96.streamcore.service.StreamService
import io.github.mao96.streamcore.service.StreamStatus
import io.github.mao96.streamcore.service.StreamStatus.State
import io.github.mao96.streamcore.service.VideoInput
import com.google.android.material.bottomsheet.BottomSheetDialog
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import com.pedro.library.base.recording.RecordController
import java.io.File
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
    private var fallbackShownFor: String? = null

    private val permissions = buildList {
        add(Manifest.permission.CAMERA)
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasCorePermissions()) prepareIfIdle() else Snackbar.make(b.root, R.string.perm_needed, Snackbar.LENGTH_LONG).show()
    }

    private val screenLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val s = service ?: return@registerForActivityResult
        val data = r.data ?: return@registerForActivityResult
        ContextCompat.startForegroundService(this, Intent(this, StreamService::class.java))
        if (s.useScreen(r.resultCode, data)) { prefsInput = VideoInput.SCREEN; renderSourceButton() }
    }
    private var prefsInput = VideoInput.CAMERA

    private val locationPerm = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        service?.currentSession?.position?.restart()
    }
    private var recordingFile: File? = null

    private val importLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { prepareIfIdle(force = true) }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val s = (binder as StreamService.LocalBinder).service
            service = s
            statusJob = lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) { s.status.collect { render(it) } }
            }
            prepareIfIdle()
            maybeAutoStart()
            lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { s.relayStatus.collect { renderRelays(it) } } }
        }
        override fun onServiceDisconnected(name: ComponentName) { service = null }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        prefs = AppPrefs(this)

        ViewCompat.setOnApplyWindowInsetsListener(b.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            b.topBar.updatePadding(top = bars.top + 12.dp)
            b.bottomBar.updatePadding(bottom = bars.bottom + 28.dp)
            insets
        }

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
        b.btnTorch.setOnClickListener { torchOn = !torchOn; service?.currentSession?.setTorch(torchOn); b.btnTorch.isChecked = torchOn }
        b.btnSource.setOnClickListener { showSourcePicker() }
        b.btnPhoto.setOnClickListener { v -> v.performHapticFeedback(HapticFeedbackConstants.CONFIRM); takePhoto() }
        b.btnRecord.setOnClickListener { toggleRecord() }
        b.btnMute.setOnClickListener { service?.toggleMute() }
        b.btnNight.setOnClickListener { prefs.nightMode = !prefs.nightMode; applyNight() }
        b.btnDim.setOnClickListener { setDimmed(true) }
        val wake = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onDoubleTap(e: MotionEvent): Boolean { setDimmed(false); return true }
        })
        b.dimCover.setOnTouchListener { v, e -> wake.onTouchEvent(e); if (e.action == MotionEvent.ACTION_UP) v.performClick(); true }
        applyNight()
        autoStartPending = intent?.getBooleanExtra(EXTRA_AUTO_START, false) == true && savedInstanceState == null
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
        b.btnNight.isChecked = on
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
        if (!hasCorePermissions()) permLauncher.launch(permissions)
        tickJob = lifecycleScope.launch { while (true) { delay(1000); service?.status?.value?.let { render(it) } } }
    }

    override fun onResume() {
        super.onResume()
        prepareIfIdle(force = true) // pick up changed settings
    }

    override fun onStop() {
        tickJob?.cancel()
        statusJob?.cancel()
        service?.currentSession?.detachPreview()
        unbindService(conn)
        service = null
        super.onStop()
    }

    private fun hasCorePermissions() = listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        .all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }

    private fun isLive(st: StreamStatus?) = st != null && st.state !in setOf(State.IDLE, State.NOT_CONFIGURED, State.AUTH_FAILED)

    private fun prepareIfIdle(force: Boolean = false) {
        val s = service ?: return
        val configured = ProfileRepository(this).load() != null || prefs.localMode
        b.onboardCard.visibility = if (configured) View.GONE else View.VISIBLE
        if (!configured || !hasCorePermissions()) return
        if (isLive(s.status.value)) { attachPreview(); applyOverlay(); return }
        if (force || s.currentSession == null) {
            s.prepare(prefs.toSettings())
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
        if (prefs.cot) ensureLocationPermission()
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
        b.btnMute.setIconResource(if (st.muted) R.drawable.ic_mic_off else R.drawable.ic_mic)
        b.btnMute.isChecked = st.muted
        b.btnMute.contentDescription = getString(if (st.muted) R.string.unmute else R.string.mute)
        if (!live && b.dimCover.visibility == View.VISIBLE) setDimmed(false)
        showFallbackOnce(st.videoSize)
        b.btnLive.contentDescription = getString(if (live) R.string.stop else R.string.start)

        val route = st.candidate?.protocol?.name ?: if (st.localUrl != null) getString(R.string.route_lan) else ""
        b.statusPill.text = when (st.state) {
            State.IDLE -> getString(R.string.status_idle, st.videoSize ?: "${prefs.quality.height}p${prefs.fps}")
            State.NOT_CONFIGURED -> getString(R.string.status_not_configured)
            State.CONNECTING -> getString(R.string.status_connecting, route)
            State.STREAMING -> getString(R.string.status_streaming, route, mbps(st.bitrateBps)) + uptime(st) + if (st.muted) " · " + getString(R.string.muted) else ""
            State.RECONNECTING -> getString(R.string.status_reconnecting, ((st.retryInMs ?: 0) / 1000).toInt())
            State.WAITING_FOR_NETWORK -> getString(R.string.status_no_network)
            State.AUTH_FAILED -> getString(R.string.status_auth_failed)
            State.ERROR -> getString(R.string.status_error)
        }
        val color = when (st.health) {
            StreamStatus.Health.GOOD -> R.color.health_good
            StreamStatus.Health.DEGRADED -> R.color.health_degraded
            StreamStatus.Health.BAD -> R.color.health_bad
            StreamStatus.Health.IDLE -> R.color.health_idle
        }
        b.statusPill.backgroundTintList = ColorStateList.valueOf(getColor(color))

        val warnings = buildList {
            if (live && (st.candidate?.showUnencryptedWarning == true || st.localUrl != null)) add(getString(R.string.unencrypted))
            if (st.thermalThrottled) add(getString(R.string.hot))
        }
        b.warningPill.visibility = if (warnings.isEmpty()) View.GONE else View.VISIBLE
        b.warningPill.text = warnings.joinToString(" · ")
        b.warningPill.backgroundTintList = ColorStateList.valueOf(getColor(R.color.health_degraded))

        if (st.state == State.AUTH_FAILED) b.statusPill.setOnClickListener { openImport() }
        else b.statusPill.setOnClickListener { showDetails() }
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
        service?.currentSession?.setOverlay(ov)
    }

    private fun ensureLocationPermission() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            locationPerm.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }

    private fun takePhoto() {
        val s = service?.currentSession ?: return
        val loc = s.position.location
        s.takePhoto { bmp ->
            lifecycleScope.launch {
                val ok = withContext(Dispatchers.IO) { MediaSaver.savePhoto(this@MainActivity, bmp, loc) }
                Snackbar.make(b.root, if (ok) R.string.photo_saved else R.string.photo_failed, Snackbar.LENGTH_SHORT).show()
            }
        }
    }

    private fun toggleRecord() {
        val s = service?.currentSession ?: return
        if (s.isRecording) { s.stopRecording(); return }
        val f = MediaSaver.newRecordingFile(this)
        recordingFile = f
        s.startRecording(f.path) { st ->
            runOnUiThread {
                when (st) {
                    RecordController.Status.STARTED, RecordController.Status.RECORDING -> {
                        b.btnRecord.iconTint = ColorStateList.valueOf(getColor(R.color.live_red))
                    }
                    RecordController.Status.STOPPED -> {
                        b.btnRecord.iconTint = null
                        val file = recordingFile ?: return@runOnUiThread
                        recordingFile = null
                        lifecycleScope.launch {
                            val ok = withContext(Dispatchers.IO) { MediaSaver.moveRecordingToGallery(this@MainActivity, file) }
                            Snackbar.make(b.root, if (ok) R.string.record_saved else R.string.record_failed, Snackbar.LENGTH_SHORT).show()
                        }
                    }
                    else -> {}
                }
            }
        }
        Snackbar.make(b.root, R.string.record_started, Snackbar.LENGTH_SHORT).show()
    }

    private fun showSourcePicker() {
        val sheet = BottomSheetDialog(this)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24.dp, 16.dp, 24.dp, 32.dp) }
        box.addView(TextView(this).apply { setText(R.string.source_title); setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium); setPadding(0, 0, 0, 12.dp) })
        fun option(title: Int, hint: Int?, selected: Boolean, action: () -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; minimumHeight = 64.dp; setPadding(8.dp, 12.dp, 8.dp, 12.dp)
                isClickable = true; background = getDrawable(android.R.drawable.list_selector_background)
                setOnClickListener { sheet.dismiss(); action() }
            }
            row.addView(TextView(this).apply { text = (if (selected) "● " else "") + getString(title); setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyLarge) })
            hint?.let { row.addView(TextView(this).apply { setText(it); setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall) }) }
            box.addView(row)
        }
        val cur = service?.currentSession?.input ?: VideoInput.CAMERA
        option(R.string.source_camera, null, cur == VideoInput.CAMERA) { service?.currentSession?.useCamera(); renderSourceButton() }
        option(R.string.source_usb, R.string.source_usb_hint, cur == VideoInput.USB) { service?.currentSession?.useUsb(); renderSourceButton() }
        option(R.string.source_screen, R.string.source_screen_hint, cur == VideoInput.SCREEN) {
            screenLauncher.launch(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
        }
        option(R.string.source_relay, R.string.source_relay_hint, false) { startActivity(Intent(this, RelayActivity::class.java)) }
        option(R.string.source_guide, R.string.source_guide_hint, false) { startActivity(Intent(this, GuideActivity::class.java)) }
        sheet.setContentView(box)
        sheet.show()
    }

    private fun renderSourceButton() {
        val cam = (service?.currentSession?.input ?: VideoInput.CAMERA) == VideoInput.CAMERA
        b.btnFlip.isEnabled = cam; b.btnTorch.isEnabled = cam
    }

    private fun renderRelays(map: Map<String, StreamStatus>) {
        val total = service?.runningRelays()?.size ?: 0
        b.relayPill.visibility = if (total == 0) View.GONE else View.VISIBLE
        val live = map.values.count { it.state == State.STREAMING }
        b.relayPill.text = getString(R.string.relay_pill, live, total)
        b.relayPill.backgroundTintList = ColorStateList.valueOf(getColor(if (live == total) R.color.health_good else R.color.health_degraded))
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
            appendLine()
            appendLine(getString(R.string.detail_log))
            if (st.log.isEmpty()) appendLine(getString(R.string.detail_none)) else st.log.takeLast(8).forEach { appendLine("• $it") }
        }
        MaterialAlertDialogBuilder(this).setTitle(R.string.detail_title).setMessage(msg).setPositiveButton(R.string.ok, null).show()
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
        private var updateCheckedThisRun = false
    }

    private val Int.dp get() = (this * resources.displayMetrics.density).toInt()
}
