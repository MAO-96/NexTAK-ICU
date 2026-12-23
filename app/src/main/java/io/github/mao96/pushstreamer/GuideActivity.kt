package io.github.mao96.pushstreamer

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.text.InputType
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeEncoder
import io.github.mao96.streamcore.config.ProfileRepository
import io.github.mao96.streamcore.config.Protocol
import io.github.mao96.streamcore.config.ServerProfile
import io.github.mao96.streamcore.config.StreamName
import io.github.mao96.streamcore.config.UrlBuilder

/**
 * Step-by-step help for every kind of device the operator may bring, and publish addresses that
 * let a device with its own streaming feature (drone controller, action camera, encoder) push
 * straight to the server under this phone's account.
 */
class GuideActivity : AppCompatActivity() {

    private lateinit var root: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Generated addresses contain the push key.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24.dp, 24.dp, 24.dp, 48.dp) }
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(root) }.also { ContentWidth.limit(it) })

        title(R.string.guide_title)
        body(R.string.guide_intro)

        card(R.string.guide_usb_title, R.string.guide_usb_steps)
        card(R.string.guide_drone_title, R.string.guide_drone_steps, generate = "drone")
        card(R.string.guide_action_title, R.string.guide_action_steps, generate = "gopro")
        card(R.string.guide_ipcam_title, R.string.guide_ipcam_steps, action = R.string.guide_open_relay) {
            startActivity(Intent(this, RelayActivity::class.java))
        }
        card(R.string.guide_encoder_title, R.string.guide_encoder_steps, generate = "enc")
        card(R.string.guide_screen_title, R.string.guide_screen_steps)
    }

    // ---- publish address for another device ----

    private fun askName(suggested: String) {
        val profile = ProfileRepository(this).load()
        if (profile == null) { Snackbar.make(root, R.string.status_not_configured, Snackbar.LENGTH_LONG).show(); return }
        val input = TextInputEditText(this).apply {
            setText(suggested); inputType = InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }
        val layout = TextInputLayout(this).apply { hint = getString(R.string.relay_name); helperText = getString(R.string.relay_name_hint); setPadding(24.dp, 8.dp, 24.dp, 0); addView(input) }
        val dlg = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.guide_generate)
            .setMessage(R.string.guide_generate_hint)
            .setView(layout)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok, null)
            .show()
        dlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val name = input.text?.toString().orEmpty().trim()
            if (!StreamName.isValid(name)) { layout.error = getString(R.string.import_name_error); return@setOnClickListener }
            dlg.dismiss()
            pickRoute(profile, name)
        }
    }

    private data class Route(val label: String, val protocol: Protocol, val host: String)

    private fun pickRoute(profile: ServerProfile, name: String) {
        profile.customUrl?.let { show(UrlBuilder.custom(it, name)); return }
        val routes = buildList {
            profile.tlsHost?.let { add(Route(getString(R.string.guide_route_public, "RTMPS"), Protocol.RTMPS, it)) }
            profile.hosts.forEach { add(Route(getString(R.string.guide_route_lan, "RTMP", it), Protocol.RTMP, it)) }
            if (profile.srtEnabled) profile.hosts.firstOrNull()?.let { add(Route(getString(R.string.guide_route_lan, "SRT", it), Protocol.SRT, it)) }
            profile.hosts.firstOrNull()?.let { add(Route(getString(R.string.guide_route_lan, "RTSP", it), Protocol.RTSP, it)) }
        }
        if (routes.isEmpty()) return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.guide_route_title)
            .setItems(routes.map { it.label }.toTypedArray()) { _, i ->
                val r = routes[i]
                show(UrlBuilder.build(r.protocol, r.host, profile, name, ProfileRepository(this).srtPassphrase))
            }
            .show()
    }

    private fun show(url: String) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24.dp, 8.dp, 24.dp, 0) }
        val qr: Bitmap? = runCatching { BarcodeEncoder().encodeBitmap(url, BarcodeFormat.QR_CODE, 720, 720) }.getOrNull()
        qr?.let { box.addView(ImageView(this).apply { setImageBitmap(it); adjustViewBounds = true; setBackgroundColor(0xFFFFFFFF.toInt()) }) }
        fun field(label: Int, value: String) {
            box.addView(TextView(this).apply { setText(label); setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge); setPadding(0, 16.dp, 0, 4.dp) })
            box.addView(TextView(this).apply { text = value; setTextIsSelectable(true); setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium) })
            box.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                setText(R.string.guide_copy); setOnClickListener { copy(value) }
            })
        }
        field(R.string.guide_full_url, url)
        UrlBuilder.splitRtmp(url)?.let { (server, key) ->
            field(R.string.guide_server_url, server)
            field(R.string.guide_stream_key, key)
        }
        box.addView(TextView(this).apply { setText(R.string.import_warning); setPadding(0, 16.dp, 0, 0); setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall) })
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.guide_address_title)
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    private fun copy(text: String) {
        val clip = ClipData.newPlainText("url", text)
        if (Build.VERSION.SDK_INT >= 33) clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        Snackbar.make(root, R.string.guide_copied, Snackbar.LENGTH_SHORT).show()
    }

    // ---- layout helpers ----

    private fun title(res: Int) = root.addView(TextView(this).apply {
        setText(res); setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_HeadlineSmall)
    })

    private fun body(res: Int) = root.addView(TextView(this).apply {
        setText(res); setPadding(0, 8.dp, 0, 8.dp); setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
    })

    private fun card(titleRes: Int, stepsRes: Int, generate: String? = null, action: Int? = null, onAction: (() -> Unit)? = null) {
        val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20.dp, 16.dp, 20.dp, 16.dp) }
        inner.addView(TextView(this).apply { setText(titleRes); setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium) })
        inner.addView(TextView(this).apply {
            setText(stepsRes); setPadding(0, 8.dp, 0, 0); setLineSpacing(4.dp.toFloat(), 1f)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
        })
        fun button(label: Int, click: () -> Unit) = inner.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonTonalStyle).apply {
            setText(label); minHeight = 56.dp; setOnClickListener { click() }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 12.dp }
        })
        generate?.let { name -> button(R.string.guide_generate) { askName(name) } }
        if (action != null && onAction != null) button(action, onAction)
        root.addView(MaterialCardView(this).apply {
            radius = 20.dp.toFloat(); addView(inner)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 16.dp }
        })
    }

    private val Int.dp get() = (this * resources.displayMetrics.density).toInt()

}
