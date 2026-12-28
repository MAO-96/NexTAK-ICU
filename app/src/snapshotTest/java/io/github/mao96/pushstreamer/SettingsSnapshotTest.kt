package io.github.mao96.pushstreamer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The real settings screen: category list and one open category, in Chinese and English (local only). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rTW-w411dp-h891dp-night-xxhdpi")
class SettingsSnapshotTest {
    private val out = File("build/snapshots").apply { mkdirs() }

    private fun shot(name: String, category: Int, heightDp: Int = 891, setup: (android.app.Activity) -> Unit = {}) {
        val ctl = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        val act = ctl.get()
        if (category >= 0) {
            val m = SettingsActivity::class.java.getDeclaredMethod("showCategory", Int::class.javaPrimitiveType).apply { isAccessible = true }
            m.invoke(act, category)
        } else if (category <= -10) {
            val m = SettingsActivity::class.java.getDeclaredMethod("showGroup", Int::class.javaPrimitiveType).apply { isAccessible = true }
            m.invoke(act, -10 - category)
        }
        setup(act)
        val root = act.findViewById<View>(android.R.id.content)
        val d = act.resources.displayMetrics
        val w = (411 * d.density).toInt(); val h = (heightDp * d.density).toInt()
        val scroll = (root as android.view.ViewGroup).getChildAt(0)
        scroll.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        scroll.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply { drawColor(0xFF000000.toInt()) }.also { scroll.draw(it) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun home() = shot("settings_home", -1)
    @Test fun video() = shot("settings_video", 3)
    @Test fun atak() = shot("settings_atak", 6, heightDp = 1100)
    @Test fun atakVideoOn() = atakVideo("settings_atak_video")
    private fun atakVideo(name: String) {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        AppPrefs(ctx).atakVideo = true
        shot(name, 6, heightDp = 1300)
    }
    @Test @Config(qualifiers = "en-w411dp-h891dp-night-xxhdpi") fun atakVideoOnEn() = atakVideo("settings_atak_video_en")
    // The key store does not run here, so fake what showTak() shows with three servers imported.
    @Test fun groupStream() = shot("settings_group_stream", -10)
    @Test fun groupMedia() = shot("settings_group_media", -11)
    @Test @Config(qualifiers = "en-w411dp-h891dp-night-xxhdpi") fun groupStreamEn() = shot("settings_group_stream_en", -10)
    @Test fun server() = shot("settings_server", 0, heightDp = 1700)
    @Test @Config(qualifiers = "en-w411dp-h891dp-night-xxhdpi") fun serverEn() = shot("settings_server_en", 0, heightDp = 1700)
    @Test fun serverTak() = shot("settings_server_tak", 0, heightDp = 1700) { a ->
        a.findViewById<android.widget.TextView>(R.id.takSummary).text = a.getString(R.string.tak_summary, "tak.example.com:8089", "alpha")
        a.findViewById<android.widget.Button>(R.id.btnTakSwitch).apply { visibility = View.VISIBLE; text = a.getString(R.string.tak_switch, 3) }
    }
    @Test fun advanced() = shot("settings_advanced", 4, heightDp = 1500)
    @Test fun about() = shot("settings_about", 7)
    @Test @Config(qualifiers = "en-w411dp-h891dp-night-xxhdpi") fun homeEn() = shot("settings_home_en", -1)
    @Test @Config(qualifiers = "en-w411dp-h891dp-night-xxhdpi") fun videoEn() = shot("settings_video_en", 3)
}
