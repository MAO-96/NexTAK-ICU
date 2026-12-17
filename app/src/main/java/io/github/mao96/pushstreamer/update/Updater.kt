package io.github.mao96.pushstreamer.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import io.github.mao96.pushstreamer.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * In-app update from GitHub Releases.
 * Only installs an APK whose size, SHA-256, package name, version and signing certificate all match.
 */
class Updater(private val context: Context) {

    sealed interface Check {
        data class Available(val release: ReleaseInfo) : Check
        data object UpToDate : Check
        data class Failed(val reason: String) : Check
    }

    sealed class VerifyError(msg: String) : Exception(msg) {
        class Size : VerifyError("size mismatch")
        class NoChecksum : VerifyError("release has no SHA-256")
        class Checksum : VerifyError("SHA-256 mismatch")
        class Package : VerifyError("not this app")
        class NotNewer : VerifyError("not a newer version")
        class Signature : VerifyError("signed with a different key")
    }

    val currentVersionCode: Long get() = installedInfo().longVersionCodeCompat()

    suspend fun check(): Check = withContext(Dispatchers.IO) {
        runCatching {
            val json = httpGet("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
                ?: return@runCatching Check.UpToDate // 404: no releases yet
            val r = ReleaseInfo.parse(json) ?: return@runCatching Check.UpToDate
            if (r.versionCode > currentVersionCode) Check.Available(r) else Check.UpToDate
        }.getOrElse { Check.Failed(it.message ?: it.javaClass.simpleName) }
    }

    /** Downloads and verifies. Returns the APK file ready to install. */
    suspend fun download(r: ReleaseInfo, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
        val out = File(dir, "update.apk")
        val conn = open(r.apkUrl)
        val total = conn.contentLengthLong.takeIf { it > 0 } ?: r.apkSize
        val md = MessageDigest.getInstance("SHA-256")
        conn.inputStream.use { input ->
            out.outputStream().use { o ->
                val buf = ByteArray(64 * 1024); var done = 0L
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    o.write(buf, 0, n); md.update(buf, 0, n); done += n
                    if (total > 0) onProgress(done.toFloat() / total)
                }
            }
        }
        verify(r, out, md.digest().joinToString("") { "%02x".format(it) })
        out
    }

    private fun verify(r: ReleaseInfo, apk: File, sha: String) {
        if (r.apkSize > 0 && apk.length() != r.apkSize) throw VerifyError.Size()
        val expected = r.apkSha256 ?: r.sha256Url?.let { httpGet(it) }?.let { ReleaseInfo.parseSha256File(it) }
            ?: throw VerifyError.NoChecksum()
        if (expected != sha) throw VerifyError.Checksum()

        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val info = pm.getPackageArchiveInfo(apk.path, flags) ?: throw VerifyError.Package()
        if (info.packageName != context.packageName) throw VerifyError.Package()
        if (info.longVersionCodeCompat() <= currentVersionCode) throw VerifyError.NotNewer()
        if (signers(info) != signers(installedInfo())) throw VerifyError.Signature()
    }

    /** True if Android lets this app install packages; otherwise call [openInstallPermissionSettings]. */
    fun canInstall(): Boolean = Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings() = context.startActivity(
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )

    fun install(apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    // ---- helpers ----

    private fun installedInfo(): PackageInfo {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        return context.packageManager.getPackageInfo(context.packageName, flags)
    }

    private fun signers(info: PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory }
        } else @Suppress("DEPRECATION") info.signatures
        return sigs.orEmpty().map { s -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }.toSet()
    }

    private fun PackageInfo.longVersionCodeCompat(): Long =
        if (Build.VERSION.SDK_INT >= 28) longVersionCode else @Suppress("DEPRECATION") versionCode.toLong()

    private fun open(url: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 30_000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", "NexTAK-ICU/${BuildConfig.VERSION_NAME}")
        c.instanceFollowRedirects = true
        if (c.responseCode !in 200..299) throw java.io.IOException("HTTP ${c.responseCode}")
        return c
    }

    private fun httpGet(url: String): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 30_000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", "NexTAK-ICU/${BuildConfig.VERSION_NAME}")
        return when (c.responseCode) {
            404 -> null
            in 200..299 -> c.inputStream.bufferedReader().use { it.readText() }
            else -> throw java.io.IOException("HTTP ${c.responseCode}")
        }
    }
}
