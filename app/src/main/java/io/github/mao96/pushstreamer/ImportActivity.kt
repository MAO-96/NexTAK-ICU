package io.github.mao96.pushstreamer

import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.snackbar.Snackbar
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import io.github.mao96.pushstreamer.databinding.ActivityImportBinding
import io.github.mao96.streamcore.config.ProfileImporter
import io.github.mao96.streamcore.config.ProfileRepository
import io.github.mao96.streamcore.config.StreamName

/** Scan the server QR code or paste copied text; show what was found; save. */
class ImportActivity : AppCompatActivity() {
    private lateinit var b: ActivityImportBinding
    private var result: ProfileImporter.Result? = null

    private val scan = registerForActivityResult(ScanContract()) { r -> r.contents?.let { handle(it) } }

    private val pickImage = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val text = withContext(Dispatchers.Default) { runCatching { QrImageDecoder.decode(this@ImportActivity, uri) }.getOrNull() }
            if (text == null) Snackbar.make(b.root, R.string.import_no_qr_in_image, Snackbar.LENGTH_LONG).show() else handle(text)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        b = ActivityImportBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.btnScan.setOnClickListener { launchScan() }
        b.btnGallery.setOnClickListener { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        b.btnParse.setOnClickListener { handle(b.pasteText.text?.toString().orEmpty()) }
        b.streamName.doAfterTextChanged { validateName() }
        b.btnSave.setOnClickListener { save() }

        if (intent.getBooleanExtra(EXTRA_SCAN_NOW, false) && savedInstanceState == null) launchScan()
    }

    private fun launchScan() = scan.launch(
        ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt(getString(R.string.scan_prompt)).setBeepEnabled(false).setOrientationLocked(false),
    )

    private fun handle(text: String) {
        try {
            val r = ProfileImporter.import(text)
            result = r
            val p = r.profile
            b.summary.text = getString(
                R.string.import_summary, p.device, p.hosts.size, p.tlsHost ?: getString(R.string.import_none),
                getString(if (p.srtEnabled) R.string.import_yes else R.string.import_no),
            )
            b.streamName.setText(r.streamName ?: AppPrefs(this).streamName)
            b.resultCard.visibility = View.VISIBLE
            b.pasteText.setText("")
        } catch (e: ProfileImporter.Error) {
            val msg = when (e) {
                is ProfileImporter.Error.Empty -> R.string.import_failed_empty
                is ProfileImporter.Error.Unrecognized -> R.string.import_failed_unknown
                is ProfileImporter.Error.MissingCredentials -> R.string.import_failed_creds
            }
            Snackbar.make(b.root, msg, Snackbar.LENGTH_LONG).show()
        } catch (e: Exception) {
            Snackbar.make(b.root, R.string.import_failed_unknown, Snackbar.LENGTH_LONG).show()
        }
    }

    private fun validateName(): Boolean {
        val ok = StreamName.isValid(b.streamName.text?.toString().orEmpty())
        b.nameLayout.error = if (ok) null else getString(R.string.import_name_error)
        b.btnSave.isEnabled = ok
        return ok
    }

    private fun save() {
        val r = result ?: return
        if (!validateName()) return
        ProfileRepository(this).save(r.profile)
        AppPrefs(this).streamName = b.streamName.text.toString()
        setResult(RESULT_OK)
        finish()
    }

    companion object { const val EXTRA_SCAN_NOW = "scan_now" }
}
