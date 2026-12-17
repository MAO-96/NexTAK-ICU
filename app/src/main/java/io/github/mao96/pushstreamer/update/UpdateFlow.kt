package io.github.mao96.pushstreamer.update

import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.snackbar.Snackbar
import io.github.mao96.pushstreamer.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Check → ask → download with progress → verify → hand to the system installer. */
class UpdateFlow(private val activity: AppCompatActivity, private val anchor: View) {
    private val updater = Updater(activity)

    /** [silent]: used at startup; says nothing when up to date or offline. */
    fun check(silent: Boolean) = activity.lifecycleScope.launch {
        when (val r = updater.check()) {
            is Updater.Check.Available -> offer(r.release)
            Updater.Check.UpToDate -> if (!silent) Snackbar.make(anchor, R.string.update_latest, Snackbar.LENGTH_SHORT).show()
            is Updater.Check.Failed -> if (!silent) Snackbar.make(anchor, R.string.update_check_failed, Snackbar.LENGTH_LONG).show()
        }
    }

    private fun offer(r: ReleaseInfo) {
        if (activity.isFinishing) return
        MaterialAlertDialogBuilder(activity)
            .setTitle(activity.getString(R.string.update_available, r.versionName))
            .setMessage(r.notes.ifBlank { activity.getString(R.string.update_no_notes) }.take(1500))
            .setNegativeButton(R.string.update_later, null)
            .setPositiveButton(R.string.update_install) { _, _ -> download(r) }
            .show()
    }

    private fun download(r: ReleaseInfo) {
        if (!updater.canInstall()) {
            MaterialAlertDialogBuilder(activity)
                .setMessage(R.string.update_need_permission)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.update_open_settings) { _, _ -> updater.openInstallPermissionSettings() }
                .show()
            return
        }
        val bar = LinearProgressIndicator(activity).apply { isIndeterminate = false; max = 100; setPadding(48, 32, 48, 0) }
        val dlg = MaterialAlertDialogBuilder(activity)
            .setTitle(activity.getString(R.string.update_downloading, r.versionName))
            .setView(bar).setCancelable(false).show()
        activity.lifecycleScope.launch {
            val result = runCatching {
                updater.download(r) { p -> activity.runOnUiThread { bar.setProgressCompat((p * 100).toInt(), true) } }
            }
            dlg.dismiss()
            result.onSuccess { withContext(Dispatchers.Main) { updater.install(it) } }
                .onFailure { e ->
                    val msg = when (e) {
                        is Updater.VerifyError.Signature -> R.string.update_err_signature
                        is Updater.VerifyError.Checksum, is Updater.VerifyError.Size, is Updater.VerifyError.NoChecksum -> R.string.update_err_checksum
                        is Updater.VerifyError -> R.string.update_err_package
                        else -> R.string.update_err_download
                    }
                    MaterialAlertDialogBuilder(activity).setMessage(msg).setPositiveButton(R.string.ok, null).show()
                }
        }
    }
}
