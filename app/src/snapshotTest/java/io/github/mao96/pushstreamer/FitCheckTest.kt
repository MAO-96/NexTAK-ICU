package io.github.mao96.pushstreamer

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.core.graphics.Insets
import androidx.core.view.isVisible
import io.github.mao96.pushstreamer.databinding.ActivityMainBinding
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Lays the main screen out on many phone shapes, with the system bars of 3-button navigation and
 * large text, and fails if a control is cut off, hidden under the navigation bar, or overlaps
 * another one. Also writes a PNG of each for review.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class FitCheckTest {
    private val out = File("build/snapshots/fit").apply { mkdirs() }

    private data class Shape(val name: String, val wDp: Int, val hDp: Int, val font: Float = 1f)

    private val portrait = listOf(
        Shape("compact_320x640", 320, 640),
        Shape("small_360x640", 360, 640),
        Shape("s24_360x780", 360, 780),
        Shape("s24_font130", 360, 780, 1.3f),
        Shape("tall_384x854", 384, 854),
        Shape("fold_cover_344x882", 344, 882),
        Shape("wide_412x915_font130", 412, 915, 1.3f),
        Shape("small_font130", 360, 640, 1.3f),
        Shape("tablet_800x1280", 800, 1280),
    )

    @Test fun portraitShapes() = check(portrait, landscape = false)

    @Test fun landscapeShapes() = check(portrait.map { it.copy(name = it.name + "_land", wDp = it.hDp, hDp = it.wDp) }, landscape = true)

    private fun check(shapes: List<Shape>, landscape: Boolean) {
        val problems = mutableListOf<String>()
        for (s in shapes) for (lang in listOf("zh-rTW", "en")) {
            problems += layout(s, lang, landscape).map { "${s.name} $lang: $it" }
        }
        assertTrue(problems.joinToString("\n", prefix = "\n"), problems.isEmpty())
    }

    private fun layout(s: Shape, lang: String, landscape: Boolean): List<String> {
        RuntimeEnvironment.setQualifiers("$lang-w${s.wDp}dp-h${s.hDp}dp-${if (landscape) "land" else "port"}-night-xxhdpi")
        RuntimeEnvironment.setFontScale(s.font)
        val act = Robolectric.buildActivity(Activity::class.java).setup().get()
        val ctx = ContextThemeWrapper(act, R.style.Theme_App)
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val b = ActivityMainBinding.inflate(LayoutInflater.from(ctx))
        act.setContentView(b.root)
        b.statusPill.text = if (lang == "en") "STREAMING · 03:12 · SRT · 4.2 Mbps · KLV" else "推流中 · 03:12 · SRT · 4.2 Mbps · KLV"
        b.warningPill.isVisible = true; b.warningPill.text = if (lang == "en") "Not encrypted · Battery low" else "未加密 · 電量低"
        b.destPill.isVisible = false
        // 3-button navigation: a 48 dp bar at the bottom in portrait, at the side in landscape.
        val bars = if (landscape) Insets.of(0, dp(24), dp(48), 0) else Insets.of(0, dp(24), 0, dp(48))
        HudLayout.apply(b, landscape, s.wDp, s.hDp, bars)
        val w = dp(s.wDp); val h = dp(s.hDp)
        fun pass() {
            b.root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            b.root.layout(0, 0, w, h)
        }
        pass(); HudLayout.fitReticle(b); pass()

        val safe = Rect(bars.left, bars.top, w - bars.right, h - bars.bottom)
        val controls = listOf(
            b.btnSource, b.btnFlip, b.btnLive, b.btnTools, b.btnSettings, b.btnPhoto, b.btnRecord, b.btnMute, b.btnHelp, b.btnRotate,
            b.lblSource, b.lblFlip, b.lblLive, b.lblTools, b.lblSettings, b.lblPhoto, b.lblRecord, b.lblMute,
        ).filter { shown(it, b.root) }
        val problems = mutableListOf<String>()
        val rects = controls.associateWith { box(it, b.root) }
        for ((v, r) in rects) {
            val n = name(v)
            if (!safe.contains(r)) problems += "$n $r outside the safe area $safe"
            val bar = generateSequence(v.parent as? View) { it.parent as? View }.firstOrNull { it === b.bottomBar || it === b.sideBar || it === b.topBar }
            if (bar != null && !box(bar, b.root).contains(r)) problems += "$n $r clipped by ${name(bar)}"
            if (v.height < v.minimumHeight || v.measuredHeight > v.height + 1) problems += "$n squeezed to ${v.height}px"
            if (v is TextView && v.layout != null && (0 until v.layout.lineCount).any { v.layout.getEllipsisCount(it) > 0 }) problems += "$n text cut off"
            if (v is TextView && v.width < v.paint.measureText(v.text.toString()) - 1 && v.maxLines == 1) problems += "$n text wider than its box"
        }
        val buttons = rects.filterKeys { name(it).startsWith("btn") }
        for ((a, ra) in buttons) for ((c, rc) in buttons) if (name(a) < name(c) && Rect.intersects(ra, rc)) problems += "${name(a)} overlaps ${name(c)}"
        // The side column must not sit on top of the bottom bar's buttons.
        val side = box(b.sideBar, b.root)
        for ((v, r) in buttons) if (v.parent?.parent != b.sideBar && v.parent != b.sideBar && Rect.intersects(side, r) && b.sideBar.isVisible) problems += "sideBar overlaps ${name(v)}"

        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply {
            drawColor(0xFF1A1F1C.toInt()); b.root.draw(this)
            val p = android.graphics.Paint().apply { color = 0x66FF0000 }
            drawRect(0f, 0f, w.toFloat(), bars.top.toFloat(), p); drawRect((w - bars.right).toFloat(), 0f, w.toFloat(), h.toFloat(), p)
            drawRect(0f, (h - bars.bottom).toFloat(), w.toFloat(), h.toFloat(), p)
        }
        File(out, "${s.name}_$lang.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return problems
    }

    private fun shown(v: View, root: View): Boolean {
        var p: View? = v
        while (p != null && p !== root) { if (p.visibility != View.VISIBLE) return false; p = p.parent as? View }
        return v.width > 0 && v.height > 0
    }

    private fun box(v: View, root: View): Rect {
        var x = 0; var y = 0; var p: View? = v
        while (p != null && p !== root) { x += p.left - p.scrollX; y += p.top - p.scrollY; p = p.parent as? View }
        return Rect(x, y, x + v.width, y + v.height)
    }

    private fun name(v: View) = v.resources.getResourceEntryName(v.id)
}
