package io.github.mao96.pushstreamer

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.view.HapticFeedbackConstants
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
import kotlinx.coroutines.Job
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

    private val permissions = buildList {
        add(Manifest.permission.CAMERA)
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasCorePermissions()) prepareIfIdle() else Snackbar.make(b.root, R.string.perm_needed, Snackbar.LENGTH_LONG).show()
    }

    private val importLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { prepareIfIdle(force = true) }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val s = (binder as StreamService.LocalBinder).service
            service = s
            statusJob = lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) { s.status.collect { render(it) } }
            }
            prepareIfIdle()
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
        b.preview.setOnTouchListener { v, e -> scale.onTouchEvent(e); if (e.action == android.view.MotionEvent.ACTION_UP) v.performClick(); true }

        b.btnLive.setOnClickListener { v -> v.performHapticFeedback(HapticFeedbackConstants.CONFIRM); toggleLive() }
        b.btnFlip.setOnClickListener { service?.currentSession?.switchCamera(); prefs.frontCamera = !prefs.frontCamera; zoom = 1f }
        b.btnTorch.setOnClickListener { torchOn = !torchOn; service?.currentSession?.setTorch(torchOn); b.btnTorch.isChecked = torchOn }
        b.btnSettings.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        b.statusPill.setOnClickListener { showDetails() }
        b.onboardScan.setOnClickListener { openImport() }

        if (savedInstanceState == null && !updateCheckedThisRun && prefs.autoCheckUpdates) {
            updateCheckedThisRun = true
            UpdateFlow(this, b.root).check(silent = true)
        }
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
        val configured = ProfileRepository(this).load() != null
        b.onboardCard.visibility = if (configured) View.GONE else View.VISIBLE
        if (!configured || !hasCorePermissions()) return
        if (isLive(s.status.value)) { attachPreview(); return }
        if (force || s.currentSession == null) {
            s.prepare(prefs.toSettings())
            torchOn = false; zoom = 1f
            attachPreview()
        }
    }

    private fun attachPreview() {
        if (surfaceReady) service?.currentSession?.attachPreview(b.preview)
    }

    private fun toggleLive() {
        val s = service ?: return
        if (ProfileRepository(this).load() == null) { openImport(); return }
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
        b.btnLive.contentDescription = getString(if (live) R.string.stop else R.string.start)

        val route = st.candidate?.protocol?.name ?: ""
        b.statusPill.text = when (st.state) {
            State.IDLE -> getString(R.string.status_idle, prefs.quality.name.lowercase().let { "${prefs.quality.height}p" })
            State.NOT_CONFIGURED -> getString(R.string.status_not_configured)
            State.CONNECTING -> getString(R.string.status_connecting, route)
            State.STREAMING -> getString(R.string.status_streaming, route, mbps(st.bitrateBps)) + uptime(st)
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
            if (live && st.candidate?.showUnencryptedWarning == true) add(getString(R.string.unencrypted))
            if (st.thermalThrottled) add(getString(R.string.hot))
        }
        b.warningPill.visibility = if (warnings.isEmpty()) View.GONE else View.VISIBLE
        b.warningPill.text = warnings.joinToString(" · ")
        b.warningPill.backgroundTintList = ColorStateList.valueOf(getColor(R.color.health_degraded))

        if (st.state == State.AUTH_FAILED) b.statusPill.setOnClickListener { openImport() }
        else b.statusPill.setOnClickListener { showDetails() }
    }

    private fun showDetails() {
        val st = service?.status?.value ?: return
        val c = st.candidate
        val msg = buildString {
            if (c != null) appendLine(getString(R.string.detail_route, c.protocol.name, c.host))
            appendLine(getString(R.string.detail_bitrate, mbps(st.bitrateBps), mbps(st.targetBitrateBps.toLong())))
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

    private companion object { var updateCheckedThisRun = false }

    private val Int.dp get() = (this * resources.displayMetrics.density).toInt()
}
