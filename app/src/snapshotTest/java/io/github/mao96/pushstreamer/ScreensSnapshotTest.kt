package io.github.mao96.pushstreamer

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders screens to PNG for design review (local only, see app/build.gradle.kts).
 * Not a regression test: it never fails on pixels.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rTW-w411dp-h891dp-night-xxhdpi")
class ScreensSnapshotTest {
    private val out = File("build/snapshots").apply { mkdirs() }

    private fun shot(layout: Int, name: String, heightDp: Int = 891, widthDp: Int = 411, setup: (View) -> Unit = {}) {
        // Attach to a real window so relative compound drawables (button icons) resolve.
        val act = Robolectric.buildActivity(Activity::class.java).setup().get()
        act.setTheme(R.style.Theme_App)
        val ctx = ContextThemeWrapper(act, R.style.Theme_App)
        val v = LayoutInflater.from(ctx).inflate(layout, null)
        act.setContentView(v)
        setup(v)
        val d = ctx.resources.displayMetrics
        val w = (widthDp * d.density).toInt(); val h = (heightDp * d.density).toInt()
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, w, h)
        if (layout == R.layout.activity_main) {
            HudLayout.fitReticle(io.github.mao96.pushstreamer.databinding.ActivityMainBinding.bind(v))
            v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            v.layout(0, 0, w, h)
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply { drawColor(0xFF000000.toInt()) }.also { v.draw(it) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun pill(v: View, id: Int, text: String, color: Int) = v.findViewById<TextView>(id).apply {
        this.text = text; visibility = View.VISIBLE
        val d = context.getDrawable(R.drawable.status_dot)!!.mutate().apply { setTint(context.getColor(color)) }
        setCompoundDrawablesRelativeWithIntrinsicBounds(d, null, null, null)
    }

    @Test fun main() = shot(R.layout.activity_main, "main") { v ->
        pill(v, R.id.statusPill, "推流中 · 03:12 · SRT · 4.2 Mbps · KLV", R.color.health_good)
        pill(v, R.id.warningPill, "未加密 · 電量低", R.color.health_degraded)
        pill(v, R.id.secondPill, "第二伺服器 RTMP", R.color.health_good)
        pill(v, R.id.relayPill, "轉發 1/2", R.color.health_degraded)
        v.findViewById<TextView>(R.id.destPill).visibility = View.GONE
        v.findViewById<View>(R.id.btnLive).isActivated = true
    }
    @Test fun idle() = shot(R.layout.activity_main, "idle") { v ->
        pill(v, R.id.statusPill, "就緒", R.color.health_idle)
        v.findViewById<TextView>(R.id.destPill).text = "按開始推到：伺服器（自動） · 720p30 · cam"
    }
    @Test fun onboard() = shot(R.layout.activity_main, "onboard") { v ->
        pill(v, R.id.statusPill, "尚未設定伺服器", R.color.health_idle)
        v.findViewById<View>(R.id.onboardCard).visibility = View.VISIBLE
        v.findViewById<View>(R.id.reticle).visibility = View.GONE
        v.findViewById<View>(R.id.sideBar).visibility = View.GONE
        v.findViewById<View>(R.id.destPill).visibility = View.GONE
    }
    @Test fun icon() {
        val ctx = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_App)
        val d = ctx.getDrawable(R.drawable.ic_camera)!!
        val bmp = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, 96, 96); d.setTint(0xFFFFFFFF.toInt()); d.draw(Canvas(bmp))
        File(out, "icon.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Test fun import() = shot(R.layout.activity_import, "import")

    @Test @Config(qualifiers = "en-w411dp-h891dp-night-xxhdpi") fun mainEn() = shot(R.layout.activity_main, "main_en") { v ->
        pill(v, R.id.statusPill, "Live · 03:12 · SRT · 4.2 Mbps · KLV", R.color.health_good)
        pill(v, R.id.warningPill, "Unencrypted · Low battery", R.color.health_degraded)
        pill(v, R.id.secondPill, "2nd server RTMP", R.color.health_good)
        pill(v, R.id.relayPill, "Relays 1/2", R.color.health_degraded)
        v.findViewById<TextView>(R.id.destPill).visibility = View.GONE
        v.findViewById<View>(R.id.btnLive).isActivated = true
    }
    @Test @Config(qualifiers = "en-w411dp-h891dp-night-xxhdpi") fun idleEn() = shot(R.layout.activity_main, "idle_en") { v ->
        pill(v, R.id.statusPill, "Ready", R.color.health_idle)
        v.findViewById<TextView>(R.id.destPill).text = "Sends to server (auto) · 720p30 · cam"
    }
    @Test @Config(qualifiers = "en-w411dp-h891dp-night-xxhdpi") fun onboardEn() = shot(R.layout.activity_main, "onboard_en") { v ->
        pill(v, R.id.statusPill, "No server set up", R.color.health_idle)
        v.findViewById<View>(R.id.onboardCard).visibility = View.VISIBLE
        v.findViewById<View>(R.id.reticle).visibility = View.GONE
        v.findViewById<View>(R.id.sideBar).visibility = View.GONE
        v.findViewById<View>(R.id.destPill).visibility = View.GONE
    }
    @Test @Config(qualifiers = "en-w411dp-h891dp-night-xxhdpi") fun importEn() = shot(R.layout.activity_import, "import_en")
    /** A small phone (360 dp wide), where long labels run out of room first. */
    @Test @Config(qualifiers = "en-w360dp-h740dp-night-xxhdpi") fun mainSmallEn() = shot(R.layout.activity_main, "main_small_en", heightDp = 740, widthDp = 360) { v ->
        pill(v, R.id.statusPill, "Live · 03:12 · SRT · 4.2 Mbps · KLV", R.color.health_good)
        pill(v, R.id.warningPill, "Unencrypted · Low battery", R.color.health_degraded)
        pill(v, R.id.secondPill, "2nd server RTMP", R.color.health_good)
        pill(v, R.id.relayPill, "Relays 1/2", R.color.health_degraded)
        v.findViewById<TextView>(R.id.destPill).visibility = View.GONE
        v.findViewById<View>(R.id.btnLive).isActivated = true
    }
    @Test @Config(qualifiers = "zh-rTW-w360dp-h740dp-night-xxhdpi") fun onboardSmall() = shot(R.layout.activity_main, "onboard_small", heightDp = 740, widthDp = 360) { v ->
        pill(v, R.id.statusPill, "尚未設定伺服器", R.color.health_idle)
        v.findViewById<View>(R.id.onboardCard).visibility = View.VISIBLE
        v.findViewById<View>(R.id.reticle).visibility = View.GONE
        v.findViewById<View>(R.id.sideBar).visibility = View.GONE
        v.findViewById<View>(R.id.destPill).visibility = View.GONE
    }
}
