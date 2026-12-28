package io.github.mao96.pushstreamer

import android.app.Activity
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import org.junit.Before
import org.junit.Test
import org.robolectric.Shadows
import org.robolectric.RuntimeEnvironment
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import io.github.mao96.streamcore.relay.RelayRepository
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import java.io.File

/** Sheets, dialogs and secondary screens in Chinese and English, for wording and layout review (local only). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rTW-w411dp-h891dp-night-xxhdpi")
class DialogsSnapshotTest {
    private val out = File("build/snapshots").apply { mkdirs() }

    // Hand screens a real, idle StreamService binder instead of Robolectric's null one.
    @Before fun idleService() {
        val app = RuntimeEnvironment.getApplication()
        val svc = Robolectric.buildService(io.github.mao96.streamcore.service.StreamService::class.java).create().get()
        Shadows.shadowOf(app).setComponentNameAndServiceForBindService(
            android.content.ComponentName(app, io.github.mao96.streamcore.service.StreamService::class.java), svc.onBind(android.content.Intent()))
    }

    private fun save(v: View, name: String, act: Activity, heightDp: Int = 891, wrap: Boolean = false) {
        val d = act.resources.displayMetrics
        val w = (411 * d.density).toInt(); val h = (heightDp * d.density).toInt()
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            if (wrap) View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.AT_MOST) else View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, w, v.measuredHeight)
        val bmp = Bitmap.createBitmap(w, v.measuredHeight.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply { drawColor(0xFF101010.toInt()) }.also { v.draw(it) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun mainDialog(method: String, name: String) {
        val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        ShadowDialog.getLatestDialog()?.dismiss()
        MainActivity::class.java.getDeclaredMethod(method).apply { isAccessible = true }.invoke(act)
        ShadowLooper.idleMainLooper()
        val dlg: Dialog = ShadowDialog.getLatestDialog()
        save(dlg.window!!.decorView, name, act, heightDp = 1400, wrap = true)
    }

    private fun screen(cls: Class<out Activity>, name: String) {
        val act = Robolectric.buildActivity(cls).setup().get()
        ShadowLooper.idleMainLooper()
        save((act.findViewById<View>(android.R.id.content) as android.view.ViewGroup).getChildAt(0), name, act)
        ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.let { save(it.window!!.decorView, name + "_dialog", act, 1400, true) }
    }

    private fun relayDialog(name: String) {
        val act = Robolectric.buildActivity(RelayActivity::class.java).setup().get()
        RelayActivity::class.java.getDeclaredMethod("edit", RelayRepository.Entry::class.java).apply { isAccessible = true }.invoke(act, null)
        ShadowLooper.idleMainLooper()
        save(ShadowDialog.getLatestDialog().window!!.decorView, name, act, 1400, true)
    }

    private fun settingsDialog(method: String, name: String) {
        val act = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        SettingsActivity::class.java.getDeclaredMethod(method).apply { isAccessible = true }.invoke(act)
        ShadowLooper.idleMainLooper()
        save(ShadowDialog.getLatestDialog().window!!.decorView, name, act, 1400, true)
    }

    @Test fun takImport() = settingsDialog("importTak", "dlg_tak_import")
    @Test @Config(qualifiers = "en-w411dp-h891dp-night-xxhdpi") fun takImportEn() = settingsDialog("importTak", "dlg_tak_import_en")
    @Test fun takCa() = settingsDialog("askTakCa", "dlg_tak_ca")
    @Test fun takClient() = settingsDialog("askTakClient", "dlg_tak_client")
    @Test fun relayAdd() = relayDialog("dlg_relay")
    @Test @Config(qualifiers = "en-w411dp-h891dp-night-xxhdpi") fun relayAddEn() = relayDialog("dlg_relay_en")
    @Test fun tools() = mainDialog("showTools", "dlg_tools")
    @Test fun help() = mainDialog("showHelp", "dlg_help")
    @Test fun source() = mainDialog("showSourcePicker", "dlg_source")
    @Test fun filters() = mainDialog("showFilters", "dlg_filters")
    @Test fun guide() = screen(GuideActivity::class.java, "scr_guide")
    @Test fun import() = screen(ImportActivity::class.java, "scr_import")
    @Test fun relay() = screen(RelayActivity::class.java, "scr_relay")
    @Test fun main() = screen(MainActivity::class.java, "scr_main")

    @Test @Config(qualifiers = "en-w411dp-h891dp-night-xxhdpi") fun toolsEn() = mainDialog("showTools", "dlg_tools_en")
    @Test @Config(qualifiers = "en-w411dp-h891dp-night-xxhdpi") fun helpEn() = mainDialog("showHelp", "dlg_help_en")
    @Test @Config(qualifiers = "en-w411dp-h891dp-night-xxhdpi") fun sourceEn() = mainDialog("showSourcePicker", "dlg_source_en")
    @Test @Config(qualifiers = "en-w411dp-h891dp-night-xxhdpi") fun filtersEn() = mainDialog("showFilters", "dlg_filters_en")
    @Test @Config(qualifiers = "en-w411dp-h891dp-night-xxhdpi") fun guideEn() = screen(GuideActivity::class.java, "scr_guide_en")
    @Test @Config(qualifiers = "en-w411dp-h891dp-night-xxhdpi") fun importEn() = screen(ImportActivity::class.java, "scr_import_en")
    @Test @Config(qualifiers = "en-w411dp-h891dp-night-xxhdpi") fun relayEn() = screen(RelayActivity::class.java, "scr_relay_en")
    @Test @Config(qualifiers = "en-w411dp-h891dp-night-xxhdpi") fun mainEn() = screen(MainActivity::class.java, "scr_main_en")
}
