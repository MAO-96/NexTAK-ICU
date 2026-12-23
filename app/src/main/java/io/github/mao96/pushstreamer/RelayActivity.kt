package io.github.mao96.pushstreamer

import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.IBinder
import android.view.View
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import io.github.mao96.pushstreamer.databinding.ActivityRelayBinding
import io.github.mao96.pushstreamer.databinding.DialogRelayBinding
import io.github.mao96.pushstreamer.databinding.ItemRelayBinding
import io.github.mao96.streamcore.config.StreamName
import io.github.mao96.streamcore.relay.RelayRepository
import io.github.mao96.streamcore.relay.RelaySource
import io.github.mao96.streamcore.service.StreamService
import io.github.mao96.streamcore.service.StreamStatus
import kotlinx.coroutines.launch

/** Manage network sources (RTSP) that are re-published without re-encoding. */
class RelayActivity : AppCompatActivity() {
    private lateinit var b: ActivityRelayBinding
    private lateinit var repo: RelayRepository
    private var service: StreamService? = null

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val s = (binder as StreamService.LocalBinder).service
            service = s
            lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { s.relayStatus.collect { render() } } }
        }
        override fun onServiceDisconnected(name: ComponentName) { service = null }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        b = ActivityRelayBinding.inflate(layoutInflater)
        setContentView(b.root)
        ContentWidth.limit(b.root)
        repo = RelayRepository(this)
        b.fabAdd.setOnClickListener { edit(null) }
    }

    override fun onStart() { super.onStart(); bindService(Intent(this, StreamService::class.java), conn, BIND_AUTO_CREATE); render() }
    override fun onStop() { unbindService(conn); service = null; super.onStop() }

    private fun render() {
        val entries = repo.list()
        val running = service?.runningRelays().orEmpty()
        val statuses = service?.relayStatus?.value.orEmpty()
        b.empty.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
        b.list.removeAllViews()
        for (e in entries) {
            val item = ItemRelayBinding.inflate(layoutInflater, b.list, false)
            val st = statuses[e.name]
            item.name.text = e.name
            item.url.text = e.source.url
            item.state.text = when {
                e.name !in running -> getString(R.string.relay_state_off)
                st == null -> getString(R.string.relay_state_source)
                st.state == StreamStatus.State.STREAMING -> getString(R.string.status_streaming, st.candidate?.protocol?.name ?: "", "")
                st.state == StreamStatus.State.AUTH_FAILED -> getString(R.string.status_auth_failed)
                st.lastError != null -> plainError(this, st.lastError) ?: st.lastError
                else -> getString(R.string.relay_state_source)
            }
            val color = when (st?.health) {
                StreamStatus.Health.GOOD -> R.color.health_good
                StreamStatus.Health.DEGRADED -> R.color.health_degraded
                StreamStatus.Health.BAD -> R.color.health_bad
                else -> R.color.health_idle
            }
            item.dot.backgroundTintList = ColorStateList.valueOf(getColor(color))
            item.toggle.isChecked = e.name in running
            item.toggle.setOnCheckedChangeListener { _, on -> toggle(e.name, on) }
            item.root.setOnClickListener { edit(e) }
            item.root.setOnLongClickListener { confirmDelete(e.name); true }
            b.list.addView(item.root)
        }
    }

    private fun toggle(name: String, on: Boolean) {
        val s = service ?: return
        if (on) {
            ContextCompat.startForegroundService(this, Intent(this, StreamService::class.java))
            if (!s.startRelay(name)) Snackbar.make(b.root, R.string.relay_limit, Snackbar.LENGTH_LONG).show()
        } else s.stopRelay(name)
        render()
    }

    private fun edit(existing: RelayRepository.Entry?) {
        val d = DialogRelayBinding.inflate(layoutInflater)
        existing?.let {
            d.url.setText(it.source.url); d.user.setText(it.source.user); d.password.setText(it.source.password)
            d.name.setText(it.name); d.name.isEnabled = false; d.audio.isChecked = it.source.withAudio
        }
        val dlg = MaterialAlertDialogBuilder(this)
            .setTitle(if (existing == null) R.string.relay_add else R.string.relay_edit)
            .setView(d.root)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save, null)
            .show()
        dlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val url = d.url.text?.toString()?.trim().orEmpty()
            val name = d.name.text?.toString()?.trim().orEmpty()
            d.urlLayout.error = if (url.startsWith("rtsp://", ignoreCase = true)) null else getString(R.string.relay_bad_url)
            d.nameLayout.error = when {
                !StreamName.isValid(name) -> getString(R.string.import_name_error)
                existing == null && (repo.list().any { it.name == name } || name == AppPrefs(this).streamName) -> getString(R.string.relay_name_taken)
                else -> null
            }
            if (d.urlLayout.error != null || d.nameLayout.error != null) return@setOnClickListener
            repo.save(RelayRepository.Entry(name, RelaySource(url, d.user.text?.toString()?.ifBlank { null }, d.password.text?.toString()?.ifBlank { null }, d.audio.isChecked)))
            if (existing != null && service?.runningRelays()?.contains(name) == true) { service?.stopRelay(name); service?.startRelay(name) }
            dlg.dismiss(); render()
        }
    }

    private fun confirmDelete(name: String) {
        MaterialAlertDialogBuilder(this)
            .setMessage(getString(R.string.relay_delete_confirm, name))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ -> service?.stopRelay(name); repo.remove(name); render() }
            .show()
    }
}
