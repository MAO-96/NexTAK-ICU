package io.github.mao96.pushstreamer

import android.content.Intent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import io.github.mao96.streamcore.secure.CertImport
import io.github.mao96.streamcore.config.UrlBuilder
import io.github.mao96.streamcore.cot.TakPackage
import io.github.mao96.streamcore.cot.TakServerRepository
import io.github.mao96.streamcore.secure.TrustRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.radiobutton.MaterialRadioButton
import io.github.mao96.pushstreamer.databinding.ActivitySettingsBinding
import io.github.mao96.pushstreamer.update.UpdateFlow
import io.github.mao96.streamcore.config.ProfileRepository
import io.github.mao96.streamcore.config.SecondaryServer
import io.github.mao96.streamcore.config.Protocol
import io.github.mao96.streamcore.config.QualityPreset
import io.github.mao96.streamcore.config.StreamName
import io.github.mao96.streamcore.service.AudioFormat
import io.github.mao96.streamcore.service.BitratePlan
import io.github.mao96.streamcore.service.LocalOutput
import io.github.mao96.streamcore.service.VideoFormat

class SettingsActivity : AppCompatActivity() {
    private lateinit var b: ActivitySettingsBinding
    private lateinit var prefs: AppPrefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        b = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(b.root)
        ContentWidth.limit(b.root)
        prefs = AppPrefs(this)
        onBackPressedDispatcher.addCallback(this, backToList)
        b.btnBack.setOnClickListener { showCategory(-1) }
        androidx.core.view.ViewCompat.setAccessibilityHeading(b.pageTitle, true)
        setupLanguage()

        b.qUhd.visibility = if (CodecCaps.supportsUhd() || prefs.quality == QualityPreset.UHD) View.VISIBLE else View.GONE
        b.quality.check(when (prefs.quality) {
            QualityPreset.LOW -> R.id.qLow; QualityPreset.STANDARD -> R.id.qStd; QualityPreset.HIGH -> R.id.qHigh; QualityPreset.UHD -> R.id.qUhd
        })
        b.quality.setOnCheckedChangeListener { _, id ->
            prefs.quality = when (id) { R.id.qLow -> QualityPreset.LOW; R.id.qHigh -> QualityPreset.HIGH; R.id.qUhd -> QualityPreset.UHD; else -> QualityPreset.STANDARD }
        }
        b.fps.check(when (prefs.fps) { 24 -> R.id.fps24; 60 -> R.id.fps60; else -> R.id.fps30 })
        b.fps.addOnButtonCheckedListener { _, id, checked ->
            if (checked) prefs.fps = when (id) { R.id.fps24 -> 24; R.id.fps60 -> 60; else -> 30 }
        }
        b.audio.isChecked = prefs.audio
        b.audio.setOnCheckedChangeListener { _, v -> prefs.audio = v }
        b.gapRecording.isChecked = prefs.gapRecording
        b.gapRecording.setOnCheckedChangeListener { _, v -> prefs.gapRecording = v }

        b.streamName.setText(prefs.streamName)
        b.streamName.doAfterTextChanged {
            val s = it?.toString().orEmpty()
            val ok = StreamName.isValid(s)
            b.nameLayout.error = if (ok) null else getString(R.string.import_name_error)
            if (ok) prefs.streamName = s
        }

        b.version.text = getString(R.string.about_version, BuildConfig.VERSION_NAME)
        b.autoUpdate.isChecked = prefs.autoCheckUpdates
        b.autoUpdate.setOnCheckedChangeListener { _, v -> prefs.autoCheckUpdates = v }
        b.btnCheckUpdate.setOnClickListener { UpdateFlow(this, b.root).check(silent = false) }

        val ov = prefs.overlay
        b.overlay.isChecked = ov.enabled; b.callsign.setText(ov.callsign); b.overlayMgrs.isChecked = ov.mgrs; b.overlayUtc.isChecked = ov.utc
        b.overlay.setOnCheckedChangeListener { _, v -> prefs.overlay = prefs.overlay.copy(enabled = v) }
        b.overlayMgrs.setOnCheckedChangeListener { _, v -> prefs.overlay = prefs.overlay.copy(mgrs = v) }
        b.overlayUtc.setOnCheckedChangeListener { _, v -> prefs.overlay = prefs.overlay.copy(utc = v) }
        b.callsign.doAfterTextChanged { prefs.overlay = prefs.overlay.copy(callsign = it?.toString().orEmpty().take(24)) }

        b.cot.isChecked = prefs.cot
        b.cot.setOnCheckedChangeListener { _, v -> prefs.cot = v }
        b.klv.isChecked = prefs.klv
        b.klv.setOnCheckedChangeListener { _, v -> prefs.klv = v }
        b.atakVideo.isChecked = prefs.atakVideo
        b.atakVideoUrl.setText(prefs.atakVideoUrl)
        fun showAtakVideo() {
            b.atakVideoUrlLayout.visibility = if (prefs.atakVideo) View.VISIBLE else View.GONE
            b.atakVideoUrlHint.visibility = b.atakVideoUrlLayout.visibility
            val auto = ProfileRepository(this).load()?.let { UrlBuilder.viewer(it, prefs.streamName) }
            b.atakVideoUrlHint.text = if (auto != null) getString(R.string.atak_video_auto, auto) else getString(R.string.atak_video_none)
        }
        showAtakVideo()
        b.atakVideo.setOnCheckedChangeListener { _, v -> prefs.atakVideo = v; showAtakVideo() }
        b.atakVideoUrl.doAfterTextChanged { prefs.atakVideoUrl = it?.toString().orEmpty().trim() }
        b.localMode.isChecked = prefs.localMode
        b.localMode.setOnCheckedChangeListener { _, v -> prefs.localMode = v; b.localAddrLayout.isEnabled = v }
        b.localAddrLayout.isEnabled = prefs.localMode
        b.localAddr.setText(prefs.localAddr)
        b.localAddr.doAfterTextChanged {
            val t = it?.toString().orEmpty()
            val ok = LocalOutput.parse(t) != null
            b.localAddrLayout.error = if (ok) null else getString(R.string.lan_video_bad)
            if (ok) prefs.localAddr = t.trim()
        }

        b.vH265.isEnabled = CodecCaps.supportsHevc()
        b.vAv1.visibility = if (CodecCaps.supportsAv1()) View.VISIBLE else View.GONE
        b.vcodec.check(when (prefs.videoFormat) { VideoFormat.H265 -> R.id.vH265; VideoFormat.AV1 -> if (CodecCaps.supportsAv1()) R.id.vAv1 else R.id.vH264; else -> R.id.vH264 })
        b.vcodec.addOnButtonCheckedListener { _, id, checked ->
            if (checked) prefs.videoFormat = when (id) { R.id.vH265 -> VideoFormat.H265; R.id.vAv1 -> VideoFormat.AV1; else -> VideoFormat.H264 }
        }
        bindKbps(b.vBitrate, b.vBitrateLayout, BitratePlan.VIDEO_KBPS, prefs.videoBitrateKbps) { prefs.videoBitrateKbps = it }
        bindKbps(b.aBitrate, b.aBitrateLayout, BitratePlan.AUDIO_KBPS, prefs.audioBitrateKbps) { prefs.audioBitrateKbps = it }
        b.aOpus.isEnabled = CodecCaps.supportsOpus()
        b.acodec.check(when (prefs.audioFormat) { AudioFormat.OPUS -> R.id.aOpus; AudioFormat.G711 -> R.id.aG711; else -> R.id.aAac })
        b.acodec.addOnButtonCheckedListener { _, id, checked ->
            if (checked) prefs.audioFormat = when (id) { R.id.aOpus -> AudioFormat.OPUS; R.id.aG711 -> AudioFormat.G711; else -> AudioFormat.AAC }
        }

        b.rtspUdp.isChecked = prefs.rtspUdp
        b.rtspUdp.setOnCheckedChangeListener { _, v -> prefs.rtspUdp = v }
        b.srtLatency.setText(prefs.srtLatencyMs.toString())
        b.srtLatency.doAfterTextChanged { it?.toString()?.toIntOrNull()?.coerceIn(120, 8000)?.let { v -> prefs.srtLatencyMs = v } }
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        showCategory(savedInstanceState?.getInt(STATE_CATEGORY, -1) ?: -1)
    }

    override fun onResume() {
        super.onResume()
        buildProtocolOptions()
        showServer()
        if (openCategory < 0) buildCategoryList()
    }

    private fun buildProtocolOptions() {
        val profile = ProfileRepository(this).load()
        val g = b.protocol
        g.setOnCheckedChangeListener(null)
        g.removeAllViews()
        val options = listOf<Protocol?>(null) + Protocol.entries
        g.isEnabled = profile?.isCustom != true
        options.forEachIndexed { i, proto ->
            val rb = MaterialRadioButton(this).apply {
                id = 1000 + i
                minHeight = (56 * resources.displayMetrics.density).toInt()
                text = when (proto) {
                    null -> getString(R.string.protocol_auto)
                    Protocol.SRT -> if (profile?.srtEnabled == true) "SRT" else "SRT · " + getString(R.string.settings_srt_not_open)
                    else -> proto.name + if (!proto.encrypted) " · " + getString(R.string.unencrypted) else ""
                }
                isEnabled = profile?.isCustom != true && (proto != Protocol.SRT || profile?.srtEnabled == true)
            }
            g.addView(rb)
            if (proto == prefs.lockedProtocol) g.check(rb.id)
        }
        g.setOnCheckedChangeListener { _, id -> prefs.lockedProtocol = options[id - 1000] }
    }

    /** A kbps field: empty means automatic; out-of-range values are shown as an error and not saved. */
    private fun bindKbps(
        field: com.google.android.material.textfield.TextInputEditText,
        layout: com.google.android.material.textfield.TextInputLayout,
        range: IntRange, current: Int?, save: (Int?) -> Unit,
    ) {
        field.setText(current?.toString().orEmpty())
        layout.placeholderText = getString(R.string.settings_bitrate_auto)
        field.doAfterTextChanged {
            val t = it?.toString().orEmpty().trim()
            val v = t.toIntOrNull()
            when {
                t.isEmpty() -> { layout.error = null; save(null) }
                v != null && v in range -> { layout.error = null; save(v) }
                else -> layout.error = getString(R.string.settings_bitrate_range, range.first, range.last)
            }
        }
    }

    // ---- TAK Server (optional) ----

    private val pickTak = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        val bytes = runCatching { contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
        if (bytes == null) { toast(R.string.tak_failed); return@registerForActivityResult }
        if (TakPackage.isZip(bytes)) importTakZip(bytes) else askText(R.string.tak_client_password, R.string.trust_p12_hint, password = true) { pw ->
            finishTak(bytes, pw, null, null)
        }
    }

    /** A TAK data package: server address, passwords and both .p12 files in one zip. */
    private fun importTakZip(bytes: ByteArray) {
        val c = runCatching { TakPackage.parseZip(bytes) }.getOrNull()
        val client = c?.clientP12
        if (c == null || client == null) { toast(R.string.tak_failed); return }
        c.trustP12?.let { t ->
            val certs = c.trustPassword?.let { pw -> runCatching { CertImport.parse(t, pw.toCharArray()) }.getOrNull() }
            if (certs != null) TrustRepository(this).add(certs)
            else importCertThen(t) { }
        }
        val pw = c.clientPassword
        if (pw != null) finishTak(client, pw, c.host, c.port)
        else askText(R.string.tak_client_password, R.string.trust_p12_hint, password = true) { finishTak(client, it, c.host, c.port) }
    }

    /** Checks the client certificate, asks for the server if the file did not name it, and saves. */
    private fun finishTak(p12: ByteArray, password: String, host: String?, port: Int?) {
        val id = try {
            TakPackage.identity(p12, password)
        } catch (e: TakPackage.WrongPassword) {
            askText(R.string.trust_p12_wrong, R.string.trust_p12_hint, password = true) { finishTak(p12, it, host, port) }; return
        } catch (e: Exception) {
            toast(R.string.tak_no_key); return
        }
        if (host == null) {
            askText(R.string.tak_host, R.string.tak_host_hint, password = false) { t ->
                val h = t.trim().substringBefore(':')
                val pt = t.trim().substringAfter(':', "").toIntOrNull() ?: TakPackage.DEFAULT_PORT
                if (h.isBlank()) toast(R.string.tak_failed) else finishTak(p12, password, h, pt)
            }
            return
        }
        TakServerRepository(this).save(TakServerRepository.Config(host, port ?: TakPackage.DEFAULT_PORT, p12, password, id.subject))
        prefs.takCot = true
        showTak()
        toast(R.string.tak_saved)
    }

    private fun showTak() {
        val cfg = TakServerRepository(this).load()
        b.takCot.setOnCheckedChangeListener(null)
        b.takCot.isEnabled = cfg != null
        b.takCot.isChecked = cfg != null && prefs.takCot
        b.takCot.setOnCheckedChangeListener { _, v -> prefs.takCot = v }
        b.takSummary.text = if (cfg == null) getString(R.string.tak_none) else getString(R.string.tak_summary, "${cfg.host}:${cfg.port}", cfg.subject)
        b.btnTakRemove.isEnabled = cfg != null
    }

    /** One-field dialog. */
    private fun askText(title: Int, hint: Int, password: Boolean, done: (String) -> Unit) {
        val input = com.google.android.material.textfield.TextInputEditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                if (password) android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD else android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        val box = android.widget.FrameLayout(this).apply {
            val pad = (24 * resources.displayMetrics.density).toInt(); setPadding(pad, 0, pad, 0); addView(input)
        }
        MaterialAlertDialogBuilder(this).setTitle(title).setMessage(hint).setView(box)
            .setPositiveButton(R.string.ok) { _, _ -> done(input.text?.toString().orEmpty()) }
            .setNegativeButton(R.string.cancel, null).show()
    }

    /** Imports a truststore whose password the package did not include, asking for it. */
    private fun importCertThen(bytes: ByteArray, then: () -> Unit) {
        askText(R.string.trust_p12_password, R.string.trust_p12_hint, password = true) { pw ->
            runCatching { CertImport.parse(bytes, pw.toCharArray()) }.getOrNull()?.let { TrustRepository(this).add(it); showTrust() }
                ?: toast(R.string.trust_failed)
            then()
        }
    }

    private val pickCert = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        val bytes = runCatching { contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
        if (bytes == null) { toast(R.string.trust_failed); return@registerForActivityResult }
        importCert(bytes, null)
    }

    /** Imports CA certificates; asks for the password once if the file is a .p12 (the password is not kept). */
    private fun importCert(bytes: ByteArray, password: CharArray?) {
        try {
            val certs = CertImport.parse(bytes, password)
            TrustRepository(this).add(certs)
            showTrust()
            MaterialAlertDialogBuilder(this).setTitle(R.string.trust_added_title)
                .setMessage(certs.joinToString("\n") { "• " + it.subjectX500Principal.name })
                .setPositiveButton(R.string.trust_test) { _, _ -> testTls() }
                .setNegativeButton(R.string.ok, null).show()
        } catch (e: CertImport.NeedsPassword) {
            askP12Password(bytes, R.string.trust_p12_password)
        } catch (e: CertImport.WrongPassword) {
            askP12Password(bytes, R.string.trust_p12_wrong)
        } catch (e: Exception) {
            toast(R.string.trust_failed)
        }
    }

    private fun askP12Password(bytes: ByteArray, title: Int) {
        val input = com.google.android.material.textfield.TextInputEditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val box = android.widget.FrameLayout(this).apply {
            val pad = (24 * resources.displayMetrics.density).toInt(); setPadding(pad, 0, pad, 0); addView(input)
        }
        MaterialAlertDialogBuilder(this).setTitle(title).setMessage(R.string.trust_p12_hint).setView(box)
            .setPositiveButton(R.string.ok) { _, _ -> importCert(bytes, input.text?.toString().orEmpty().toCharArray()) }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun showTrust() {
        val n = TrustRepository(this).load().size
        b.trustSummary.text = if (n == 0) getString(R.string.trust_none) else resources.getQuantityString(R.plurals.trust_count, n, n)
        b.btnTrustClear.isEnabled = n > 0
        b.btnTrustTest.isEnabled = ProfileRepository(this).load()?.let { TrustRepository.tlsTarget(it) } != null
    }

    /** Connects to the server's encrypted address with the current trust and says plainly if it is accepted. */
    private fun testTls() {
        val target = ProfileRepository(this).load()?.let { TrustRepository.tlsTarget(it) } ?: return
        val tm = TrustRepository(this).trustManager() ?: CertImport.trustManager(emptyList())
        b.btnTrustTest.isEnabled = false
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { CertImport.probe(target.first, target.second, tm) }
            b.btnTrustTest.isEnabled = true
            val where = "${target.first}:${target.second}"
            MaterialAlertDialogBuilder(this@SettingsActivity)
                .setTitle(if (r.ok) R.string.trust_test_ok else R.string.trust_test_fail)
                .setMessage(if (r.ok) getString(R.string.trust_test_ok_msg, where, r.detail) else getString(R.string.trust_test_fail_msg, where, r.detail))
                .setPositiveButton(R.string.ok, null).show()
        }
    }

    private fun toast(msg: Int) = android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show()

    private fun showSecond() {
        val url = ProfileRepository(this).secondaryUrl
        b.secondSummary.text = when {
            url == null -> getString(R.string.second_off)
            prefs.localMode -> getString(R.string.second_on, SecondaryServer.label(url)) + "\n" + getString(R.string.second_lan_note)
            else -> getString(R.string.second_on, SecondaryServer.label(url))
        }
        b.btnSecond.setText(if (url == null) R.string.second_set else R.string.second_change)
        b.btnSecond.setOnClickListener { editSecond() }
    }

    private fun editSecond() {
        val repo = ProfileRepository(this)
        val current = repo.secondaryUrl
        val input = com.google.android.material.textfield.TextInputEditText(this).apply {
            setText(current.orEmpty())
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        val pad = (24 * resources.displayMetrics.density).toInt()
        val layout = com.google.android.material.textfield.TextInputLayout(this).apply {
            hint = getString(R.string.second_url); setPadding(pad, pad / 3, pad, 0); addView(input)
        }
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.second_title)
            .setMessage(R.string.second_hint)
            .setView(layout)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok, null)
        if (current != null) builder.setNeutralButton(R.string.second_remove) { _, _ -> repo.secondaryUrl = null; showSecond() }
        val dlg = builder.show()
        dlg.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val text = input.text?.toString()?.trim().orEmpty()
            when (SecondaryServer.check(text)) {
                null -> { repo.secondaryUrl = text; showSecond(); dlg.dismiss() }
                SecondaryServer.Problem.EMPTY -> { repo.secondaryUrl = null; showSecond(); dlg.dismiss() }
                SecondaryServer.Problem.SCHEME -> layout.error = getString(R.string.second_bad_scheme)
                SecondaryServer.Problem.HOST -> layout.error = getString(R.string.second_bad_host)
            }
        }
    }

    private fun showServer() {
        showSecond()
        val p = ProfileRepository(this).load()
        b.serverSummary.text = if (p == null) getString(R.string.status_not_configured) else ServerSummary.text(this, p)
        showTrust()
        showTak()
        b.btnTakImport.setOnClickListener { pickTak.launch(arrayOf("*/*")) }
        b.btnTakRemove.setOnClickListener { TakServerRepository(this).clear(); prefs.takCot = false; showTak() }
        b.btnTrustImport.setOnClickListener { pickCert.launch(arrayOf("*/*")) }
        b.btnTrustTest.setOnClickListener { testTls() }
        b.btnTrustClear.setOnClickListener { TrustRepository(this).clear(); showTrust() }
        b.btnReimport.setOnClickListener { startActivity(Intent(this, ImportActivity::class.java).putExtra(ImportActivity.EXTRA_SCAN_NOW, true)) }
        b.btnForget.isEnabled = p != null
        b.btnForget.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setMessage(R.string.settings_forget_confirm)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete) { _, _ -> ProfileRepository(this).clear(); showServer() }
                .show()
        }
    }

    // ---- categories: a short list first, one group of settings at a time ----

    private class Category(val icon: Int, val title: Int, val section: View, val summary: () -> String)

    private val categories by lazy {
        listOf(
            Category(R.drawable.ic_set_server, R.string.settings_server, b.secServer) {
                val p = ProfileRepository(this).load()
                val main = when {
                    p == null -> getString(R.string.status_not_configured)
                    p.customUrl != null -> SecondaryServer.label(p.customUrl!!)
                    else -> p.device + (p.hosts.firstOrNull()?.let { " · $it" } ?: "")
                }
                main + if (ProfileRepository(this).secondaryUrl != null) " " + getString(R.string.sum_second) else ""
            },
            Category(R.drawable.ic_set_video, R.string.cat_video, b.secVideo) {
                "${prefs.quality.height}p · ${prefs.fps} fps · " + getString(if (prefs.audio) R.string.sum_audio_on else R.string.sum_audio_off)
            },
            Category(R.drawable.ic_record, R.string.cat_record, b.secRecord) {
                getString(R.string.sum_gap, onOff(prefs.gapRecording))
            },
            Category(R.drawable.ic_set_overlay, R.string.overlay_title, b.secOverlay) { onOff(prefs.overlay.enabled) },
            Category(R.drawable.ic_set_map, R.string.cat_atak, b.secAtak) {
                listOfNotNull(
                    getString(R.string.sum_cot).takeIf { prefs.cot },
                    "KLV".takeIf { prefs.klv },
                    "TAK Server".takeIf { prefs.takCot },
                ).joinToString("、").ifEmpty { getString(R.string.sum_all_off) }
            },
            Category(R.drawable.ic_set_lan, R.string.cat_lan, b.secLan) {
                if (prefs.localMode) getString(R.string.sum_lan_on, prefs.localAddr) else getString(R.string.sum_off)
            },
            Category(R.drawable.ic_tools, R.string.cat_advanced, b.secAdvanced) {
                listOf(prefs.lockedProtocol?.name ?: getString(R.string.sum_auto), prefs.videoFormat.label, prefs.audioFormat.label).joinToString(" · ")
            },
            Category(R.drawable.ic_set_info, R.string.cat_about, b.secAbout) {
                getString(R.string.sum_version, BuildConfig.VERSION_NAME)
            },
        )
    }

    private var openCategory = -1

    private val backToList = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = showCategory(-1)
    }

    private fun onOff(v: Boolean) = getString(if (v) R.string.sum_on else R.string.sum_off)

    private fun buildCategoryList() {
        val list = b.categoryList
        list.removeAllViews()
        categories.forEachIndexed { i, c ->
            val row = io.github.mao96.pushstreamer.databinding.ItemSettingCategoryBinding.inflate(layoutInflater, list, false)
            row.icon.setImageResource(c.icon)
            row.title.setText(c.title)
            row.summary.text = c.summary()
            row.root.setOnClickListener { showCategory(i) }
            list.addView(row.root)
        }
    }

    /** Shows one category's settings, or the list for -1. */
    private fun showCategory(index: Int) {
        openCategory = index
        categories.forEachIndexed { i, c -> c.section.visibility = if (i == index) View.VISIBLE else View.GONE }
        b.categoryList.visibility = if (index < 0) View.VISIBLE else View.GONE
        if (index < 0) buildCategoryList()
        b.pageTitle.text = if (index < 0) getString(R.string.settings) else getString(categories[index].title)
        b.btnBack.visibility = if (index < 0) View.GONE else View.VISIBLE
        backToList.isEnabled = index >= 0
        b.root.scrollTo(0, 0)
    }

    // ---- language ----

    private fun setupLanguage() {
        val current = androidx.appcompat.app.AppCompatDelegate.getApplicationLocales().toLanguageTags()
        b.language.check(when {
            current.startsWith("en") -> R.id.langEn
            current.startsWith("zh") -> R.id.langZh
            else -> R.id.langSystem
        })
        b.language.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            val tags = when (id) { R.id.langEn -> "en"; R.id.langZh -> "zh-TW"; else -> "" }
            if (tags == androidx.appcompat.app.AppCompatDelegate.getApplicationLocales().toLanguageTags()) return@addOnButtonCheckedListener
            // Recreates the activities in the new language; the open category is restored from the saved state.
            androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(androidx.core.os.LocaleListCompat.forLanguageTags(tags))
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_CATEGORY, openCategory)
    }

    private companion object { const val STATE_CATEGORY = "category" }
}
