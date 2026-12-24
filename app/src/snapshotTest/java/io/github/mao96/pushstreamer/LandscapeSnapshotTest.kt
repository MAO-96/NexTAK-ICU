package io.github.mao96.pushstreamer

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import androidx.core.graphics.Insets
import io.github.mao96.pushstreamer.databinding.ActivityMainBinding
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Wide screens for design review: a tablet in landscape and a phone turned sideways. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LandscapeSnapshotTest {
    private val out = File("build/snapshots").apply { mkdirs() }

    private fun shot(name: String, layout: Int? = null, setup: (ActivityMainBinding) -> Unit = {}) {
        val act = Robolectric.buildActivity(Activity::class.java).setup().get()
        act.setTheme(R.style.Theme_App)
        val ctx = ContextThemeWrapper(act, R.style.Theme_App)
        val c = ctx.resources.configuration
        val v: View
        if (layout == null) {
            val b = ActivityMainBinding.inflate(LayoutInflater.from(ctx))
            act.setContentView(b.root)
            b.statusPill.text = "推流中 · 03:12 · SRT · 4.2 Mbps"
            setup(b)
            b.destPill.visibility = View.GONE
            HudLayout.apply(b, landscape = true, screenWidthDp = c.screenWidthDp, screenHeightDp = c.screenHeightDp, bars = Insets.of(0, 24.dp(ctx), 0, 0))
            v = b.root
        } else {
            v = LayoutInflater.from(ctx).inflate(layout, null)
            act.setContentView(v)
            ContentWidth.limit(v)
        }
        val d = ctx.resources.displayMetrics
        val w = (c.screenWidthDp * d.density).toInt(); val h = (c.screenHeightDp * d.density).toInt()
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, w, h)
        if (layout == null) {
            HudLayout.fitReticle(ActivityMainBinding.bind(v))
            v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            v.layout(0, 0, w, h)
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply { drawColor(0xFF1A1F1C.toInt()) }.also { v.draw(it) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun Int.dp(ctx: android.content.Context) = (this * ctx.resources.displayMetrics.density).toInt()

    @Config(sdk = [35], qualifiers = "zh-rTW-w1280dp-h800dp-land-night-xhdpi")
    @Test fun tabletMain() = shot("tablet_main")

    @Config(sdk = [35], qualifiers = "zh-rTW-w1280dp-h800dp-land-night-xhdpi")
    @Test fun tabletOnboard() = shot("tablet_onboard") { b ->
        b.onboardCard.visibility = View.VISIBLE; b.sideBar.visibility = View.GONE; b.reticle.visibility = View.GONE
    }

    @Config(sdk = [35], qualifiers = "zh-rTW-w1280dp-h800dp-land-night-xhdpi")
    @Test fun tabletSettings() = shot("tablet_settings", R.layout.activity_settings)

    @Config(sdk = [35], qualifiers = "zh-rTW-w891dp-h411dp-land-night-xxhdpi")
    @Test fun phoneLandscape() = shot("phone_land") { b ->
        b.warningPill.apply { text = "未加密"; visibility = View.VISIBLE }
    }
}
