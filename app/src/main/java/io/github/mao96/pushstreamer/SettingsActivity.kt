package io.github.mao96.pushstreamer

import android.content.Intent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import io.github.mao96.streamcore.secure.CertImport
import io.github.mao96.streamcore.config.UrlBuilder
import androidx.core.view.isVisible
import io.github.mao96.streamcore.cot.TakPackage
import io.github.mao96.streamcore.cot.TakServerList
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
import io.github.mao96.streamcore.config.ProfileImporter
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
        b.btnBack.setOnClickListener { back() }
        androidx.core.view.ViewCompat.setAccessibilityHeading(b.pageTitle, true)
        setupLanguage()

        b.qUhd.visibility = if (CodecCaps.supportsUhd() || prefs.quality == QualityPreset.UHD) View.VISIBLE else View.GONE
        b.quality.check(when (prefs.quality) {
            QualityPreset.LOW -> R.id.qLow; QualityPreset.STANDARD -> R.id.qStd; QualityPreset.HIGH -> R.id.qHigh; QualityPreset.UHD -> R.id.qUhd
        })
        b.quality.setOnCheckedChangeListener { _, id ->
            prefs.quality = when (id) { R.id.qLow -> QualityPreset.LOW; R.id.qHigh -> QualityPreset.HIGH; R.id.qUhd -> QualityPreset.UHD; else -> QualityPreset.STANDARD }
        }
        b.fps.check(when (prefs.fps) { 15 -> R.id.fps15; 24 -> R.id.fps24; 60 -> R.id.fps60; else -> R.id.fps30 })
        b.fps.addOnButtonCheckedListener { _, id, checked ->
            if (checked) prefs.fps = when (id) { R.id.fps15 -> 15; R.id.fps24 -> 24; R.id.fps60 -> 60; else -> 30 }
        }
        b.audio.isChecked = prefs.audio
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
        b.overlay.isChecked = ov.enabled; b.callsign.setText(ov.callsign)
        b.coordFormat.check(if (ov.mgrs) R.id.coordMgrs else R.id.coordLatLon)
        b.timeBase.check(if (ov.utc) R.id.timeUtc else R.id.timeLocal)
        b.overlay.setOnCheckedChangeListener { _, v -> prefs.overlay = prefs.overlay.copy(enabled = v); showOverlayItems() }
        b.ovCallsign.isChecked = ov.showCallsign; b.ovTime.isChecked = ov.showTime
        b.ovPosition.isChecked = ov.showPosition; b.ovHeading.isChecked = ov.showHeading
        b.ovCallsign.setOnCheckedChangeListener { _, v -> prefs.overlay = prefs.overlay.copy(showCallsign = v) }
        b.ovTime.setOnCheckedChangeListener { _, v -> prefs.overlay = prefs.overlay.copy(showTime = v); showOverlayItems() }
        b.ovPosition.setOnCheckedChangeListener { _, v -> prefs.overlay = prefs.overlay.copy(showPosition = v); showOverlayItems() }
        b.ovHeading.setOnCheckedChangeListener { _, v -> prefs.overlay = prefs.overlay.copy(showHeading = v) }
        showOverlayItems()
        b.coordFormat.addOnButtonCheckedListener { _, id, checked -> if (checked) prefs.overlay = prefs.overlay.copy(mgrs = id == R.id.coordMgrs) }
        b.timeBase.addOnButtonCheckedListener { _, id, checked -> if (checked) prefs.overlay = prefs.overlay.copy(utc = id == R.id.timeUtc) }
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
        b.modeWan.text = twoLine(getString(R.string.mode_wan))
        b.modeLan.text = twoLine(getString(R.string.mode_lan))
        b.modeWanLan.text = twoLine(getString(R.string.mode_wan_lan))
        b.txMode.check(when (prefs.txMode) { AppPrefs.TxMode.LAN -> R.id.modeLan; AppPrefs.TxMode.WAN_LAN -> R.id.modeWanLan; else -> R.id.modeWan })
        b.txMode.setOnCheckedChangeListener { _, id ->
            prefs.txMode = when (id) { R.id.modeLan -> AppPrefs.TxMode.LAN; R.id.modeWanLan -> AppPrefs.TxMode.WAN_LAN; else -> AppPrefs.TxMode.WAN }
            showModeNotes()
        }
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
            showModeNotes()
        }
        bindKbps(b.vBitrate, b.vBitrateLayout, BitratePlan.VIDEO_KBPS, prefs.videoBitrateKbps) { prefs.videoBitrateKbps = it }
        bindKbps(b.aBitrate, b.aBitrateLayout, BitratePlan.AUDIO_KBPS, prefs.audioBitrateKbps) { prefs.audioBitrateKbps = it }
        b.aOpus.isEnabled = CodecCaps.supportsOpus()
        b.acodec.check(when (prefs.audioFormat) { AudioFormat.OPUS -> R.id.aOpus; AudioFormat.G711 -> R.id.aG711; else -> R.id.aAac })
        b.acodec.addOnButtonCheckedListener { _, id, checked ->
            if (checked) prefs.audioFormat = when (id) { R.id.aOpus -> AudioFormat.OPUS; R.id.aG711 -> AudioFormat.G711; else -> AudioFormat.AAC }
            showModeNotes()
        }
        b.audio.setOnCheckedChangeListener { _, v -> prefs.audio = v; showModeNotes() }

        b.rtspUdp.isChecked = prefs.rtspUdp
        b.rtspUdp.setOnCheckedChangeListener { _, v -> prefs.rtspUdp = v }
        b.srtLatency.setText(prefs.srtLatencyMs.toString())
        b.srtLatency.doAfterTextChanged { it?.toString()?.toIntOrNull()?.coerceIn(120, 8000)?.let { v -> prefs.srtLatencyMs = v } }

        b.btnHelp.setOnClickListener { backToMain(MainActivity.SHOW_HELP) }
        b.btnDiagnostics.setOnClickListener { backToMain(MainActivity.SHOW_DIAGNOSTICS) }
        listOf(b.pageTitle).forEach { androidx.core.view.ViewCompat.setAccessibilityHeading(it, true) }
    }

    /** The items can be picked only with the overlay on; a format choice only while its item is on. */
    private fun showOverlayItems() {
        val ov = prefs.overlay
        listOf(b.ovCallsign, b.ovTime, b.ovPosition, b.ovHeading).forEach { it.isEnabled = ov.enabled }
        // Options stay beside their item, usable only while the item is on (the callsign field always:
        // position reports and KLV use it too).
        listOf(b.timeUtc, b.timeLocal).forEach { it.isEnabled = ov.enabled && ov.showTime }
        listOf(b.coordMgrs, b.coordLatLon).forEach { it.isEnabled = ov.enabled && ov.showPosition }
    }

    /** Help and diagnostics belong to the main screen (they describe the live state): go back there and open them. */
    private fun backToMain(what: String) {
        startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_SHOW, what)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }

    /** What the chosen mode means for the other settings, said where it matters. */
    private fun showModeNotes() {
        val mode = prefs.txMode
        val tsOk = prefs.videoFormat != VideoFormat.AV1 && !(prefs.audio && prefs.audioFormat == AudioFormat.G711)
        val notes = buildList {
            if (mode == AppPrefs.TxMode.WAN_LAN) add(getString(R.string.note_wan_lan))
            if (mode != AppPrefs.TxMode.WAN && !tsOk) add(getString(R.string.note_lan_codec))
        }
        b.modeNote.text = notes.joinToString("\n")
        b.modeNote.isVisible = notes.isNotEmpty()
        b.wanNote.setText(R.string.note_wan_unused)
        b.wanNote.isVisible = mode == AppPrefs.TxMode.LAN
        b.lanNote.setText(R.string.note_lan_unused)
        b.lanNote.isVisible = mode == AppPrefs.TxMode.WAN
        showSecond()
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        openGroup = savedInstanceState?.getInt(STATE_GROUP, -1) ?: -1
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

    private fun readUri(uri: android.net.Uri?): ByteArray? {
        if (uri == null) return null
        val bytes = runCatching { contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
        return bytes
    }

    /** "Title\nexplanation" as a bold title over a smaller, muted line, for list dialogs. */
    private fun twoLine(text: String): CharSequence {
        val title = text.substringBefore('\n'); val rest = text.substringAfter('\n', "")
        return android.text.SpannableStringBuilder().apply {
            append(title, android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0)
            if (rest.isNotEmpty()) {
                append("\n")
                val start = length
                append(rest)
                setSpan(android.text.style.RelativeSizeSpan(0.85f), start, length, 0)
                setSpan(android.text.style.ForegroundColorSpan(getColor(R.color.on_surface_variant)), start, length, 0)
            }
        }
    }

    private val pickTakZip = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        val bytes = readUri(uri) ?: run { toast(R.string.tak_failed); return@registerForActivityResult }
        // Some people pick the user .p12 here anyway: take it as step 2 without a CA.
        if (TakPackage.isZip(bytes)) importTakZip(bytes) else askText(R.string.tak_client_password, R.string.trust_p12_hint, password = true) { pw ->
            finishTak(bytes, pw, null, null, emptyList())
        }
    }

    /** CA certificates picked in step 1 of the separate-files import, waiting for step 2. */
    private var pendingTakTrust: List<java.security.cert.X509Certificate> = emptyList()

    private fun askTakCa() {
        pendingTakTrust = emptyList()
        MaterialAlertDialogBuilder(this).setTitle(R.string.tak_step_ca_title).setMessage(R.string.tak_step_ca_msg)
            .setPositiveButton(R.string.tak_pick_file) { _, _ -> pickTakCa.launch(arrayOf("*/*")) }
            .setNeutralButton(R.string.tak_skip) { _, _ -> askTakClient() }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private val pickTakCa = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        val bytes = readUri(uri) ?: run { toast(R.string.trust_failed); return@registerForActivityResult }
        readTakCa(bytes, null, R.string.tak_step_ca_password)
    }

    private fun readTakCa(bytes: ByteArray, password: CharArray?, title: Int) {
        try {
            pendingTakTrust = CertImport.parse(bytes, password)
            askTakClient()
        } catch (e: CertImport.NeedsPassword) {
            askText(title, R.string.trust_p12_hint, password = true) { readTakCa(bytes, it.toCharArray(), R.string.trust_p12_wrong) }
        } catch (e: CertImport.WrongPassword) {
            askText(R.string.trust_p12_wrong, R.string.trust_p12_hint, password = true) { readTakCa(bytes, it.toCharArray(), R.string.trust_p12_wrong) }
        } catch (e: Exception) {
            toast(R.string.trust_failed)
        }
    }

    private fun askTakClient() {
        MaterialAlertDialogBuilder(this).setTitle(R.string.tak_step_client_title).setMessage(R.string.tak_step_client_msg)
            .setPositiveButton(R.string.tak_pick_file) { _, _ -> pickTakClient.launch(arrayOf("*/*")) }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private val pickTakClient = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        val bytes = readUri(uri) ?: run { toast(R.string.tak_failed); return@registerForActivityResult }
        val trust = pendingTakTrust
        askText(R.string.tak_client_password, R.string.trust_p12_hint, password = true) { pw -> finishTak(bytes, pw, null, null, trust) }
    }

    /** A TAK data package: server address, passwords and both .p12 files in one zip. */
    private fun importTakZip(bytes: ByteArray) {
        val c = runCatching { TakPackage.parseZip(bytes) }.getOrNull()
        val client = c?.clientP12
        if (c == null || client == null) { toast(R.string.tak_failed); return }
        fun withTrust(trust: List<java.security.cert.X509Certificate>) {
            val pw = c.clientPassword
            if (pw != null) finishTak(client, pw, c.host, c.port, trust)
            else askText(R.string.tak_client_password, R.string.trust_p12_hint, password = true) { finishTak(client, it, c.host, c.port, trust) }
        }
        val t = c.trustP12 ?: return withTrust(emptyList())
        val certs = runCatching { CertImport.parse(t, c.trustPassword?.toCharArray()) }.getOrNull()
        if (certs != null) withTrust(certs) else askTrustPassword(t, R.string.tak_step_ca_password) { withTrust(it) }
    }

    /** Asks for a truststore password until it opens, then hands over its certificates. */
    private fun askTrustPassword(bytes: ByteArray, title: Int, done: (List<java.security.cert.X509Certificate>) -> Unit) {
        askText(title, R.string.trust_p12_hint, password = true) { pw ->
            val certs = runCatching { CertImport.parse(bytes, pw.toCharArray()) }.getOrNull()
            if (certs != null) done(certs) else askTrustPassword(bytes, R.string.trust_p12_wrong, done)
        }
    }

    /** Checks the user certificate, asks for the server if the files did not name it, and saves. */
    private fun finishTak(p12: ByteArray, password: String, host: String?, port: Int?, trust: List<java.security.cert.X509Certificate>) {
        val id = try {
            TakPackage.identity(p12, password)
        } catch (e: TakPackage.WrongPassword) {
            askText(R.string.trust_p12_wrong, R.string.trust_p12_hint, password = true) { finishTak(p12, it, host, port, trust) }; return
        } catch (e: Exception) {
            toast(R.string.tak_no_key); return
        }
        if (host == null) {
            askText(R.string.tak_host, R.string.tak_host_hint, password = false) { t ->
                val h = t.trim().substringBefore(':')
                val pt = t.trim().substringAfter(':', "").toIntOrNull() ?: TakPackage.DEFAULT_PORT
                if (h.isBlank()) toast(R.string.tak_failed) else finishTak(p12, password, h, pt, trust)
            }
            return
        }
        TakServerRepository(this).save(TakServerRepository.Config(host, port ?: TakPackage.DEFAULT_PORT, p12, password, id.subject, trust))
        prefs.takCot = true
        showTak()
        toast(R.string.tak_saved)
        offerTakCaForVideo(trust)
    }

    /**
     * The TAK CA may also be the one that signed the video receiver's certificate (one server for
     * both). Asks only when a real TLS handshake with the receiver passes using this CA and fails
     * with what is trusted now, so the question never comes up by guesswork.
     */
    private fun offerTakCaForVideo(trust: List<java.security.cert.X509Certificate>) {
        if (trust.isEmpty()) return
        val target = ProfileRepository(this).load()?.let { TrustRepository.tlsTarget(it) } ?: return
        val repo = TrustRepository(this)
        if (trust.all { c -> repo.load().any { it == c } }) return
        lifecycleScope.launch {
            val (withTak, now) = withContext(Dispatchers.IO) {
                CertImport.probe(target.first, target.second, CertImport.trustManager(trust)).ok to
                    CertImport.probe(target.first, target.second, repo.trustManager() ?: CertImport.trustManager(emptyList())).ok
            }
            if (!withTak || now || isFinishing) return@launch
            MaterialAlertDialogBuilder(this@SettingsActivity).setTitle(R.string.trust_reuse_title)
                .setMessage(R.string.trust_reuse_msg)
                .setPositiveButton(R.string.trust_reuse_yes) { _, _ -> repo.add(trust); showTrust() }
                .setNegativeButton(R.string.cancel, null).show()
        }
    }

    /** Fields from a streaming service (server, key, user, password) → one publish URL, as the main receiver. */
    private fun manualMain() {
        val f = ManualForm(withNames = true)
        f.show(R.string.manual_title) { url ->
            val r = ProfileImporter.custom(url)
            val name = f.streamName()
            if (name.isNotEmpty() && !StreamName.isValid(name)) { f.nameLayout!!.error = getString(R.string.import_name_error); return@show false }
            ProfileRepository(this).save(r.profile, f.receiverName())
            if (name.isNotEmpty()) { prefs.streamName = name; b.streamName.setText(name) }
            toast(getString(R.string.url_saved, f.receiverName().ifEmpty { ServerSummary.text(this, r.profile).lineSequence().first() }))
            showServer()
            true
        }
    }

    private fun manualSecond() {
        ManualForm(withNames = false).show(R.string.manual_second_title) { url ->
            ProfileRepository(this).secondaryUrl = url
            showSecond()
            true
        }
    }

    /** The manual-entry dialog: fields in the agreed order, errors shown on the field, closes only when saved. */
    private inner class ManualForm(val withNames: Boolean) {
        private val pad = (24 * resources.displayMetrics.density).toInt()
        private val col = android.widget.LinearLayout(this@SettingsActivity).apply { orientation = android.widget.LinearLayout.VERTICAL; setPadding(pad, pad / 3, pad, 0) }
        private fun field(hint: Int, type: Int, help: Int? = null): Pair<com.google.android.material.textfield.TextInputLayout, com.google.android.material.textfield.TextInputEditText> {
            val e = com.google.android.material.textfield.TextInputEditText(this@SettingsActivity).apply { inputType = type; maxLines = 1; importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO }
            val l = com.google.android.material.textfield.TextInputLayout(this@SettingsActivity, null, com.google.android.material.R.attr.textInputOutlinedStyle).apply {
                this.hint = getString(hint); help?.let { helperText = getString(it) }
                if (type and android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD != 0) endIconMode = com.google.android.material.textfield.TextInputLayout.END_ICON_PASSWORD_TOGGLE
                addView(e)
                layoutParams = android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = pad / 3 }
            }
            col.addView(l); return l to e
        }
        private val text = android.text.InputType.TYPE_CLASS_TEXT
        private val uri = text or android.text.InputType.TYPE_TEXT_VARIATION_URI
        private val plain = text or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        private val secret = text or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        val address = field(R.string.manual_address, uri, R.string.manual_address_help)
        val key = field(R.string.manual_key, secret)
        val user = field(R.string.manual_user, plain)
        val pass = field(R.string.manual_pass, secret)
        val name = if (withNames) field(R.string.manual_stream_name, plain, R.string.manual_stream_name_help) else null
        val label = if (withNames) field(R.string.manual_receiver_name, text, R.string.manual_receiver_name_help) else null
        val nameLayout get() = name?.first
        fun streamName() = name?.second?.text?.toString()?.trim().orEmpty()
        fun receiverName() = label?.second?.text?.toString()?.trim().orEmpty()
        private fun v(f: Pair<*, com.google.android.material.textfield.TextInputEditText>) = f.second.text?.toString().orEmpty()

        /** [save] gets the built URL and returns false to keep the dialog open (it set an error). */
        fun show(title: Int, save: (String) -> Boolean) {
            val scroll = android.widget.ScrollView(this@SettingsActivity).apply { addView(col) }
            val dlg = MaterialAlertDialogBuilder(this@SettingsActivity).setTitle(title).setView(scroll)
                .setPositiveButton(R.string.ok, null).setNegativeButton(R.string.cancel, null).show()
            dlg.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                listOfNotNull(address, name).forEach { it.first.error = null }
                val url = try {
                    io.github.mao96.streamcore.config.ManualReceiver.build(v(address), v(key), v(user), v(pass))
                } catch (e: io.github.mao96.streamcore.config.ManualReceiver.Error) {
                    address.first.error = getString(when (e) {
                        is io.github.mao96.streamcore.config.ManualReceiver.Error.NoAddress -> R.string.manual_err_address
                        is io.github.mao96.streamcore.config.ManualReceiver.Error.BadScheme -> R.string.manual_err_scheme
                        is io.github.mao96.streamcore.config.ManualReceiver.Error.BadHost -> R.string.manual_err_host
                    })
                    return@setOnClickListener
                }
                val ok = try { save(url) } catch (e: Exception) { address.first.error = getString(R.string.manual_err_host); false }
                if (ok) dlg.dismiss()
            }
        }
    }

    /** A plain publish URL (RTSP, RTMP, SRT…), no QR or certificates needed. */
    private fun pasteUrl() {
        askText(R.string.paste_url_title, R.string.paste_url_hint, password = false) { text ->
            try {
                val r = ProfileImporter.importManual(text)
                ProfileRepository(this).save(r.profile)
                r.streamName?.let { prefs.streamName = it }
                toast(getString(R.string.url_saved, ServerSummary.text(this, r.profile).lineSequence().first()))
                showServer()
            } catch (e: Exception) {
                toast(R.string.import_failed_unknown)
            }
        }
    }

    /** Remembered servers of one kind: tap one to use it or delete it. */
    private fun chooseAnyServer(includeVideo: Boolean, includeTak: Boolean) {
        val video = ProfileRepository(this)
        val tak = TakServerRepository(this)
        val curVideo = video.load()?.let { io.github.mao96.streamcore.config.ProfileHistory.entryFor(it).id }
        val curTak = tak.activeId()
        data class Row(val text: CharSequence, val label: String, val inUse: Boolean, val use: () -> Unit, val forget: () -> Unit, val forgetMsg: Int)
        val inUse = getString(R.string.state_selected)
        val rows = (if (includeVideo) video.history() else emptyList()).map { e ->
            val on = e.id == curVideo
            Row(twoLine(e.label + (if (on) "  ✓ $inUse" else "") + (if (e.name != null) "\n" + e.copy(name = null).label else "")), e.label, on,
                { if (video.use(e.id)) toast(getString(R.string.server_switched, e.label)) else toast(R.string.server_history_missing) },
                { video.forget(e.id) }, R.string.server_forget_confirm)
        } + (if (includeTak) tak.list() else emptyList()).map { e ->
            val on = e.id == curTak
            Row(twoLine(e.address + (if (on) "  ✓ $inUse" else "") + "\n" + e.user), e.address, on,
                { tak.select(e.id); toast(getString(R.string.tak_switched, e.address)) },
                { tak.remove(e.id); if (tak.load() == null) prefs.takCot = false }, R.string.tak_forget_confirm)
        }
        if (rows.isEmpty()) return
        MaterialAlertDialogBuilder(this).setTitle(if (includeTak) R.string.tak_switch_title else R.string.server_history_title)
            .setItems(rows.map { it.text }.toTypedArray()) { _, i ->
                val r = rows[i]
                val d = MaterialAlertDialogBuilder(this).setTitle(r.label)
                    .setNeutralButton(R.string.tak_forget) { _, _ ->
                        MaterialAlertDialogBuilder(this).setMessage(getString(r.forgetMsg, r.label))
                            .setPositiveButton(R.string.delete) { _, _ -> r.forget(); showServer() }
                            .setNegativeButton(R.string.cancel, null).show()
                    }
                    .setNegativeButton(R.string.cancel, null)
                if (!r.inUse) d.setPositiveButton(R.string.tak_use) { _, _ -> r.use(); showServer() }
                d.show()
            }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun showTak() {
        val repo = TakServerRepository(this)
        val cfg = repo.load()
        b.takCot.setOnCheckedChangeListener(null)
        b.takCot.isEnabled = cfg != null
        b.takCot.isChecked = cfg != null && prefs.takCot
        b.takCot.setOnCheckedChangeListener { _, v -> prefs.takCot = v }
        val user = cfg?.let { TakServerList.Entry(it.id, it.host, it.port, it.subject, false).user }
        b.takSummary.text = if (cfg == null) getString(R.string.tak_none) else getString(R.string.tak_summary, "${cfg.host}:${cfg.port}", user)
        b.btnTakRemove.isEnabled = cfg != null
        val n = repo.list().size
        b.btnTakSwitch.isEnabled = n > 0
        b.btnTakSwitch.text = if (n > 0) getString(R.string.saved_list_n, n) else getString(R.string.saved_list)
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

    private val pickCert = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        val bytes = readUri(uri)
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
    private fun toast(msg: String) = android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show()

    private fun showSecond() {
        val url = ProfileRepository(this).secondaryUrl
        b.secondSummary.text = when {
            url == null -> getString(R.string.second_off)
            prefs.txMode == AppPrefs.TxMode.LAN -> getString(R.string.second_on, SecondaryServer.label(url)) + "\n" + getString(R.string.second_lan_note)
            else -> getString(R.string.second_on, SecondaryServer.label(url))
        }
        b.btnSecond.setOnClickListener { editSecond() }
        b.btnSecondManual.setOnClickListener { manualSecond() }
        b.btnSecondRemove.isVisible = url != null
        b.btnSecondRemove.setOnClickListener { ProfileRepository(this).secondaryUrl = null; showSecond() }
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
        val named = p?.let { cur -> ProfileRepository(this).history().firstOrNull { it.id == io.github.mao96.streamcore.config.ProfileHistory.entryFor(cur).id }?.name }
        b.serverSummary.text = if (p == null) getString(R.string.status_not_configured)
            else (named?.let { "$it\n" } ?: "") + ServerSummary.text(this, p)
        val videoCount = ProfileRepository(this).history().size
        b.btnServerHistory.isEnabled = videoCount > 0
        b.btnServerHistory.text = if (videoCount > 0) getString(R.string.saved_list_n, videoCount) else getString(R.string.saved_list)
        b.btnManual.setOnClickListener { manualMain() }
        b.btnServerHistory.setOnClickListener { chooseAnyServer(includeVideo = true, includeTak = false) }
        b.btnScanServer.setOnClickListener { startActivity(Intent(this, ImportActivity::class.java).putExtra(ImportActivity.EXTRA_SCAN_NOW, true)) }
        b.btnPasteUrl.setOnClickListener { pasteUrl() }
        b.btnTakZip.setOnClickListener { pickTakZip.launch(arrayOf("*/*")) }
        b.btnTakFiles.setOnClickListener { askTakCa() }
        b.btnTakSwitch.setOnClickListener { chooseAnyServer(includeVideo = false, includeTak = true) }
        showTrust()
        showTak()
        b.btnTakRemove.setOnClickListener {
            val repo = TakServerRepository(this)
            val cfg = repo.load() ?: return@setOnClickListener
            MaterialAlertDialogBuilder(this).setMessage(getString(R.string.tak_forget_confirm, "${cfg.host}:${cfg.port}"))
                .setPositiveButton(R.string.delete) { _, _ ->
                    repo.activeId()?.let { repo.remove(it) }
                    if (repo.load() == null) prefs.takCot = false
                    showTak()
                }
                .setNegativeButton(R.string.cancel, null).show()
        }
        b.btnTrustImport.setOnClickListener { pickCert.launch(arrayOf("*/*")) }
        b.btnTrustTest.setOnClickListener { testTls() }
        b.btnTrustClear.setOnClickListener {
            MaterialAlertDialogBuilder(this).setMessage(R.string.trust_clear_confirm)
                .setPositiveButton(R.string.trust_clear) { _, _ -> TrustRepository(this).clear(); showTrust() }
                .setNegativeButton(R.string.cancel, null).show()
        }
        b.btnForget.isEnabled = p != null
        showModeNotes()
        b.btnForget.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setMessage(R.string.settings_forget_confirm)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete) { _, _ -> ProfileRepository(this).clear(); showServer() }
                .show()
        }
    }

    // ---- categories: a short list first, one group of settings at a time ----

    private class Category(val icon: Int, val title: Int, val desc: Int, val section: View, val summary: () -> String)

    private val categories by lazy {
        listOf(
            /* 0 */ Category(R.drawable.ic_set_server, R.string.cat_send, R.string.desc_send, b.secSend) { serverSummary() },
            /* 1 */ Category(R.drawable.ic_set_map, R.string.cat_position, R.string.desc_position, b.secPosition) {
                listOfNotNull(
                    "TAK Server".takeIf { prefs.takCot && TakServerRepository(this).load() != null },
                    getString(R.string.sum_cot).takeIf { prefs.cot },
                ).joinToString("、").ifEmpty { getString(R.string.sum_all_off) }
            },
            /* 2 */ Category(R.drawable.ic_set_video, R.string.cat_media, R.string.desc_media, b.secMedia) {
                listOfNotNull("${prefs.quality.height}p${prefs.fps}", prefs.videoFormat.label,
                    if (prefs.audio) prefs.audioFormat.label else getString(R.string.sum_audio_off),
                    prefs.lockedProtocol?.name ?: getString(R.string.sum_auto),
                    getString(R.string.cat_record).takeIf { prefs.gapRecording }).joinToString(" · ")
            },
            /* 3 */ Category(R.drawable.ic_set_overlay, R.string.grp_identity, R.string.desc_identity, b.secOverlay) {
                listOfNotNull(prefs.callsign, getString(R.string.overlay_title).takeIf { prefs.overlay.enabled }, "KLV".takeIf { prefs.klv }).joinToString(" · ")
            },
            /* 4 */ Category(R.drawable.ic_set_info, R.string.grp_system, R.string.desc_system, b.secAbout) {
                getString(R.string.sum_version, BuildConfig.VERSION_NAME)
            },
        )
    }

    /**
     * The first screen. Each entry opens one page; a group of several pages (a list in between)
     * is still supported but none is used now: Mao asked for one level less.
     */
    private class Group(val icon: Int, val title: Int, val desc: Int, val pages: List<Int>)

    private val groups by lazy { categories.indices.map { i -> categories[i].let { Group(it.icon, it.title, it.desc, listOf(i)) } } }

    private fun serverSummary(): String {
        val p = ProfileRepository(this).load()
        val main = when {
            p == null -> getString(R.string.status_not_configured)
            p.customUrl != null -> SecondaryServer.label(p.customUrl!!)
            else -> p.device + (p.hosts.firstOrNull()?.let { " · $it" } ?: "")
        }
        val mode = when (prefs.txMode) {
            AppPrefs.TxMode.WAN -> getString(R.string.sum_mode_wan)
            AppPrefs.TxMode.LAN -> return getString(R.string.sum_mode_lan, prefs.localAddr)
            AppPrefs.TxMode.WAN_LAN -> getString(R.string.sum_mode_wan_lan)
        }
        return "$mode · " + main + (if (ProfileRepository(this).secondaryUrl != null) " " + getString(R.string.sum_second) else "")
    }

    private var openCategory = -1
    private var openGroup = -1

    private val backToList = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = back()
    }

    /** From a page to its group's list (or home for a group of one), from a group to home. */
    private fun back() {
        val g = openGroup
        if (openCategory >= 0 && g >= 0 && groups[g].pages.size > 1) showGroup(g) else showGroup(-1)
    }

    private fun onOff(v: Boolean) = getString(if (v) R.string.sum_on else R.string.sum_off)

    private fun row(icon: Int, title: Int, summary: String, click: () -> Unit) {
        val r = io.github.mao96.pushstreamer.databinding.ItemSettingCategoryBinding.inflate(layoutInflater, b.categoryList, false)
        r.icon.setImageResource(icon); r.title.setText(title); r.summary.text = summary
        r.root.setOnClickListener { click() }
        b.categoryList.addView(r.root)
    }

    private fun buildCategoryList() {
        b.categoryList.removeAllViews()
        val g = openGroup
        // Home: what each group holds. A group: what each page is for, then its current state.
        if (g < 0) groups.forEachIndexed { i, grp ->
            val one = grp.pages.singleOrNull()?.let { categories[it] }
            row(grp.icon, grp.title, getString(grp.desc) + (one?.let { "\n" + it.summary() } ?: "")) { showGroup(i) }
        }
        else groups[g].pages.forEach { i -> val c = categories[i]; row(c.icon, c.title, getString(c.desc) + "\n" + c.summary()) { showCategory(i) } }
    }

    /** Home (-1) or one group's list of pages. */
    private fun showGroup(index: Int) {
        if (index >= 0 && groups[index].pages.size == 1) { openGroup = index; showCategory(groups[index].pages[0]); return }
        openGroup = index
        showCategory(-1)
    }

    /** Shows one page of settings, or the current list (home or a group) for -1. */
    private fun showCategory(index: Int) {
        openCategory = index
        if (index >= 0 && (openGroup < 0 || index !in groups[openGroup].pages)) openGroup = groups.indexOfFirst { index in it.pages }
        categories.forEachIndexed { i, c -> c.section.visibility = if (i == index) View.VISIBLE else View.GONE }
        b.categoryList.visibility = if (index < 0) View.VISIBLE else View.GONE
        if (index < 0) buildCategoryList()
        b.pageTitle.text = when {
            index >= 0 -> getString(categories[index].title)
            openGroup >= 0 -> getString(groups[openGroup].title)
            else -> getString(R.string.settings)
        }
        val home = index < 0 && openGroup < 0
        b.btnBack.visibility = if (home) View.GONE else View.VISIBLE
        backToList.isEnabled = !home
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
        outState.putInt(STATE_GROUP, openGroup)
    }

    private companion object { const val STATE_CATEGORY = "category"; const val STATE_GROUP = "group" }
}
