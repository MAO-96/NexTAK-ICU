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
        val w = (411 * d.density).toInt()
        // The whole page, however long: the scroll view's content measured without a height limit.
        val page = ((root as android.view.ViewGroup).getChildAt(0) as android.view.ViewGroup).getChildAt(0)
        page.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val h = maxOf(page.measuredHeight, (heightDp * d.density).toInt())
        page.layout(0, 0, w, page.measuredHeight)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply { drawColor(0xFF000000.toInt()) }.also { page.draw(it) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val prefs get() = AppPrefs(org.robolectric.RuntimeEnvironment.getApplication())

    @Test fun home() = shot("settings_home", -1)
    @Test @Config(qualifiers = "en-w411dp-h891dp-night-xxhdpi") fun homeEn() = shot("settings_home_en", -1)
    @Test fun groupStream() = shot("settings_group_stream", -10)
    @Test @Config(qualifiers = "en-w411dp-h891dp-night-xxhdpi") fun groupStreamEn() = shot("settings_group_stream_en", -10)
    @Test fun send() = shot("settings_1_1_send", 0)
    @Test @Config(qualifiers = "en-w411dp-h891dp-night-xxhdpi") fun sendEn() = shot("settings_1_1_send_en", 0)
    // The key store does not run here, so fake what showServer() shows with a named receiver saved.
    @Test fun sendConfigured() { prefs.txMode = AppPrefs.TxMode.WAN_LAN; shot("settings_1_1_send_wan_lan", 0) { a ->
        a.findViewById<android.widget.TextView>(R.id.serverSummary).text = "HQ\nRTMPS · live.example.com"
        a.findViewById<android.widget.Button>(R.id.btnServerHistory).apply { isEnabled = true; text = a.getString(R.string.saved_list_n, 2) }
        a.findViewById<android.widget.TextView>(R.id.secondSummary).text = a.getString(R.string.second_on, "SRT · 203.0.113.5")
        a.findViewById<android.widget.Button>(R.id.btnSecondRemove).visibility = View.VISIBLE
    } }
    @Test fun sendLan() { prefs.txMode = AppPrefs.TxMode.LAN; prefs.videoFormat = io.github.mao96.streamcore.service.VideoFormat.AV1; shot("settings_1_1_send_lan", 0) }
    @Test fun position() = shot("settings_1_2_position", 1)
    @Test @Config(qualifiers = "en-w411dp-h891dp-night-xxhdpi") fun positionEn() = shot("settings_1_2_position_en", 1)
    // The key store does not run here, so fake what showTak() shows with three servers imported.
    @Test fun positionTak() { prefs.atakVideo = true; shot("settings_1_2_position_tak", 1) { a ->
        a.findViewById<android.widget.TextView>(R.id.takSummary).text = a.getString(R.string.tak_summary, "tak.example.com:8089", "alpha")
        a.findViewById<android.widget.Button>(R.id.btnTakSwitch).apply { isEnabled = true; text = a.getString(R.string.saved_list_n, 3) }
    } }
    @Test fun media() = shot("settings_1_3_media", 2)
    @Test @Config(qualifiers = "en-w411dp-h891dp-night-xxhdpi") fun mediaEn() = shot("settings_1_3_media_en", 2)
    @Test fun record() = shot("settings_1_4_record", 3)
    @Test fun identity() = shot("settings_2_identity", 4)
    @Test @Config(qualifiers = "en-w411dp-h891dp-night-xxhdpi") fun identityEn() = shot("settings_2_identity_en", 4)
    @Test fun system() = shot("settings_3_system", 5)
    @Test @Config(qualifiers = "en-w411dp-h891dp-night-xxhdpi") fun systemEn() = shot("settings_3_system_en", 5)
}
